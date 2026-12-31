use super::{compute_jittered_interval, SyncAccountOutcome, SyncBatchOutcome, SyncPolicy};
use crate::{
    db::make_dedup_key,
    db::Database,
    error::{AppError, AppResult},
    events::EventSink,
    mail::{
        imap_client::{fetch_latest_messages, ImapFetchParams},
        oauth_outlook::{is_token_expiring, refresh_outlook_token},
    },
    models::{
        evaluate_sender_override, AccountRecord, AccountSecret, AppSettingsView, FolderKind,
        MailCategory, NewMailEvent, NewMessageRecord, NewOtpEvent, NotificationMode, ProviderKind,
        ProxyConfig, SyncStatusEvent,
    },
    vault::{seal_json, unseal_json},
};
use chrono::Utc;
use futures::future::join_all;
use rand::Rng;
use std::{
    collections::{HashMap, HashSet},
    sync::{Arc, Weak},
    time::Duration,
};
use tokio::sync::{Mutex, Notify, OwnedMutexGuard, Semaphore};

pub struct SyncEngine {
    db: Arc<Database>,
    events: Arc<dyn EventSink>,
    policy: SyncPolicy,
    last_start: Mutex<Option<tokio::time::Instant>>,
    accounts: Mutex<HashMap<String, Weak<Mutex<()>>>>,
    permits: Semaphore,
    poll_wakeup: Arc<Notify>,
}

const MAX_NORMAL_MAIL_NOTIFICATIONS_PER_BATCH: usize = 3;

fn should_emit_incoming_notifications(folder: FolderKind, backfill: bool, cursor_reset: bool) -> bool {
    !backfill && !cursor_reset && matches!(folder, FolderKind::Inbox | FolderKind::Junk)
}

/// Authoritative 6-step notification filter for non-OTP incoming messages.
/// OTP messages bypass this function so misrouted Junk OTPs and muted-sender OTPs always notify.
pub fn should_notify_normal_mail(
    folder: FolderKind,
    category: MailCategory,
    from_email: &str,
    settings: &AppSettingsView,
) -> bool {
    // Junk (and non-Inbox folders) never emit normal mail notifications.
    if folder != FolderKind::Inbox {
        return false;
    }

    // Personal sender rules: exact email beats domain; mute beats VIP at same specificity.
    if let Some(allow) = evaluate_sender_override(
        from_email,
        &settings.vip_senders,
        &settings.muted_senders,
    ) {
        return allow;
    }

    let effective_mode = if !settings.notify_on_new_mail
        && settings.notification_mode == NotificationMode::SmartImportant
    {
        NotificationMode::OtpOnly
    } else {
        settings.notification_mode
    };

    match effective_mode {
        NotificationMode::OtpOnly => false,
        NotificationMode::SmartImportant => !matches!(category, MailCategory::Promotion),
        NotificationMode::All => true,
    }
}

fn status(id: &str, state: &str, error: Option<String>) -> SyncStatusEvent {
    SyncStatusEvent {
        account_id: id.into(),
        state: state.into(),
        error,
        synced_at: None,
        new_count: 0,
    }
}

impl SyncEngine {
    pub fn new(db: Arc<Database>, events: Arc<dyn EventSink>, policy: SyncPolicy) -> Self {
        Self {
            db,
            accounts: Mutex::new(HashMap::new()),
            permits: Semaphore::new(policy.max_concurrent_accounts.max(1)),
            events,
            policy,
            last_start: Mutex::new(None),
            poll_wakeup: Arc::new(Notify::new()),
        }
    }

    // Also serialize credential tests and account edits with refresh token rotation.
    pub(crate) async fn lock_account(&self, id: &str) -> OwnedMutexGuard<()> {
        let lock = {
            let mut accounts = self.accounts.lock().await;
            accounts.retain(|_, lock| lock.strong_count() > 0);
            let entry = accounts.entry(id.to_string()).or_default();
            entry.upgrade().unwrap_or_else(|| {
                let lock = Arc::new(Mutex::new(()));
                *entry = Arc::downgrade(&lock);
                lock
            })
        };
        lock.lock_owned().await
    }

    pub(crate) fn account(&self, id: &str) -> AppResult<AccountRecord> {
        self.db
            .get_account(id)?
            .ok_or_else(|| AppError::NotFound("邮箱账户不存在".into()))
    }

