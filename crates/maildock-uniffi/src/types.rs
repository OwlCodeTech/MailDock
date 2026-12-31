//! Typed Kotlin records keep credentials out of account summaries and message views.
use maildock_core::{
    mail::oauth_outlook::OutlookOAuthRequest,
    models::*,
    push::PushOtpPayload,
    sync::{SyncAccountOutcome, SyncBatchOutcome},
    transfer::{ExportConfigInput, ImportReport},
};

macro_rules! ffi_enum {
    ($ffi:ident,$core:ident,$($variant:ident),+)=> {
        #[derive(uniffi::Enum,Clone,Copy,Debug,PartialEq,Eq)]
        pub enum $ffi { $($variant),+ }
        impl From<$core> for $ffi{
            fn from(value:$core)->Self{match value{$($core::$variant=>Self::$variant),+}}
        }
        impl From<$ffi> for $core{
            fn from(value:$ffi)->Self{match value{$($ffi::$variant=>Self::$variant),+}}
        }
    }
}

ffi_enum!(FfiFolderKind, FolderKind, Inbox, Junk, Sent, Drafts, Trash);
ffi_enum!(
    FfiMailCategory,
    MailCategory,
    Otp,
    Security,
    Billing,
    Order,
    Promotion,
    General
);
ffi_enum!(
    FfiNotificationMode,
    NotificationMode,
    OtpOnly,
    SmartImportant,
    All
);
ffi_enum!(
    FfiProviderKind,
    ProviderKind,
    Gmail,
    Qq,
    Netease163,
    Netease126,
    Outlook,
    Custom
);
ffi_enum!(FfiAuthType, AuthType, Password, OAuth2);
ffi_enum!(FfiProxyProtocol, ProxyProtocol, Http, Socks5);
ffi_enum!(FfiThemeMode, ThemeMode, System, Light, Dark);
ffi_enum!(
    FfiPushRelayMode,
    PushRelayMode,
    Disabled,
    Webhook,
    Ntfy,
    FcmRelay
);

