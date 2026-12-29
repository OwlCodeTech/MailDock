use crate::{
    crypto::dpapi,
    db::Database,
    error::{AppError, AppResult},
    mail::{
        imap_client::{fetch_latest_messages, ImapFetchParams},
        oauth_outlook::{is_token_expiring, refresh_outlook_token},
    },
    models::{
        AccountRecord, AccountSecret, FolderKind, NewOtpEvent, ProviderKind, ProxyConfig,
        SyncStatusEvent,
    },
};
use chrono::Utc;
use futures::future::join_all;
use std::{
    collections::{HashMap, HashSet},
    sync::{Arc, Weak},
    time::Duration,
};
use tauri::{AppHandle, Emitter};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_notification::NotificationExt;
use tokio::sync::{Mutex, Notify, OwnedMutexGuard, Semaphore};

pub struct SyncManager {
    db: Arc<Database>,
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

impl SyncManager {
    pub fn new(db: Arc<Database>) -> Self {
        Self {
            db,
            accounts: Mutex::new(HashMap::new()),
            permits: Semaphore::new(4),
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

    pub(crate) fn proxy(&self, enabled: bool) -> AppResult<Option<ProxyConfig>> {
        enabled.then(|| self.db.get_proxy_config()).transpose()
    }

    // Caller holds the account lock from before reading the record until after persistence.
    pub(crate) async fn stored_secret(
        &self,
        account: &AccountRecord,
        proxy: Option<&ProxyConfig>,
    ) -> AppResult<AccountSecret> {
        let secret: AccountSecret = dpapi::unprotect_json(&account.secret_dpapi_b64)?;
        if let AccountSecret::OAuth2 { expires_at, .. } = &secret {
            if is_token_expiring(*expires_at, Utc::now().timestamp()) {
                let updated = refresh_outlook_token(&secret, proxy).await?;
                self.db
                    .update_account_secret(&account.id, &dpapi::protect_json(&updated)?)?;
                return Ok(updated);
            }
        }
        Ok(secret)
    }

    pub async fn sync_account(
        &self,
        app: &AppHandle,
        account_id: &str,
        is_initial_backfill: bool,
    ) -> AppResult<SyncStatusEvent> {
        self.sync_account_folder(app, account_id, FolderKind::Inbox, is_initial_backfill)
            .await
    }

    pub async fn sync_account_folder(
        &self,
        app: &AppHandle,
        account_id: &str,
        folder: FolderKind,
        is_initial_backfill: bool,
    ) -> AppResult<SyncStatusEvent> {
        let _lock = self.lock_account(account_id).await;
        let _ = app.emit("sync:status", status(account_id, "syncing", None));
        let result = self
            .run_sync(app, account_id, folder, is_initial_backfill)
            .await;
        if let Err(error) = &result {
            let message = error.to_string();
            if let Err(e) = self.db.update_account_error(account_id, Some(&message)) {
                tracing::warn!("无法保存同步错误: {e}");
            }
            let _ = app.emit("sync:status", status(account_id, "error", Some(message)));
        }
        result
    }

    async fn run_sync(
        &self,
        app: &AppHandle,
        id: &str,
        folder: FolderKind,
        is_initial_backfill: bool,
    ) -> AppResult<SyncStatusEvent> {
        let _permit = self
            .permits
            .acquire()
            .await
            .map_err(|_| AppError::Internal("同步服务已停止".into()))?;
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
            max_messages: settings.max_messages_per_account,
        })
        .await?;
        let Some(mailbox) = res.resolved_mailbox.as_deref() else {
            // An unavailable optional folder must not erase cached mail or advance its cursor.
            let mut event = status(id, "idle", None);
            event.synced_at = cursor.last_sync_at;
            let _ = app.emit("sync:status", &event);
            return Ok(event);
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
        let _ = app.emit("sync:status", &event);
        let _ = app.emit(
            "mail:updated",
            serde_json::json!({"accountId": id, "folder":folder, "newCount": event.new_count}),
        );
        if !should_emit_otps(folder, backfill, res.uid_validity_changed) {
            return Ok(event);
        }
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
            let mut otp = NewOtpEvent {
                auto_copied: false,
                message_id: msg.id,
                account_id: account.id.clone(),
                account_label: account.label.clone(),
                account_color: account.color.clone(),
                from_name,
                subject: msg.subject,
                otp_code: code,
                date_ts: msg.date_ts,
            };
            if settings.auto_copy_otp {
                otp.auto_copied = app.clipboard().write_text(&otp.otp_code).is_ok();
                if !otp.auto_copied {
                    tracing::warn!("无法自动复制验证码");
                }
            }
            let _ = app.emit("otp:new", &otp);
            if settings.notify_on_otp {
                let suffix = if otp.auto_copied {
                    "（已自动复制）"
                } else {
                    ""
                };
                if let Err(e) = app
                    .notification()
                    .builder()
                    .title(format!("新验证码 {}{suffix}", otp.otp_code))
                    .body(format!(
                        "[{}] {} — {}",
                        account.label, otp.from_name, otp.subject
                    ))
                    .show()
                {
                    tracing::warn!("无法发送验证码通知: {e}");
                }
            }
        }
        Ok(event)
    }

    pub async fn sync_all_accounts(&self, app: &AppHandle) -> Vec<SyncStatusEvent> {
        self.sync_folder_for_scope(app, FolderKind::Inbox, None, None)
            .await
    }

    pub async fn sync_folder_for_scope(
        &self,
        app: &AppHandle,
        folder: FolderKind,
        account_id: Option<&str>,
        providers: Option<&[ProviderKind]>,
    ) -> Vec<SyncStatusEvent> {
        let accounts = match self.db.list_account_records() {
            Ok(accounts) => accounts,
            Err(e) => {
                tracing::error!("无法获取邮箱列表: {e}");
                return Vec::new();
            }
        };
        join_all(
            accounts
                .into_iter()
                .filter(|a| {
                    a.enabled
                        && account_id.is_none_or(|id| a.id == id)
                        && providers
                            .is_none_or(|group| group.is_empty() || group.contains(&a.provider))
                })
                .map(|a| async move {
                    self.sync_account_folder(app, &a.id, folder, false)
                        .await
                        .unwrap_or_else(|err| status(&a.id, "error", Some(err.to_string())))
                }),
        )
        .await
    }

    pub fn start_polling_loop(self: Arc<Self>, app: AppHandle) {
        tauri::async_runtime::spawn(async move {
            tokio::time::sleep(Duration::from_secs(2)).await;
            self.sync_all_accounts(&app).await;
            loop {
                let settings = self.db.get_settings_view().unwrap_or_default();
                tokio::select! {
                    _ = self.poll_wakeup.notified() => continue,
                    _ = tokio::time::sleep(Duration::from_secs(settings.poll_interval_sec)) => {
                        self.sync_all_accounts(&app).await;
                    }
                }
            }
        });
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
        for folder in [FolderKind::Sent, FolderKind::Drafts] {
            assert!(!should_emit_otps(folder, false, false));
        }
    }

    #[tokio::test]
    async fn locks_serialize_only_the_same_account() {
        let manager = SyncManager::new(Arc::new(Database::open_in_memory().unwrap()));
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
}