    pub fn proxy(&self, enabled: bool) -> AppResult<Option<ProxyConfig>> {
        enabled.then(|| self.db.get_proxy_config()).transpose()
    }

    // Caller holds the account lock from before reading the record until after persistence.
    pub(crate) async fn stored_secret(
        &self,
        account: &AccountRecord,
        proxy: Option<&ProxyConfig>,
    ) -> AppResult<AccountSecret> {
        let secret: AccountSecret = unseal_json(self.db.vault.as_ref(), &account.secret_dpapi_b64)?;
        if let AccountSecret::OAuth2 { expires_at, .. } = &secret {
            if is_token_expiring(*expires_at, Utc::now().timestamp()) {
                let updated = refresh_outlook_token(&secret, proxy).await?;
                self.db.update_account_secret(
                    &account.id,
                    &seal_json(self.db.vault.as_ref(), &updated)?,
                )?;
                return Ok(updated);
            }
        }
        Ok(secret)
    }

    pub async fn sync_account(
        &self,
        account_id: &str,
        is_initial_backfill: bool,
    ) -> AppResult<SyncAccountOutcome> {
        self.sync_account_folder(account_id, FolderKind::Inbox, is_initial_backfill)
            .await
    }

    pub async fn sync_account_folder(
        &self,
        account_id: &str,
        folder: FolderKind,
        is_initial_backfill: bool,
    ) -> AppResult<SyncAccountOutcome> {
        let _lock = self.lock_account(account_id).await;
        self.events
            .on_sync_status(&status(account_id, "syncing", None));
        let result = self.run_sync(account_id, folder, is_initial_backfill).await;
        if let Err(error) = &result {
            let message = error.to_string();
            if let Err(e) = self.db.update_account_error(account_id, Some(&message)) {
                tracing::warn!("无法保存同步错误: {e}");
            }
            self.events
                .on_sync_status(&status(account_id, "error", Some(message)));
        }
        result
    }

    pub(crate) fn emit_mail_updated(&self, account_id: &str, folder: FolderKind, new_count: u32) {
        self.events.on_mail_updated(account_id, folder, new_count);
    }