#[derive(uniffi::Record)]
pub struct FfiCreateAccountInput {
    pub provider: FfiProviderKind,
    pub label: String,
    pub color: String,
    pub email: String,
    pub imap_host: Option<String>,
    pub imap_port: Option<u16>,
    #[uniffi(default = None)]
    pub smtp_host: Option<String>,
    #[uniffi(default = None)]
    pub smtp_port: Option<u16>,
    pub use_tls: Option<bool>,
    pub auth_type: FfiAuthType,
    pub password: Option<String>,
    pub oauth_session_id: Option<String>,
    pub oauth_client_id: Option<String>,
    pub use_proxy: bool,
    pub notify_enabled: bool,
}
impl From<FfiCreateAccountInput> for CreateAccountInput {
    fn from(value: FfiCreateAccountInput) -> Self {
        Self {
            provider: value.provider.into(),
            label: value.label,
            color: value.color,
            email: value.email,
            imap_host: value.imap_host,
            imap_port: value.imap_port,
            smtp_host: value.smtp_host,
            smtp_port: value.smtp_port,
            use_tls: value.use_tls,
            auth_type: value.auth_type.into(),
            password: value.password,
            oauth_session_id: value.oauth_session_id,
            oauth_client_id: value.oauth_client_id,
            use_proxy: value.use_proxy,
            notify_enabled: value.notify_enabled,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiUpdateAccountInput {
    pub id: String,
    pub label: Option<String>,
    pub color: Option<String>,
    pub imap_host: Option<String>,
    pub imap_port: Option<u16>,
    #[uniffi(default = None)]
    pub smtp_host: Option<String>,
    #[uniffi(default = None)]
    pub smtp_port: Option<u16>,
    pub use_tls: Option<bool>,
    pub password: Option<String>,
    pub oauth_session_id: Option<String>,
    pub oauth_client_id: Option<String>,
    pub use_proxy: Option<bool>,
    pub enabled: Option<bool>,
    pub notify_enabled: Option<bool>,
}
impl From<FfiUpdateAccountInput> for UpdateAccountInput {
    fn from(value: FfiUpdateAccountInput) -> Self {
        Self {
            id: value.id,
            label: value.label,
            color: value.color,
            imap_host: value.imap_host,
            imap_port: value.imap_port,
            smtp_host: value.smtp_host,
            smtp_port: value.smtp_port,
            use_tls: value.use_tls,
            password: value.password,
            oauth_session_id: value.oauth_session_id,
            oauth_client_id: value.oauth_client_id,
            use_proxy: value.use_proxy,
            enabled: value.enabled,
            notify_enabled: value.notify_enabled,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiTestConnectionInput {
    pub provider: FfiProviderKind,
    pub email: String,
    pub imap_host: Option<String>,
    pub imap_port: Option<u16>,
    pub use_tls: Option<bool>,
    pub auth_type: FfiAuthType,
    pub password: Option<String>,
    pub oauth_session_id: Option<String>,
    pub existing_account_id: Option<String>,
    pub use_proxy: bool,
}
impl From<FfiTestConnectionInput> for TestConnectionInput {
    fn from(value: FfiTestConnectionInput) -> Self {
        Self {
            provider: value.provider.into(),
            email: value.email,
            imap_host: value.imap_host,
            imap_port: value.imap_port,
            use_tls: value.use_tls,
            auth_type: value.auth_type.into(),
            password: value.password,
            oauth_session_id: value.oauth_session_id,
            existing_account_id: value.existing_account_id,
            use_proxy: value.use_proxy,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiMessageFilter {
    pub account_id: Option<String>,
    pub providers: Option<Vec<FfiProviderKind>>,
    pub folder: Option<FfiFolderKind>,
    pub category: Option<FfiMailCategory>,
    pub search: Option<String>,
    pub otp_only: Option<bool>,
    pub unread_only: Option<bool>,
    pub starred_only: Option<bool>,
    pub limit: Option<u32>,
    pub offset: Option<u32>,
}
impl From<FfiMessageFilter> for MessageFilter {
    fn from(value: FfiMessageFilter) -> Self {
        Self {
            account_id: value.account_id,
            providers: value
                .providers
                .map(|v| v.into_iter().map(Into::into).collect()),
            folder: value.folder.map(Into::into),
            category: value.category.map(Into::into),
            search: value.search,
            otp_only: value.otp_only,
            unread_only: value.unread_only,
            starred_only: value.starred_only,
            limit: value.limit,
            offset: value.offset,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiUpdateSettingsInput {
    pub proxy_enabled: Option<bool>,
    pub proxy_protocol: Option<FfiProxyProtocol>,
    pub proxy_host: Option<String>,
    pub proxy_port: Option<u16>,
    pub proxy_username: Option<String>,
    pub proxy_password: Option<String>,
    pub poll_interval_sec: Option<u64>,
    pub max_messages_per_account: Option<u32>,
    pub theme: Option<FfiThemeMode>,
    pub accent_color: Option<String>,
    pub notify_on_otp: Option<bool>,
    pub notify_on_new_mail: Option<bool>,
    #[uniffi(default = None)]
    pub notification_mode: Option<FfiNotificationMode>,
    #[uniffi(default = None)]
    pub vip_senders: Option<Vec<String>>,
    #[uniffi(default = None)]
    pub muted_senders: Option<Vec<String>>,
    pub auto_copy_otp: Option<bool>,
    pub auto_load_remote_images: Option<bool>,
    pub launch_on_startup: Option<bool>,
    pub start_minimized: Option<bool>,
    pub close_to_tray: Option<bool>,
    pub outlook_default_client_id: Option<String>,
    pub push_relay_enabled: Option<bool>,
    pub push_relay_mode: Option<FfiPushRelayMode>,
    pub push_relay_url: Option<String>,
    pub push_relay_token: Option<String>,
    pub push_device_token: Option<String>,
    pub push_e2ee_enabled: Option<bool>,
    pub push_e2ee_key_b64: Option<String>,
    pub alias_domains: Option<Vec<String>>,
}
impl From<FfiUpdateSettingsInput> for UpdateSettingsInput {
    fn from(value: FfiUpdateSettingsInput) -> Self {
        Self {
            proxy_enabled: value.proxy_enabled,
            proxy_protocol: value.proxy_protocol.map(Into::into),
            proxy_host: value.proxy_host,
            proxy_port: value.proxy_port,
            proxy_username: value.proxy_username,
            proxy_password: value.proxy_password,
            poll_interval_sec: value.poll_interval_sec,
            max_messages_per_account: value.max_messages_per_account,
            theme: value.theme.map(Into::into),
            accent_color: value.accent_color,
            notify_on_otp: value.notify_on_otp,
            notify_on_new_mail: value.notify_on_new_mail,
            notification_mode: value.notification_mode.map(Into::into),
            vip_senders: value.vip_senders,
            muted_senders: value.muted_senders,
            auto_copy_otp: value.auto_copy_otp,
            auto_load_remote_images: value.auto_load_remote_images,
            launch_on_startup: value.launch_on_startup,
            start_minimized: value.start_minimized,
            close_to_tray: value.close_to_tray,
            outlook_default_client_id: value.outlook_default_client_id,
            push_relay_enabled: value.push_relay_enabled,
            push_relay_mode: value.push_relay_mode.map(Into::into),
            push_relay_url: value.push_relay_url,
            push_relay_token: value.push_relay_token,
            push_device_token: value.push_device_token,
            push_e2ee_enabled: value.push_e2ee_enabled,
            push_e2ee_key_b64: value.push_e2ee_key_b64,
            alias_domains: value.alias_domains,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiExportConfigInput {
    pub account_ids: Option<Vec<String>>,
    pub include_proxy: bool,
    pub include_push_pairing: bool,
    pub passphrase: String,
}
impl From<FfiExportConfigInput> for ExportConfigInput {
    fn from(value: FfiExportConfigInput) -> Self {
        Self {
            account_ids: value.account_ids,
            include_proxy: value.include_proxy,
            include_push_pairing: value.include_push_pairing,
            passphrase: value.passphrase,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiOutlookOAuthRequest {
    pub authorize_url: String,
    pub state: String,
    pub code_verifier: String,
    pub redirect_uri: String,
    pub client_id: String,
    pub tenant: String,
}
impl From<OutlookOAuthRequest> for FfiOutlookOAuthRequest {
    fn from(value: OutlookOAuthRequest) -> Self {
        Self {
            authorize_url: value.authorize_url,
            state: value.state,
            code_verifier: value.code_verifier,
            redirect_uri: value.redirect_uri,
            client_id: value.client_id,
            tenant: value.tenant,
        }
    }
}
impl From<FfiOutlookOAuthRequest> for OutlookOAuthRequest {
    fn from(value: FfiOutlookOAuthRequest) -> Self {
        Self {
            authorize_url: value.authorize_url,
            state: value.state,
            code_verifier: value.code_verifier,
            redirect_uri: value.redirect_uri,
            client_id: value.client_id,
            tenant: value.tenant,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiAccountSummary {
    pub id: String,
    pub provider: FfiProviderKind,
    pub label: String,
    pub color: String,
    pub email: String,
    pub imap_host: String,
    pub imap_port: u16,
    pub use_tls: bool,
    pub auth_type: FfiAuthType,
    pub use_proxy: bool,
    pub enabled: bool,
    pub has_secret: bool,
    pub oauth_connected: bool,
    pub oauth_client_id: Option<String>,
    pub last_sync_at: Option<i64>,
    pub last_error: Option<String>,
    pub message_count: u32,
    pub unread_count: u32,
    pub otp_count: u32,
    pub created_at: i64,
    pub notify_enabled: bool,
    #[uniffi(default = 0)]
    pub vault_entry_count: u32,
    #[uniffi(default = None)]
    pub smtp_host: Option<String>,
    #[uniffi(default = None)]
    pub smtp_port: Option<u16>,
}
impl From<AccountSummary> for FfiAccountSummary {
    fn from(value: AccountSummary) -> Self {
        Self {
            id: value.id,
            provider: value.provider.into(),
            label: value.label,
            color: value.color,
            email: value.email,
            imap_host: value.imap_host,
            imap_port: value.imap_port,
            smtp_host: value.smtp_host,
            smtp_port: value.smtp_port,
            use_tls: value.use_tls,
            auth_type: value.auth_type.into(),
            use_proxy: value.use_proxy,
            enabled: value.enabled,
            has_secret: value.has_secret,
            oauth_connected: value.oauth_connected,
            oauth_client_id: value.oauth_client_id,
            last_sync_at: value.last_sync_at,
            last_error: value.last_error,
            message_count: value.message_count,
            unread_count: value.unread_count,
            otp_count: value.otp_count,
            vault_entry_count: value.vault_entry_count,
            created_at: value.created_at,
            notify_enabled: value.notify_enabled,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiTestConnectionResult {
    pub ok: bool,
    pub message: String,
    pub inbox_total: Option<u32>,
    pub latency_ms: u64,
}
impl From<TestConnectionResult> for FfiTestConnectionResult {
    fn from(value: TestConnectionResult) -> Self {
        Self {
            ok: value.ok,
            message: value.message,
            inbox_total: value.inbox_total,
            latency_ms: value.latency_ms,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiOAuthStartResult {
    pub session_id: String,
    pub email_hint: Option<String>,
    pub expires_at: i64,
}
impl From<OAuthStartResult> for FfiOAuthStartResult {
    fn from(value: OAuthStartResult) -> Self {
        Self {
            session_id: value.session_id,
            email_hint: value.email_hint,
            expires_at: value.expires_at,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiMessageSummary {
    pub folder: FfiFolderKind,
    pub category: FfiMailCategory,
    pub has_action_link: bool,
    pub id: String,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub account_email: String,
    pub provider: FfiProviderKind,
    pub uid: u32,
    pub subject: String,
    pub from_name: String,
    pub from_email: String,
    pub to_raw: String,
    pub date_ts: i64,
    pub snippet: String,
    pub otp_code: Option<String>,
    pub otp_confidence: u8,
    pub is_read_local: bool,
    pub is_starred: bool,
    pub has_html: bool,
    pub fetched_at: i64,
}
impl From<MessageSummary> for FfiMessageSummary {
    fn from(value: MessageSummary) -> Self {
        Self {
            folder: value.folder.into(),
            category: value.category.into(),
            has_action_link: value.has_action_link,
            id: value.id,
            account_id: value.account_id,
            account_label: value.account_label,
            account_color: value.account_color,
            account_email: value.account_email,
            provider: value.provider.into(),
            uid: value.uid,
            subject: value.subject,
            from_name: value.from_name,
            from_email: value.from_email,
            to_raw: value.to_raw,
            date_ts: value.date_ts,
            snippet: value.snippet,
            otp_code: value.otp_code,
            otp_confidence: value.otp_confidence,
            is_read_local: value.is_read_local,
            is_starred: value.is_starred,
            has_html: value.has_html,
            fetched_at: value.fetched_at,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiMessageDetail {
    pub action_links: Vec<FfiActionLink>,
    pub dark_reader_applied: bool,
    pub summary: FfiMessageSummary,
    pub to_raw: String,
    pub message_id: Option<String>,
    pub text_body: Option<String>,
    pub sanitized_html: Option<String>,
    pub has_remote_images: bool,
    pub remote_images_loaded: bool,
    #[uniffi(default = [])]
    pub attachments: Vec<FfiAttachmentSummary>,
}
impl From<MessageDetail> for FfiMessageDetail {
    fn from(value: MessageDetail) -> Self {
        Self {
            attachments: value.attachments.into_iter().map(Into::into).collect(),
            action_links: value.action_links.into_iter().map(Into::into).collect(),
            dark_reader_applied: value.dark_reader_applied,
            summary: value.summary.into(),
            to_raw: value.to_raw,
            message_id: value.message_id,
            text_body: value.text_body,
            sanitized_html: value.sanitized_html,
            has_remote_images: value.has_remote_images,
            remote_images_loaded: value.remote_images_loaded,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiActionLink {
    pub label: String,
    pub url: String,
    pub domain: String,
}
impl From<ActionLink> for FfiActionLink {
    fn from(value: ActionLink) -> Self {
        Self {
            label: value.label,
            url: value.url,
            domain: value.domain,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiFolderCounts {
    pub inbox: u32,
    pub inbox_unread: u32,
    pub junk: u32,
    pub junk_unread: u32,
    pub sent: u32,
    pub drafts: u32,
    pub trash: u32,
    pub trash_unread: u32,
    pub all_unread: u32,
    pub starred: u32,
}
impl From<FolderCounts> for FfiFolderCounts {
    fn from(value: FolderCounts) -> Self {
        Self {
            inbox: value.inbox,
            inbox_unread: value.inbox_unread,
            junk: value.junk,
            junk_unread: value.junk_unread,
            sent: value.sent,
            drafts: value.drafts,
            trash: value.trash,
            trash_unread: value.trash_unread,
            all_unread: value.all_unread,
            starred: value.starred,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiAppSettingsView {
    pub proxy_enabled: bool,
    pub proxy_protocol: FfiProxyProtocol,
    pub proxy_host: String,
    pub proxy_port: u16,
    pub proxy_username: Option<String>,
    pub proxy_has_password: bool,
    pub poll_interval_sec: u64,
    pub max_messages_per_account: u32,
    pub theme: FfiThemeMode,
    pub accent_color: String,
    pub notify_on_otp: bool,
    pub notify_on_new_mail: bool,
    pub notification_mode: FfiNotificationMode,
    pub vip_senders: Vec<String>,
    pub muted_senders: Vec<String>,
    pub auto_copy_otp: bool,
    pub auto_load_remote_images: bool,
    pub launch_on_startup: bool,
    pub start_minimized: bool,
    pub close_to_tray: bool,
    pub outlook_default_client_id: Option<String>,
    pub push_relay_enabled: bool,
    pub push_relay_mode: FfiPushRelayMode,
    pub push_relay_url: Option<String>,
    pub push_relay_has_token: bool,
    pub push_device_token: Option<String>,
    pub push_e2ee_enabled: bool,
    pub push_e2ee_has_key: bool,
    pub alias_domains: Vec<String>,
}
impl From<AppSettingsView> for FfiAppSettingsView {
    fn from(value: AppSettingsView) -> Self {
        Self {
            proxy_enabled: value.proxy_enabled,
            proxy_protocol: value.proxy_protocol.into(),
            proxy_host: value.proxy_host,
            proxy_port: value.proxy_port,
            proxy_username: value.proxy_username,
            proxy_has_password: value.proxy_has_password,
            poll_interval_sec: value.poll_interval_sec,
            max_messages_per_account: value.max_messages_per_account,
            theme: value.theme.into(),
            accent_color: value.accent_color,
            notify_on_otp: value.notify_on_otp,
            notify_on_new_mail: value.notify_on_new_mail,
            notification_mode: value.notification_mode.into(),
            vip_senders: value.vip_senders,
            muted_senders: value.muted_senders,
            auto_copy_otp: value.auto_copy_otp,
            auto_load_remote_images: value.auto_load_remote_images,
            launch_on_startup: value.launch_on_startup,
            start_minimized: value.start_minimized,
            close_to_tray: value.close_to_tray,
            outlook_default_client_id: value.outlook_default_client_id,
            push_relay_enabled: value.push_relay_enabled,
            push_relay_mode: value.push_relay_mode.into(),
            push_relay_url: value.push_relay_url,
            push_relay_has_token: value.push_relay_has_token,
            push_device_token: value.push_device_token,
            push_e2ee_enabled: value.push_e2ee_enabled,
            push_e2ee_has_key: value.push_e2ee_has_key,
            alias_domains: value.alias_domains,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiSyncStatusEvent {
    pub account_id: String,
    pub state: String,
    pub error: Option<String>,
    pub synced_at: Option<i64>,
    pub new_count: u32,
}
impl From<SyncStatusEvent> for FfiSyncStatusEvent {
    fn from(value: SyncStatusEvent) -> Self {
        Self {
            account_id: value.account_id,
            state: value.state,
            error: value.error,
            synced_at: value.synced_at,
            new_count: value.new_count,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiNewOtpEvent {
    pub auto_copied: bool,
    pub local_message_id: String,
    pub message_id: Option<String>,
    pub uid_validity: u32,
    pub uid: u32,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub from_name: String,
    pub subject: String,
    pub otp_code: String,
    pub date_ts: i64,
}
impl From<NewOtpEvent> for FfiNewOtpEvent {
    fn from(value: NewOtpEvent) -> Self {
        Self {
            auto_copied: value.auto_copied,
            local_message_id: value.local_message_id,
            message_id: value.message_id,
            uid_validity: value.uid_validity,
            uid: value.uid,
            account_id: value.account_id,
            account_label: value.account_label,
            account_color: value.account_color,
            from_name: value.from_name,
            subject: value.subject,
            otp_code: value.otp_code,
            date_ts: value.date_ts,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiNewMailEvent {
    pub local_message_id: String,
    pub message_id: Option<String>,
    pub uid_validity: u32,
    pub uid: u32,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub from_name: String,
    pub from_email: String,
    pub subject: String,
    pub snippet: String,
    pub date_ts: i64,
    pub category: FfiMailCategory,
}
impl From<NewMailEvent> for FfiNewMailEvent {
    fn from(value: NewMailEvent) -> Self {
        Self {
            local_message_id: value.local_message_id,
            message_id: value.message_id,
            uid_validity: value.uid_validity,
            uid: value.uid,
            account_id: value.account_id,
            account_label: value.account_label,
            account_color: value.account_color,
            from_name: value.from_name,
            from_email: value.from_email,
            subject: value.subject,
            snippet: value.snippet,
            date_ts: value.date_ts,
            category: value.category.into(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiSyncOutcome {
    pub status: FfiSyncStatusEvent,
    pub new_otps: Vec<FfiNewOtpEvent>,
    pub new_mails: Vec<FfiNewMailEvent>,
}
impl From<SyncAccountOutcome> for FfiSyncOutcome {
    fn from(value: SyncAccountOutcome) -> Self {
        Self {
            status: value.status.into(),
            new_otps: value.new_otps.into_iter().map(Into::into).collect(),
            new_mails: value.new_mails.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiSyncBatchOutcome {
    pub statuses: Vec<FfiSyncStatusEvent>,
    pub new_otps: Vec<FfiNewOtpEvent>,
    pub new_mails: Vec<FfiNewMailEvent>,
}
impl From<SyncBatchOutcome> for FfiSyncBatchOutcome {
    fn from(value: SyncBatchOutcome) -> Self {
        Self {
            statuses: value.statuses.into_iter().map(Into::into).collect(),
            new_otps: value.new_otps.into_iter().map(Into::into).collect(),
            new_mails: value.new_mails.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiPushOtpPayload {
    pub event_id: String,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub from_name: String,
    pub subject: String,
    pub otp_code: String,
    pub message_id: Option<String>,
    pub uid_validity: u32,
    pub uid: u32,
    pub date_ts: i64,
}
impl From<PushOtpPayload> for FfiPushOtpPayload {
    fn from(value: PushOtpPayload) -> Self {
        Self {
            event_id: value.event_id,
            account_id: value.account_id,
            account_label: value.account_label,
            account_color: value.account_color,
            from_name: value.from_name,
            subject: value.subject,
            otp_code: value.otp_code,
            message_id: value.message_id,
            uid_validity: value.uid_validity,
            uid: value.uid,
            date_ts: value.date_ts,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiImportReport {
    pub added: u32,
    pub updated: u32,
    pub skipped: u32,
    pub proxy_imported: bool,
    pub push_pairing_imported: bool,
}
impl From<ImportReport> for FfiImportReport {
    fn from(value: ImportReport) -> Self {
        Self {
            added: value.added,
            updated: value.updated,
            skipped: value.skipped,
            proxy_imported: value.proxy_imported,
            push_pairing_imported: value.push_pairing_imported,
        }
    }
}
ffi_enum!(FfiVaultEntryKind, VaultEntryKind, Credential, Note);
ffi_enum!(
    FfiAttachmentFileKind,
    AttachmentFileKind,
    Image,
    Video,
    Document,
    Audio,
    Archive,
    Other
);

#[derive(uniffi::Record)]
pub struct FfiAccountVaultEntry {
    pub id: String,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub account_email: String,
    pub entry_kind: FfiVaultEntryKind,
    pub title: String,
    pub username: Option<String>,
    pub password: Option<String>,
    pub url: Option<String>,
    pub note: String,
    pub created_at: i64,
    pub updated_at: i64,
}
impl From<AccountVaultEntry> for FfiAccountVaultEntry {
    fn from(value: AccountVaultEntry) -> Self {
        Self {
            id: value.id,
            account_id: value.account_id,
            account_label: value.account_label,
            account_color: value.account_color,
            account_email: value.account_email,
            entry_kind: value.entry_kind.into(),
            title: value.title,
            username: value.username,
            password: value.password,
            url: value.url,
            note: value.note,
            created_at: value.created_at,
            updated_at: value.updated_at,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiCreateVaultEntryInput {
    pub account_id: String,
    pub entry_kind: FfiVaultEntryKind,
    pub title: String,
    pub username: Option<String>,
    pub password: Option<String>,
    pub url: Option<String>,
    pub note: String,
}
impl From<FfiCreateVaultEntryInput> for CreateVaultEntryInput {
    fn from(value: FfiCreateVaultEntryInput) -> Self {
        Self {
            account_id: value.account_id,
            entry_kind: value.entry_kind.into(),
            title: value.title,
            username: value.username,
            password: value.password,
            url: value.url,
            note: value.note,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiUpdateVaultEntryInput {
    pub id: String,
    pub entry_kind: Option<FfiVaultEntryKind>,
    pub title: Option<String>,
    pub username: Option<String>,
    pub password: Option<String>,
    pub url: Option<String>,
    pub note: Option<String>,
}
impl From<FfiUpdateVaultEntryInput> for UpdateVaultEntryInput {
    fn from(value: FfiUpdateVaultEntryInput) -> Self {
        Self {
            id: value.id,
            entry_kind: value.entry_kind.map(Into::into),
            title: value.title,
            username: value.username,
            password: value.password,
            url: value.url,
            note: value.note,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiAttachmentSummary {
    pub id: String,
    pub message_id: Option<String>,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub account_email: String,
    pub message_subject: Option<String>,
    pub part_index: u32,
    pub filename: String,
    pub mime_type: String,
    pub file_kind: FfiAttachmentFileKind,
    pub size_bytes: u64,
    pub local_path: Option<String>,
    pub downloaded_at: Option<i64>,
    pub created_at: i64,
}
impl From<AttachmentSummary> for FfiAttachmentSummary {
    fn from(value: AttachmentSummary) -> Self {
        Self {
            id: value.id,
            message_id: value.message_id,
            account_id: value.account_id,
            account_label: value.account_label,
            account_color: value.account_color,
            account_email: value.account_email,
            message_subject: value.message_subject,
            part_index: value.part_index,
            filename: value.filename,
            mime_type: value.mime_type,
            file_kind: value.file_kind.into(),
            size_bytes: value.size_bytes,
            local_path: value.local_path,
            downloaded_at: value.downloaded_at,
            created_at: value.created_at,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiAttachmentFilter {
    pub account_id: Option<String>,
    pub file_kind: Option<FfiAttachmentFileKind>,
    pub downloaded_only: Option<bool>,
    pub search: Option<String>,
    pub limit: Option<u32>,
    pub offset: Option<u32>,
}
impl From<FfiAttachmentFilter> for AttachmentFilter {
    fn from(value: FfiAttachmentFilter) -> Self {
        Self {
            account_id: value.account_id,
            file_kind: value.file_kind.map(Into::into),
            downloaded_only: value.downloaded_only,
            search: value.search,
            limit: value.limit,
            offset: value.offset,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiAttachmentCacheStats {
    pub total_count: u32,
    pub downloaded_count: u32,
    pub downloaded_bytes: u64,
}
impl From<AttachmentCacheStats> for FfiAttachmentCacheStats {
    fn from(value: AttachmentCacheStats) -> Self {
        Self {
            total_count: value.total_count,
            downloaded_count: value.downloaded_count,
            downloaded_bytes: value.downloaded_bytes,
        }
    }
}

ffi_enum!(FfiDeleteMode, DeleteMode, MovedToTrash, DeletedPermanently);

#[derive(uniffi::Record)]
pub struct FfiOutgoingAttachment {
    pub filename: String,
    #[uniffi(default = None)]
    pub mime_type: Option<String>,
    #[uniffi(default = None)]
    pub file_path: Option<String>,
    #[uniffi(default = None)]
    pub content_base64: Option<String>,
}
impl From<FfiOutgoingAttachment> for OutgoingAttachment {
    fn from(value: FfiOutgoingAttachment) -> Self {
        Self {
            filename: value.filename,
            mime_type: value.mime_type,
            file_path: value.file_path,
            content_base64: value.content_base64,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiSendMailInput {
    pub account_id: String,
    pub to: Vec<String>,
    #[uniffi(default = [])]
    pub cc: Vec<String>,
    pub subject: String,
    pub text_body: String,
    #[uniffi(default = None)]
    pub in_reply_to: Option<String>,
    #[uniffi(default = None)]
    pub references: Option<String>,
    #[uniffi(default = [])]
    pub attachments: Vec<FfiOutgoingAttachment>,
}
impl From<FfiSendMailInput> for SendMailInput {
    fn from(value: FfiSendMailInput) -> Self {
        Self {
            account_id: value.account_id,
            to: value.to,
            cc: value.cc,
            subject: value.subject,
            text_body: value.text_body,
            in_reply_to: value.in_reply_to,
            references: value.references,
            attachments: value.attachments.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiSendMailResult {
    pub message_id: String,
    pub sent_at: i64,
}
impl From<SendMailResult> for FfiSendMailResult {
    fn from(value: SendMailResult) -> Self {
        Self {
            message_id: value.message_id,
            sent_at: value.sent_at,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiDeleteMessageResult {
    pub message_id: String,
    pub mode: FfiDeleteMode,
}
impl From<DeleteMessageResult> for FfiDeleteMessageResult {
    fn from(value: DeleteMessageResult) -> Self {
        Self {
            message_id: value.message_id,
            mode: value.mode.into(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiRestoreMessageResult {
    pub message_id: String,
    pub restored_folder: FfiFolderKind,
}
impl From<RestoreMessageResult> for FfiRestoreMessageResult {
    fn from(value: RestoreMessageResult) -> Self {
        Self {
            message_id: value.message_id,
            restored_folder: value.restored_folder.into(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiEmptyTrashResult {
    pub deleted_count: u32,
    pub affected_accounts: u32,
    pub failed_accounts: Vec<String>,
}
impl From<EmptyTrashResult> for FfiEmptyTrashResult {
    fn from(value: EmptyTrashResult) -> Self {
        Self {
            deleted_count: value.deleted_count,
            affected_accounts: value.affected_accounts,
            failed_accounts: value.failed_accounts,
        }
    }
}
