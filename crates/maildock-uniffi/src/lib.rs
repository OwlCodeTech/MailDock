uniffi::setup_scaffolding!();

mod types;
use chrono::Utc;
use maildock_core::{
    db::{Database, DbOptions},
    error::{AppError, AppResult},
    events::NoopEventSink,
    mail::{
        oauth_outlook::{self, PendingOAuthStore},
        otp::parse_https_url,
    },
    models::{AccountSecret, ProviderKind},
    push,
    service::{self, MailService},
    sync::{SyncEngine, SyncPolicy},
    transfer,
    vault::SecretVault,
};
use std::{path::Path, sync::Arc};
use tokio::runtime::{Builder, Runtime};
pub use types::*;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiError {
    #[error("{message}")]
    MailDock { message: String },
    #[error("Vault error: {message}")]
    Vault { message: String },
}
impl From<AppError> for FfiError {
    fn from(err: AppError) -> Self {
        match err {
            AppError::Crypto(message) => Self::Vault { message },
            e => Self::MailDock {
                message: e.to_string(),
            },
        }
    }
}
impl From<uniffi::UnexpectedUniFFICallbackError> for FfiError {
    fn from(_: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Vault {
            message: "Vault callback failed".into(),
        }
    }
}

#[uniffi::export(callback_interface)]
pub trait ForeignSecretVault: Send + Sync {
    fn seal(&self, plaintext: Vec<u8>) -> Result<String, FfiError>;
    fn unseal(&self, sealed: String) -> Result<Vec<u8>, FfiError>;
}
struct ForeignVault(Box<dyn ForeignSecretVault>);
impl SecretVault for ForeignVault {
    fn seal(&self, plaintext: &[u8]) -> AppResult<String> {
        self.0
            .seal(plaintext.to_vec())
            .map_err(|e| AppError::Crypto(e.to_string()))
    }
    fn unseal(&self, sealed: &str) -> AppResult<Vec<u8>> {
        self.0
            .unseal(sealed.into())
            .map_err(|e| AppError::Crypto(e.to_string()))
    }
}

fn provider_scope(providers: Option<Vec<FfiProviderKind>>) -> Option<Vec<ProviderKind>> {
    providers.map(|v| v.into_iter().map(Into::into).collect())
}

/// Blocking facade. Call from Dispatchers.IO, including network and transfer operations.
#[derive(uniffi::Object)]
pub struct MailDockCore {
    runtime: Runtime,
    service: MailService,
}

#[uniffi::export]
impl MailDockCore {
    #[uniffi::constructor]
    pub fn new(db_path: String, vault: Box<dyn ForeignSecretVault>) -> Result<Arc<Self>, FfiError> {
        let runtime = Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .map_err(AppError::from)?;
        let db = Arc::new(Database::open_with_options(
            Path::new(&db_path),
            Arc::new(ForeignVault(vault)),
            DbOptions {
                mobile_low_memory: true,
            },
        )?);
        let sync_manager = Arc::new(SyncEngine::new(
            db.clone(),
            Arc::new(NoopEventSink),
            SyncPolicy::mobile(),
        ));
        Ok(Arc::new(Self {
            runtime,
            service: MailService {
                db,
                sync_manager,
                oauth_store: Arc::new(PendingOAuthStore::default()),
            },
        }))
    }