    pub(crate) async fn connection_permit(&self) -> AppResult<tokio::sync::SemaphorePermit<'_>> {
        self.permits
            .acquire()
            .await
            .map_err(|_| AppError::Internal("同步服务已停止".into()))
    }
    async fn run_sync(
        &self,
        id: &str,
        folder: FolderKind,
        is_initial_backfill: bool,
    ) -> AppResult<SyncAccountOutcome> {
        let _permit = self.connection_permit().await?;
        self.stagger().await;
        let account = self.account(id)?;
        let mut cursor = self
            .db
            .get_account_folder_state(id, folder)?
            .unwrap_or_default();
        if folder == FolderKind::Inbox {
            cursor.uid_validity = cursor.uid_validity.or(account.uid_validity);
            cursor.last_uid = cursor.last_uid.or(account.last_uid);
            cursor.last_sync_at = cursor.last_sync_at.or(account.last_sync_at);
        }
        let backfill = is_initial_backfill || cursor.last_sync_at.is_none();
        let settings = self.db.get_settings_view()?;
        let proxy = self.proxy(account.use_proxy)?;
        let auth = self.stored_secret(&account, proxy.as_ref()).await?.into();
        let res = fetch_latest_messages(&ImapFetchParams {
            folder,
            cached_remote_mailbox: cursor.remote_mailbox,
            account_id: account.id.clone(),
            provider: account.provider,
            email: account.email.clone(),
            host: account.imap_host.clone(),
            port: account.imap_port,
            use_tls: account.use_tls,
            auth,
            proxy,
            prev_uid_validity: cursor.uid_validity,
            prev_last_uid: cursor.last_uid,
            max_cid_expand_bytes: self.policy.max_cid_expand_bytes,
            max_messages: settings.max_messages_per_account,
        })
        .await?;
        let Some(mailbox) = res.resolved_mailbox.as_deref() else {
            // An unavailable optional folder must not erase cached mail or advance its cursor.
            let mut event = status(id, "idle", None);
            event.synced_at = cursor.last_sync_at;
            self.events.on_sync_status(&event);
            return Ok(SyncAccountOutcome {
                status: event,
                new_otps: vec![],
                new_mails: vec![],
            });
        };
        if res.uid_validity_changed {
            self.db.clear_account_folder_messages(id, folder)?;
        }
        let new_ids: HashSet<_> = self
            .db
            .upsert_messages(&res.messages)?
            .into_iter()
            .collect();
        self.db
            .prune_account_folder_messages(id, folder, settings.max_messages_per_account)?;
        let now = Utc::now().timestamp();
        self.db.update_account_folder_state(
            id,
            folder,
            Some(mailbox),
            Some(res.uid_validity),
            res.last_uid,
            now,
        )?;
        let mut event = status(id, "idle", None);
        event.synced_at = Some(now);
        event.new_count = new_ids.len() as u32;
        self.events.on_sync_status(&event);
        self.events.on_mail_updated(id, folder, event.new_count);
        let (new_otps, new_mails) = self.emit_incoming_notifications(
            &account,
            &settings,
            folder,
            backfill,
            res.uid_validity_changed,
            res.messages,
            new_ids,
            now,
        )?;
        Ok(SyncAccountOutcome {
            status: event,
            new_otps,
            new_mails,
        })
    }

    #[allow(clippy::too_many_arguments)]
    fn emit_incoming_notifications(
        &self,
        account: &AccountRecord,
        settings: &AppSettingsView,
        folder: FolderKind,
        backfill: bool,
        cursor_reset: bool,
        mut messages: Vec<NewMessageRecord>,
        mut new_ids: HashSet<String>,
        now: i64,
    ) -> AppResult<(Vec<NewOtpEvent>, Vec<NewMailEvent>)> {
        if !account.notify_enabled
            || !should_emit_incoming_notifications(folder, backfill, cursor_reset)
        {
            return Ok((vec![], vec![]));
        }
        let mut new_otps = Vec::new();
        let mut normal_candidates = Vec::new();
        // IMAP may return bodies out of order. Leave the most recent arrival on the clipboard / top.
        messages.sort_unstable_by_key(|m| m.uid);
        for msg in messages {
            if !new_ids.remove(&msg.id) {
                continue;
            }
            if let Some(code) = msg.otp_code {
                let from_name = if msg.from_name.trim().is_empty() {
                    msg.from_email
                } else {
                    msg.from_name
                };
                let key = make_dedup_key(msg.message_id.as_deref(), msg.uid_validity, msg.uid);
                if !self.db.try_mark_notified(&account.id, &key, now)? {
                    continue;
                }
                let otp = NewOtpEvent {
                    auto_copied: false,
                    local_message_id: msg.id,
                    message_id: msg.message_id,
                    uid_validity: msg.uid_validity,
                    uid: msg.uid,
                    account_id: account.id.clone(),
                    account_label: account.label.clone(),
                    account_color: account.color.clone(),
                    from_name,
                    subject: msg.subject,
                    otp_code: code,
                    date_ts: msg.date_ts,
                };
                self.events.on_new_otp(&otp);
                new_otps.push(otp);
            } else {
                normal_candidates.push(msg);
            }
        }
        let mut new_mails = Vec::new();
        if !normal_candidates.is_empty() {
            // Filter eligible non-OTP messages before claiming dedup keys and capping at 3 newest.
            for msg in normal_candidates
                .into_iter()
                .rev()
                .filter(|msg| should_notify_normal_mail(folder, msg.category, &msg.from_email, settings))
            {
                if new_mails.len() >= MAX_NORMAL_MAIL_NOTIFICATIONS_PER_BATCH {
                    break;
                }
                let key = make_dedup_key(msg.message_id.as_deref(), msg.uid_validity, msg.uid);
                if !self.db.try_mark_notified(&account.id, &key, now)? {
                    continue;
                }
                new_mails.push(NewMailEvent {
                    local_message_id: msg.id,
                    message_id: msg.message_id,
                    uid_validity: msg.uid_validity,
                    uid: msg.uid,
                    account_id: account.id.clone(),
                    account_label: account.label.clone(),
                    account_color: account.color.clone(),
                    from_name: msg.from_name,
                    from_email: msg.from_email,
                    subject: msg.subject,
                    snippet: msg.snippet,
                    date_ts: msg.date_ts,
                    category: msg.category,
                });
            }
            // Restore ascending UID order so the newest notification is delivered last (on top).
            new_mails.reverse();
            for mail in &new_mails {
                self.events.on_new_mail(mail);
            }
        }
        Ok((new_otps, new_mails))
    }

    // Space actual starts after taking a permit, even when several queued syncs unblock together.
    async fn stagger(&self) {
        if self.policy.stagger_max_ms == 0 {
            return;
        }
        let mut last = self.last_start.lock().await;
        if let Some(start) = *last {
            let max = self.policy.stagger_max_ms;
            let delay = rand::thread_rng().gen_range(self.policy.stagger_min_ms.min(max)..=max);
            tokio::time::sleep_until(start + Duration::from_millis(delay)).await;
        }
        *last = Some(tokio::time::Instant::now());
    }
    pub async fn sync_all_accounts(&self) -> AppResult<SyncBatchOutcome> {
        self.sync_folder_for_scope(FolderKind::Inbox, None, None)
            .await
    }

    pub async fn sync_folder_for_scope(
        &self,
        folder: FolderKind,
        account_id: Option<&str>,
        providers: Option<&[ProviderKind]>,
    ) -> AppResult<SyncBatchOutcome> {
        let accounts = self.db.list_account_records()?;
        let outcomes = join_all(
            accounts
                .into_iter()
                .filter(|a| {
                    a.enabled
                        && account_id.is_none_or(|id| a.id == id)
                        && providers
                            .is_none_or(|group| group.is_empty() || group.contains(&a.provider))
                })
                .map(|a| async move {
                    self.sync_account_folder(&a.id, folder, false)
                        .await
                        .unwrap_or_else(|err| SyncAccountOutcome {
                            status: status(&a.id, "error", Some(err.to_string())),
                            new_otps: vec![],
                            new_mails: vec![],
                        })
                }),
        )
        .await;
        let mut batch = SyncBatchOutcome::default();
        for outcome in outcomes {
            batch.statuses.push(outcome.status);
            batch.new_otps.extend(outcome.new_otps);
            batch.new_mails.extend(outcome.new_mails);
        }
        Ok(batch)
    }

    pub fn next_poll_delay(&self) -> Duration {
        compute_jittered_interval(
            self.db
                .get_settings_view()
                .unwrap_or_default()
                .poll_interval_sec,
            self.policy.jitter_ratio,
        )
    }

    pub async fn polling_loop(self: Arc<Self>) {
        tokio::time::sleep(Duration::from_secs(2)).await;
        loop {
            if let Err(err) = self.sync_all_accounts().await {
                tracing::warn!("Polling failed: {err}");
            }
            loop {
                tokio::select! {
                    _ = self.poll_wakeup.notified()=>continue,
                    _ = tokio::time::sleep(self.next_poll_delay())=>break,
                }
            }
        }
    }

    pub fn notify_settings_changed(&self) {
        self.poll_wakeup.notify_one();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::{AuthType, MailCategory};
    use std::sync::Mutex as StdMutex;

    #[derive(Default)]
    struct RecordingSink {
        otps: StdMutex<Vec<NewOtpEvent>>,
        mails: StdMutex<Vec<NewMailEvent>>,
    }

    impl EventSink for RecordingSink {
        fn on_sync_status(&self, _: &SyncStatusEvent) {}
        fn on_mail_updated(&self, _: &str, _: FolderKind, _: u32) {}
        fn on_new_otp(&self, event: &NewOtpEvent) {
            self.otps.lock().unwrap().push(event.clone());
        }
        fn on_new_mail(&self, event: &NewMailEvent) {
            self.mails.lock().unwrap().push(event.clone());
        }
    }

    fn test_account(id: &str, notify_enabled: bool) -> AccountRecord {
        AccountRecord {
            id: id.into(),
            provider: ProviderKind::Gmail,
            label: "Work".into(),
            color: "#3b82f6".into(),
            email: format!("{id}@example.org"),
            imap_host: "imap.gmail.com".into(),
            imap_port: 993,
            smtp_host: None,
            smtp_port: None,
            use_tls: true,
            auth_type: AuthType::Password,
            secret_dpapi_b64: String::new(),
            oauth_client_id: None,
            use_proxy: false,
            uid_validity: Some(1),
            last_uid: Some(10),
            last_sync_at: Some(100),
            last_error: None,
            enabled: true,
            created_at: 1,
            notify_enabled,
        }
    }

    fn test_message(
        account_id: &str,
        uid: u32,
        otp_code: Option<&str>,
    ) -> NewMessageRecord {
        NewMessageRecord {
            attachments: vec![],
            folder: FolderKind::Inbox,
            category: if otp_code.is_some() {
                MailCategory::Otp
            } else {
                MailCategory::General
            },
            has_action_link: false,
            id: format!("{account_id}-{uid}"),
            account_id: account_id.into(),
            uid,
            uid_validity: 1,
            message_id: Some(format!("<msg-{uid}@example.org>")),
            subject: format!("Subject {uid}"),
            from_name: format!("Sender {uid}"),
            from_email: format!("sender{uid}@example.org"),
            to_raw: format!("{account_id}@example.org"),
            date_ts: 1000 + i64::from(uid),
            snippet: format!("Snippet {uid}"),
            text_body: None,
            html_body: None,
            otp_code: otp_code.map(str::to_owned),
            otp_confidence: if otp_code.is_some() { 95 } else { 0 },
            fetched_at: 2000,
        }
    }

    #[test]
    fn incoming_notifications_only_for_incoming_incremental_syncs() {
        for folder in [FolderKind::Inbox, FolderKind::Junk] {
            assert!(should_emit_incoming_notifications(folder, false, false));
            assert!(!should_emit_incoming_notifications(folder, true, false));
            assert!(!should_emit_incoming_notifications(folder, false, true));
        }
        for folder in [FolderKind::Sent, FolderKind::Drafts, FolderKind::Trash] {
            assert!(!should_emit_incoming_notifications(folder, false, false));
        }
    }

    #[test]
    fn normal_mail_emits_only_new_mail_and_dedups() {
        let db = Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap());
        let sink = Arc::new(RecordingSink::default());
        let engine = SyncEngine::new(db, sink.clone(), SyncPolicy::desktop());
        let account = test_account("a", true);
        let settings = AppSettingsView::default();
        let msg = test_message("a", 11, None);
        let new_ids = HashSet::from([msg.id.clone()]);

        let (otps, mails) = engine
            .emit_incoming_notifications(
                &account,
                &settings,
                FolderKind::Inbox,
                false,
                false,
                vec![msg.clone()],
                new_ids.clone(),
                5000,
            )
            .unwrap();

        assert!(otps.is_empty());
        assert_eq!(mails.len(), 1);
        assert_eq!(mails[0].local_message_id, "a-11");
        assert_eq!(mails[0].from_name, "Sender 11");
        assert_eq!(mails[0].from_email, "sender11@example.org");
        assert_eq!(mails[0].subject, "Subject 11");
        assert_eq!(mails[0].snippet, "Snippet 11");
        assert!(sink.otps.lock().unwrap().is_empty());
        assert_eq!(sink.mails.lock().unwrap().len(), 1);

        // Re-emitting the same dedup key does not duplicate.
        let (otps2, mails2) = engine
            .emit_incoming_notifications(
                &account,
                &settings,
                FolderKind::Inbox,
                false,
                false,
                vec![msg],
                new_ids,
                5001,
            )
            .unwrap();
        assert!(otps2.is_empty() && mails2.is_empty());
        assert_eq!(sink.mails.lock().unwrap().len(), 1);
    }

    #[test]
    fn otp_mail_emits_only_otp_without_double_firing_new_mail() {
        let db = Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap());
        let sink = Arc::new(RecordingSink::default());
        let engine = SyncEngine::new(db, sink.clone(), SyncPolicy::desktop());
        let account = test_account("a", true);
        let settings = AppSettingsView::default();
        let otp_msg = test_message("a", 21, Some("482910"));
        let new_ids = HashSet::from([otp_msg.id.clone()]);

        let (otps, mails) = engine
            .emit_incoming_notifications(
                &account,
                &settings,
                FolderKind::Inbox,
                false,
                false,
                vec![otp_msg],
                new_ids,
                5000,
            )
            .unwrap();

        assert_eq!(otps.len(), 1);
        assert_eq!(otps[0].otp_code, "482910");
        assert!(mails.is_empty());
        assert_eq!(sink.otps.lock().unwrap().len(), 1);
        assert!(sink.mails.lock().unwrap().is_empty());
    }

    #[test]
    fn normal_mail_batch_caps_at_three_newest_in_ascending_order() {
        let db = Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap());
        let sink = Arc::new(RecordingSink::default());
        let engine = SyncEngine::new(db, sink.clone(), SyncPolicy::desktop());
        let account = test_account("a", true);
        let settings = AppSettingsView::default();

        // Out-of-order IMAP batch with 5 normal mails and 1 OTP mail.
        let msgs = vec![
            test_message("a", 34, None),
            test_message("a", 31, None),
            test_message("a", 35, None),
            test_message("a", 32, Some("123456")),
            test_message("a", 33, None),
            test_message("a", 30, None),
        ];
        let new_ids: HashSet<String> = msgs.iter().map(|m| m.id.clone()).collect();

        let (otps, mails) = engine
            .emit_incoming_notifications(
                &account,
                &settings,
                FolderKind::Inbox,
                false,
                false,
                msgs,
                new_ids,
                5000,
            )
            .unwrap();

        assert_eq!(otps.len(), 1);
        assert_eq!(otps[0].uid, 32);
        let mail_uids: Vec<u32> = mails.iter().map(|m| m.uid).collect();
        assert_eq!(mail_uids, vec![33, 34, 35]);
        let sink_uids: Vec<u32> = sink.mails.lock().unwrap().iter().map(|m| m.uid).collect();
        assert_eq!(sink_uids, vec![33, 34, 35]);
    }

    #[test]
    fn suppressed_folders_backfill_muted_account_and_disabled_setting_emit_nothing() {
        let db = Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap());
        let sink = Arc::new(RecordingSink::default());
        let engine = SyncEngine::new(db, sink.clone(), SyncPolicy::desktop());
        let settings = AppSettingsView::default();

        // Backfill, cursor reset, non-incoming folders, and notify_enabled = false emit neither OTP nor normal mail.
        let cases = [
            (test_account("a", true), FolderKind::Inbox, true, false),
            (test_account("a", true), FolderKind::Inbox, false, true),
            (test_account("a", true), FolderKind::Sent, false, false),
            (test_account("a", true), FolderKind::Drafts, false, false),
            (test_account("a", true), FolderKind::Trash, false, false),
            (test_account("a", false), FolderKind::Inbox, false, false),
        ];
        for (idx, (account, folder, backfill, cursor_reset)) in cases.into_iter().enumerate() {
            let base = 100 + (idx as u32) * 10;
            let msgs = vec![
                test_message("a", base, None),
                test_message("a", base + 1, Some("999888")),
            ];
            let new_ids: HashSet<String> = msgs.iter().map(|m| m.id.clone()).collect();
            let (otps, mails) = engine
                .emit_incoming_notifications(
                    &account,
                    &settings,
                    folder,
                    backfill,
                    cursor_reset,
                    msgs,
                    new_ids,
                    5000,
                )
                .unwrap();
            assert!(otps.is_empty() && mails.is_empty());
        }
        assert!(sink.otps.lock().unwrap().is_empty());
        assert!(sink.mails.lock().unwrap().is_empty());

        // When notify_on_new_mail is false, normal mail is suppressed without consuming dedup key,
        // while OTP still emits.
        let disabled_mail = AppSettingsView {
            notify_on_new_mail: false,
            ..Default::default()
        };
        let account = test_account("a", true);
        let normal = test_message("a", 200, None);
        let otp = test_message("a", 201, Some("654321"));
        let new_ids = HashSet::from([normal.id.clone(), otp.id.clone()]);
        let (otps, mails) = engine
            .emit_incoming_notifications(
                &account,
                &disabled_mail,
                FolderKind::Inbox,
                false,
                false,
                vec![normal.clone(), otp],
                new_ids,
                5000,
            )
            .unwrap();
        assert_eq!(otps.len(), 1);
        assert!(mails.is_empty());

        // Re-enabling notify_on_new_mail allows UID 200 to still be claimed (dedup key was not burned).
        let (otps2, mails2) = engine
            .emit_incoming_notifications(
                &account,
                &settings,
                FolderKind::Inbox,
                false,
                false,
                vec![normal.clone()],
                HashSet::from([normal.id]),
                5001,
            )
            .unwrap();
        assert!(otps2.is_empty());
        assert_eq!(mails2.len(), 1);
        assert_eq!(mails2[0].uid, 200);
    }

    #[test]
    fn desktop_policy_uses_tighter_jitter() {
        let policy = SyncPolicy::desktop();
        assert!((policy.jitter_ratio - 0.10).abs() < f32::EPSILON);
        for _ in 0..1000 {
            let delay = compute_jittered_interval(30, policy.jitter_ratio);
            assert!((Duration::from_secs(27)..=Duration::from_secs(33)).contains(&delay));
        }
    }

    #[tokio::test]
    async fn locks_serialize_only_the_same_account() {
        let manager = SyncEngine::new(
            Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap()),
            Arc::new(crate::events::NoopEventSink),
            SyncPolicy::desktop(),
        );
        let guard = manager.lock_account("a").await;
        let _other = manager.lock_account("b").await;
        let first = manager.accounts.lock().await["a"].upgrade().unwrap();
        assert!(first.try_lock().is_err());
        drop(guard);
        assert!(first.try_lock().is_ok());
        assert_eq!(manager.permits.available_permits(), 4);
        manager.notify_settings_changed();
        tokio::time::timeout(Duration::from_millis(100), manager.poll_wakeup.notified())
            .await
            .unwrap();
    }

    #[tokio::test]
    async fn mobile_limits() {
        let policy = SyncPolicy::mobile();
        for _ in 0..1000 {
            let delay = compute_jittered_interval(60, policy.jitter_ratio);
            assert!((Duration::from_secs(48)..=Duration::from_secs(72)).contains(&delay));
        }
        let manager = SyncEngine::new(
            Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap()),
            Arc::new(crate::events::NoopEventSink),
            policy,
        );
        let _two = manager.permits.try_acquire_many(2).unwrap();
        assert!(manager.permits.try_acquire().is_err());
    }

    #[test]
    fn smart_important_silences_promotions_without_burning_dedup_key() {
        let db = Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap());
        let sink = Arc::new(RecordingSink::default());
        let engine = SyncEngine::new(db, sink.clone(), SyncPolicy::desktop());
        let account = test_account("a", true);
        let smart_settings = AppSettingsView {
            notification_mode: NotificationMode::SmartImportant,
            notify_on_new_mail: true,
            ..Default::default()
        };

        let mut sec = test_message("a", 301, None);
        sec.category = MailCategory::Security;
        let mut bill = test_message("a", 302, None);
        bill.category = MailCategory::Billing;
        let mut ord = test_message("a", 303, None);
        ord.category = MailCategory::Order;
        let mut gen = test_message("a", 304, None);
        gen.category = MailCategory::General;
        let mut promo = test_message("a", 305, None);
        promo.category = MailCategory::Promotion;

        let msgs = vec![sec, bill, ord, gen, promo.clone()];
        let new_ids: HashSet<String> = msgs.iter().map(|m| m.id.clone()).collect();
        let (otps, mails) = engine
            .emit_incoming_notifications(
                &account,
                &smart_settings,
                FolderKind::Inbox,
                false,
                false,
                msgs,
                new_ids,
                5000,
            )
            .unwrap();
        assert!(otps.is_empty());
        // Promotion (305) is silenced and does not consume cap; newest 3 important (302, 303, 304) notify.
        assert_eq!(
            mails.iter().map(|m| (m.uid, m.category)).collect::<Vec<_>>(),
            vec![
                (302, MailCategory::Billing),
                (303, MailCategory::Order),
                (304, MailCategory::General),
            ]
        );

        // Switching to All mode allows UID 305 (Promotion) to notify because its dedup key was never burned.
        let all_settings = AppSettingsView {
            notification_mode: NotificationMode::All,
            notify_on_new_mail: true,
            ..Default::default()
        };
        let (_, mails_all) = engine
            .emit_incoming_notifications(
                &account,
                &all_settings,
                FolderKind::Inbox,
                false,
                false,
                vec![promo.clone()],
                HashSet::from([promo.id]),
                5001,
            )
            .unwrap();
        assert_eq!(mails_all.len(), 1);
        assert_eq!(mails_all[0].uid, 305);
        assert_eq!(mails_all[0].category, MailCategory::Promotion);
    }

    #[test]
    fn junk_folder_only_emits_otp_and_silences_all_normal_mail() {
        let db = Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap());
        let sink = Arc::new(RecordingSink::default());
        let engine = SyncEngine::new(db, sink.clone(), SyncPolicy::desktop());
        let account = test_account("a", true);
        let settings = AppSettingsView {
            notification_mode: NotificationMode::All,
            notify_on_new_mail: true,
            vip_senders: vec!["vip@important.com".into()],
            ..Default::default()
        };

        let mut gen = test_message("a", 401, None);
        gen.folder = FolderKind::Junk;
        gen.category = MailCategory::General;
        gen.from_email = "vip@important.com".into();

        let mut sec = test_message("a", 402, None);
        sec.folder = FolderKind::Junk;
        sec.category = MailCategory::Security;

        let mut promo = test_message("a", 403, None);
        promo.folder = FolderKind::Junk;
        promo.category = MailCategory::Promotion;

        let mut otp = test_message("a", 404, Some("778899"));
        otp.folder = FolderKind::Junk;

        let msgs = vec![gen, sec, promo, otp];
        let new_ids: HashSet<String> = msgs.iter().map(|m| m.id.clone()).collect();
        let (otps, mails) = engine
            .emit_incoming_notifications(
                &account,
                &settings,
                FolderKind::Junk,
                false,
                false,
                msgs,
                new_ids,
                5000,
            )
            .unwrap();
        assert_eq!(otps.len(), 1);
        assert_eq!(otps[0].otp_code, "778899");
        assert!(mails.is_empty());
    }

    #[test]
    fn otp_only_mode_allows_otp_and_vip_overrides() {
        let db = Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap());
        let sink = Arc::new(RecordingSink::default());
        let engine = SyncEngine::new(db, sink.clone(), SyncPolicy::desktop());
        let account = test_account("a", true);
        let settings = AppSettingsView {
            notification_mode: NotificationMode::OtpOnly,
            notify_on_new_mail: false,
            vip_senders: vec!["boss@corp.com".into()],
            ..Default::default()
        };

        let normal = test_message("a", 501, None);
        let mut vip_promo = test_message("a", 502, None);
        vip_promo.category = MailCategory::Promotion;
        vip_promo.from_email = "Boss@Corp.com".into();
        let otp = test_message("a", 503, Some("112233"));

        let msgs = vec![normal, vip_promo, otp];
        let new_ids: HashSet<String> = msgs.iter().map(|m| m.id.clone()).collect();
        let (otps, mails) = engine
            .emit_incoming_notifications(
                &account,
                &settings,
                FolderKind::Inbox,
                false,
                false,
                msgs,
                new_ids,
                5000,
            )
            .unwrap();
        assert_eq!(otps.len(), 1);
        assert_eq!(otps[0].uid, 503);
        assert_eq!(mails.len(), 1);
        assert_eq!(mails[0].uid, 502);
    }

    #[test]
    fn muted_sender_silences_normal_mail_but_still_allows_otp_and_exact_vip_override() {
        let db = Arc::new(Database::open_in_memory(Arc::new(crate::vault::MemoryVault)).unwrap());
        let sink = Arc::new(RecordingSink::default());
        let engine = SyncEngine::new(db, sink.clone(), SyncPolicy::desktop());
        let account = test_account("a", true);
        let settings = AppSettingsView {
            notification_mode: NotificationMode::All,
            notify_on_new_mail: true,
            muted_senders: vec!["@shop.com".into(), "noisy@service.com".into()],
            vip_senders: vec!["boss@shop.com".into(), "@bank.com".into()],
            ..Default::default()
        };

        let mut muted_normal = test_message("a", 601, None);
        muted_normal.from_email = "noisy@service.com".into();

        let mut muted_otp = test_message("a", 602, Some("246810"));
        muted_otp.from_email = "noisy@service.com".into();

        let mut domain_muted = test_message("a", 603, None);
        domain_muted.from_email = "promo@shop.com".into();

        let mut exact_vip_over_domain_mute = test_message("a", 604, None);
        exact_vip_over_domain_mute.from_email = "boss@shop.com".into();

        let msgs = vec![
            muted_normal,
            muted_otp,
            domain_muted,
            exact_vip_over_domain_mute,
        ];
        let new_ids: HashSet<String> = msgs.iter().map(|m| m.id.clone()).collect();
        let (otps, mails) = engine
            .emit_incoming_notifications(
                &account,
                &settings,
                FolderKind::Inbox,
                false,
                false,
                msgs,
                new_ids,
                5000,
            )
            .unwrap();
        assert_eq!(otps.len(), 1);
        assert_eq!(otps[0].uid, 602);
        assert_eq!(mails.len(), 1);
        assert_eq!(mails[0].uid, 604);

        // Domain matching boundary checks.
        let otp_only_with_bank_vip = AppSettingsView {
            notification_mode: NotificationMode::OtpOnly,
            notify_on_new_mail: false,
            vip_senders: vec!["@bank.com".into()],
            ..Default::default()
        };
        assert!(!should_notify_normal_mail(
            FolderKind::Inbox,
            MailCategory::General,
            "phish@evilbank.com",
            &otp_only_with_bank_vip
        ));
        assert!(should_notify_normal_mail(
            FolderKind::Inbox,
            MailCategory::General,
            "alert@mail.bank.com",
            &otp_only_with_bank_vip
        ));
    }
}
