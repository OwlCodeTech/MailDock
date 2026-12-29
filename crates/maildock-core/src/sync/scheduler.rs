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
        AccountRecord, AccountSecret, FolderKind, NewOtpEvent, ProviderKind, ProxyConfig,
        SyncStatusEvent,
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

fn should_emit_otps(folder: FolderKind, backfill: bool, cursor_reset: bool) -> bool {
    !backfill && !cursor_reset && matches!(folder, FolderKind::Inbox | FolderKind::Junk)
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
        let mut res = fetch_latest_messages(&ImapFetchParams {
            folder,
            cached_remote_mailbox: cursor.remote_mailbox,
            account_id: account.id.clone(),
            provider: account.provider,
            email: account.email,
            host: account.imap_host,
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
            });
        };
        if res.uid_validity_changed {
            self.db.clear_account_folder_messages(id, folder)?;
        }
        let mut new_ids: HashSet<_> = self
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
        if !account.notify_enabled || !should_emit_otps(folder, backfill, res.uid_validity_changed)
        {
            return Ok(SyncAccountOutcome {
                status: event,
                new_otps: vec![],
            });
        }
        let mut new_otps = Vec::new();
        // IMAP may return bodies out of order. Leave the most recent arrival on the clipboard.
        res.messages.sort_unstable_by_key(|m| m.uid);
        for msg in res.messages {
            let Some(code) = msg.otp_code else { continue };
            if !new_ids.remove(&msg.id) {
                continue;
            }
            let from_name = if msg.from_name.trim().is_empty() {
                msg.from_email
            } else {
                msg.from_name
            };
            let key = make_dedup_key(msg.message_id.as_deref(), msg.uid_validity, msg.uid);
            if !self.db.try_mark_notified(id, &key, now)? {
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
        }
        Ok(SyncAccountOutcome {
            status: event,
            new_otps,
        })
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
                        })
                }),
        )
        .await;
        let mut batch = SyncBatchOutcome::default();
        for outcome in outcomes {
            batch.statuses.push(outcome.status);
            batch.new_otps.extend(outcome.new_otps);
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

    #[test]
    fn otp_events_only_for_incoming_incremental_syncs() {
        for folder in [FolderKind::Inbox, FolderKind::Junk] {
            assert!(should_emit_otps(folder, false, false));
            assert!(!should_emit_otps(folder, true, false));
            assert!(!should_emit_otps(folder, false, true));
        }
        for folder in [FolderKind::Sent, FolderKind::Drafts, FolderKind::Trash] {
            assert!(!should_emit_otps(folder, false, false));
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
}