    pub fn list_accounts(&self) -> Result<Vec<FfiAccountSummary>, FfiError> {
        Ok(self
            .service
            .db
            .list_account_summaries()?
            .into_iter()
            .map(Into::into)
            .collect())
    }
    pub fn create_account(
        &self,
        input: FfiCreateAccountInput,
    ) -> Result<FfiAccountSummary, FfiError> {
        Ok(service::create_account(&self.service, input.into())?.into())
    }
    pub fn update_account(
        &self,
        input: FfiUpdateAccountInput,
    ) -> Result<FfiAccountSummary, FfiError> {
        Ok(self
            .runtime
            .block_on(service::update_account(&self.service, input.into()))?
            .into())
    }
    pub fn delete_account(&self, account_id: String) -> Result<(), FfiError> {
        Ok(self
            .runtime
            .block_on(service::delete_account(&self.service, account_id))?)
    }
    pub fn test_connection(
        &self,
        input: FfiTestConnectionInput,
    ) -> Result<FfiTestConnectionResult, FfiError> {
        Ok(self
            .runtime
            .block_on(service::test_connection(&self.service, input.into()))?
            .into())
    }
    pub fn begin_outlook_oauth(
        &self,
        client_id: String,
        tenant: String,
        redirect_uri: String,
    ) -> Result<FfiOutlookOAuthRequest, FfiError> {
        Ok(oauth_outlook::begin_outlook_pkce(&client_id, &tenant, &redirect_uri)?.into())
    }
    pub fn complete_outlook_oauth(
        &self,
        request: FfiOutlookOAuthRequest,
        callback_url: String,
        use_proxy: bool,
    ) -> Result<FfiOAuthStartResult, FfiError> {
        let proxy = self.service.sync_manager.proxy(use_proxy)?;
        let (secret, email_hint) = self.runtime.block_on(oauth_outlook::complete_outlook_pkce(
            &request.into(),
            &callback_url,
            proxy.as_ref(),
        ))?;
        let AccountSecret::OAuth2 { expires_at, .. } = secret else {
            return Err(AppError::OAuth("Invalid OAuth response".into()).into());
        };
        let session_id = self.service.oauth_store.insert(secret);
        Ok(FfiOAuthStartResult {
            session_id,
            email_hint,
            expires_at,
        })
    }
    pub fn list_vault_entries(
        &self,
        account_id: Option<String>,
        search: Option<String>,
    ) -> Result<Vec<FfiAccountVaultEntry>, FfiError> {
        Ok(self
            .service
            .db
            .list_vault_entries(account_id.as_deref(), search.as_deref())?
            .into_iter()
            .map(Into::into)
            .collect())
    }
    pub fn create_vault_entry(
        &self,
        input: FfiCreateVaultEntryInput,
    ) -> Result<FfiAccountVaultEntry, FfiError> {
        Ok(self.service.db.create_vault_entry(input.into())?.into())
    }
    pub fn update_vault_entry(
        &self,
        input: FfiUpdateVaultEntryInput,
    ) -> Result<FfiAccountVaultEntry, FfiError> {
        Ok(self.service.db.update_vault_entry(input.into())?.into())
    }
    pub fn delete_vault_entry(&self, entry_id: String) -> Result<(), FfiError> {
        Ok(self.service.db.delete_vault_entry(&entry_id)?)
    }

    pub fn list_attachments(
        &self,
        filter: FfiAttachmentFilter,
    ) -> Result<Vec<FfiAttachmentSummary>, FfiError> {
        Ok(self
            .service
            .db
            .list_attachments(&filter.into())?
            .into_iter()
            .map(Into::into)
            .collect())
    }
    pub fn get_attachment_cache_stats(
        &self,
        account_id: Option<String>,
    ) -> Result<FfiAttachmentCacheStats, FfiError> {
        Ok(self
            .service
            .db
            .get_attachment_cache_stats(account_id.as_deref())?
            .into())
    }
    pub fn download_attachment(
        &self,
        attachment_id: String,
        dest_dir: String,
    ) -> Result<FfiAttachmentSummary, FfiError> {
        Ok(self
            .runtime
            .block_on(service::download_attachment(
                &self.service,
                &attachment_id,
                Path::new(&dest_dir),
            ))?
            .into())
    }
    pub fn delete_local_attachment_file(&self, attachment_id: String) -> Result<u64, FfiError> {
        Ok(service::delete_local_attachment_file(
            &self.service.db,
            &attachment_id,
        )?)
    }
    pub fn clear_local_attachment_cache(
        &self,
        account_id: Option<String>,
    ) -> Result<u64, FfiError> {
        Ok(service::clear_local_attachment_cache(
            &self.service.db,
            account_id.as_deref(),
        )?)
    }

    pub fn list_messages(
        &self,
        filter: FfiMessageFilter,
    ) -> Result<Vec<FfiMessageSummary>, FfiError> {
        Ok(self
            .service
            .db
            .list_messages(&filter.into())?
            .into_iter()
            .map(Into::into)
            .collect())
    }
    pub fn get_message_detail(
        &self,
        message_id: String,
        load_remote_images: bool,
        dark_mode: bool,
    ) -> Result<FfiMessageDetail, FfiError> {
        Ok(service::get_message_detail(
            &self.service,
            message_id,
            load_remote_images,
            Some(dark_mode),
        )?
        .into())
    }
    pub fn mark_message_read(&self, message_id: String, is_read: bool) -> Result<(), FfiError> {
        Ok(self.service.db.mark_message_read(&message_id, is_read)?)
    }
    pub fn mark_message_starred(
        &self,
        message_id: String,
        is_starred: bool,
    ) -> Result<(), FfiError> {
        Ok(self
            .service
            .db
            .mark_message_starred(&message_id, is_starred)?)
    }
    pub fn send_mail(&self, input: FfiSendMailInput) -> Result<FfiSendMailResult, FfiError> {
        Ok(self
            .runtime
            .block_on(service::send_mail(&self.service, input.into()))?
            .into())
    }
    pub fn delete_message(&self, message_id: String) -> Result<FfiDeleteMessageResult, FfiError> {
        Ok(self
            .runtime
            .block_on(service::delete_message(&self.service, message_id))?
            .into())
    }
    pub fn restore_message(
        &self,
        message_id: String,
    ) -> Result<FfiRestoreMessageResult, FfiError> {
        Ok(self
            .runtime
            .block_on(service::restore_message(&self.service, message_id))?
            .into())
    }
    pub fn empty_trash(
        &self,
        account_id: Option<String>,
        providers: Option<Vec<FfiProviderKind>>,
    ) -> Result<FfiEmptyTrashResult, FfiError> {
        Ok(self
            .runtime
            .block_on(service::empty_trash(
                &self.service,
                account_id,
                provider_scope(providers),
            ))?
            .into())
    }
    pub fn mark_all_read(
        &self,
        account_id: Option<String>,
        providers: Option<Vec<FfiProviderKind>>,
        folder: Option<FfiFolderKind>,
    ) -> Result<(), FfiError> {
        Ok(self.service.db.mark_all_read_scoped(
            account_id.as_deref(),
            provider_scope(providers).as_deref(),
            folder.map(Into::into),
        )?)
    }
    pub fn get_folder_counts(
        &self,
        account_id: Option<String>,
        providers: Option<Vec<FfiProviderKind>>,
    ) -> Result<FfiFolderCounts, FfiError> {
        Ok(self
            .service
            .db
            .get_folder_counts(account_id.as_deref(), provider_scope(providers).as_deref())?
            .into())
    }
    pub fn sync_account_folder(
        &self,
        account_id: String,
        folder: FfiFolderKind,
    ) -> Result<FfiSyncOutcome, FfiError> {
        Ok(self
            .runtime
            .block_on(self.service.sync_manager.sync_account_folder(
                &account_id,
                folder.into(),
                false,
            ))?
            .into())
    }
    pub fn sync_all_inbox(&self) -> Result<FfiSyncBatchOutcome, FfiError> {
        Ok(self
            .runtime
            .block_on(self.service.sync_manager.sync_all_accounts())?
            .into())
    }
    pub fn sync_folder_for_scope(
        &self,
        folder: FfiFolderKind,
        account_id: Option<String>,
        providers: Option<Vec<FfiProviderKind>>,
    ) -> Result<FfiSyncBatchOutcome, FfiError> {
        Ok(self
            .runtime
            .block_on(self.service.sync_manager.sync_folder_for_scope(
                folder.into(),
                account_id.as_deref(),
                provider_scope(providers).as_deref(),
            ))?
            .into())
    }
    pub fn next_jittered_poll_delay_ms(&self) -> u64 {
        self.service.sync_manager.next_poll_delay().as_millis() as u64
    }
    pub fn get_settings(&self) -> Result<FfiAppSettingsView, FfiError> {
        Ok(self.service.db.get_settings_view()?.into())
    }
    pub fn update_settings(
        &self,
        input: FfiUpdateSettingsInput,
    ) -> Result<FfiAppSettingsView, FfiError> {
        Ok(self.service.db.update_settings(&input.into())?.into())
    }
    pub fn get_or_create_push_e2ee_key(&self) -> Result<String, FfiError> {
        Ok(self.service.db.ensure_push_e2ee_key()?)
    }
    pub fn regenerate_push_e2ee_key(&self) -> Result<String, FfiError> {
        Ok(self.service.db.regenerate_push_e2ee_key()?)
    }
    pub fn open_and_dedup_push_message(
        &self,
        raw_json: String,
    ) -> Result<Option<FfiPushOtpPayload>, FfiError> {
        Ok(
            push::open_and_dedup_push_message(&self.service.db, &raw_json, Utc::now().timestamp())?
                .map(Into::into),
        )
    }
    pub fn try_mark_notified(
        &self,
        account_id: String,
        dedup_key: String,
    ) -> Result<bool, FfiError> {
        Ok(self
            .service
            .db
            .try_mark_notified(&account_id, &dedup_key, Utc::now().timestamp())?)
    }
    pub fn export_encrypted_config(&self, input: FfiExportConfigInput) -> Result<String, FfiError> {
        Ok(transfer::export_from_database(
            &self.service.db,
            &input.into(),
        )?)
    }
    pub fn encode_transfer_qr_chunks(
        &self,
        sealed_json: String,
        max_chunk_chars: u32,
    ) -> Result<Vec<String>, FfiError> {
        Ok(transfer::encode_qr_chunks(
            &sealed_json,
            max_chunk_chars as usize,
        )?)
    }
    pub fn decode_transfer_qr_chunks(&self, chunks: Vec<String>) -> Result<String, FfiError> {
        Ok(transfer::decode_qr_chunks(&chunks)?)
    }
    pub fn import_encrypted_config(
        &self,
        sealed_json: String,
        passphrase: String,
        update_existing: bool,
    ) -> Result<FfiImportReport, FfiError> {
        Ok(transfer::import_into_database(
            &self.service.db,
            &sealed_json,
            &passphrase,
            update_existing.into(),
        )?
        .into())
    }
    pub fn parse_https_url_safe(&self, raw: String) -> Option<String> {
        parse_https_url(&raw).map(Into::into)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    struct Vault;
    impl ForeignSecretVault for Vault {
        fn seal(&self, plaintext: Vec<u8>) -> Result<String, FfiError> {
            Ok(serde_json::to_string(&plaintext).unwrap())
        }
        fn unseal(&self, sealed: String) -> Result<Vec<u8>, FfiError> {
            Ok(serde_json::from_str(&sealed).unwrap())
        }
    }

    #[test]
    fn mobile_facade_and_vault_callback() -> Result<(), FfiError> {
        let core = MailDockCore::new(":memory:".into(), Box::new(Vault))?;
        let batch = core.sync_all_inbox()?;
        assert!(batch.statuses.is_empty() && batch.new_mails.is_empty());
        let key = core.get_or_create_push_e2ee_key()?;
        assert_eq!(key, core.get_or_create_push_e2ee_key()?);
        let settings = core.get_settings()?;
        assert!(
            settings.push_e2ee_has_key
                && settings.auto_load_remote_images
                && settings.notify_on_new_mail
                && settings.notification_mode == FfiNotificationMode::SmartImportant
                && settings.vip_senders.is_empty()
                && settings.muted_senders.is_empty()
                && settings.poll_interval_sec == 30
        );
        let updated_settings = core.update_settings(FfiUpdateSettingsInput {
            proxy_enabled: None,
            proxy_protocol: None,
            proxy_host: None,
            proxy_port: None,
            proxy_username: None,
            proxy_password: None,
            poll_interval_sec: None,
            max_messages_per_account: None,
            theme: None,
            accent_color: None,
            notify_on_otp: None,
            notify_on_new_mail: None,
            notification_mode: Some(FfiNotificationMode::OtpOnly),
            vip_senders: Some(vec!["boss@corp.com".into()]),
            muted_senders: Some(vec!["promo.example.com".into()]),
            auto_copy_otp: None,
            auto_load_remote_images: None,
            launch_on_startup: None,
            start_minimized: None,
            close_to_tray: None,
            outlook_default_client_id: None,
            push_relay_enabled: None,
            push_relay_mode: None,
            push_relay_url: None,
            push_relay_token: None,
            push_device_token: None,
            push_e2ee_enabled: None,
            push_e2ee_key_b64: None,
            alias_domains: None,
        })?;
        assert_eq!(
            updated_settings.notification_mode,
            FfiNotificationMode::OtpOnly
        );
        assert!(!updated_settings.notify_on_new_mail);
        assert_eq!(updated_settings.vip_senders, vec!["boss@corp.com"]);
        assert_eq!(updated_settings.muted_senders, vec!["@promo.example.com"]);
        assert!(core
            .parse_https_url_safe("javascript:alert(0)".into())
            .is_none());
        assert!(core.try_mark_notified("a".into(), "mid:test".into())?);
        assert!(!core.try_mark_notified("a".into(), "mid:test".into())?);
        let counts = core.get_folder_counts(None, None)?;
        assert_eq!(
            (
                counts.trash,
                counts.trash_unread,
                counts.all_unread,
                counts.starred
            ),
            (0, 0, 0, 0)
        );
        assert!(core
            .list_messages(FfiMessageFilter {
                account_id: None,
                providers: None,
                folder: Some(FfiFolderKind::Trash),
                category: None,
                search: None,
                otp_only: None,
                unread_only: Some(true),
                starred_only: Some(true),
                limit: None,
                offset: None,
            })?
            .is_empty());
        assert!(core.mark_message_starred("missing".into(), true).is_err());
        assert!(core.delete_message("missing".into()).is_err());
        assert!(core.restore_message("missing".into()).is_err());
        let emptied = core.empty_trash(None, None)?;
        assert_eq!(emptied.deleted_count, 0);
        assert_eq!(emptied.affected_accounts, 0);
        assert!(emptied.failed_accounts.is_empty());
        let created = core.create_account(FfiCreateAccountInput {
            provider: FfiProviderKind::Custom,
            label: "SMTP Test".into(),
            color: "#2563eb".into(),
            email: "me@example.org".into(),
            imap_host: Some("imap.example.org".into()),
            imap_port: Some(993),
            smtp_host: Some("smtp.example.org".into()),
            smtp_port: Some(587),
            use_tls: Some(true),
            auth_type: FfiAuthType::Password,
            password: Some("secret".into()),
            oauth_session_id: None,
            oauth_client_id: None,
            use_proxy: false,
            notify_enabled: true,
        })?;
        assert_eq!(created.smtp_host.as_deref(), Some("smtp.example.org"));
        assert_eq!(created.smtp_port, Some(587));
        assert!(core
            .send_mail(FfiSendMailInput {
                account_id: created.id.clone(),
                to: vec![],
                cc: vec![],
                subject: "Empty To".into(),
                text_body: "Hello".into(),
                in_reply_to: None,
                references: None,
                attachments: vec![],
            })
            .is_err());
        Ok(())
    }
}
