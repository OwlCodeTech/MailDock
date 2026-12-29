use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum FolderKind {
    #[default]
    Inbox,
    Junk,
    Sent,
    Drafts,
}

impl FolderKind {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Inbox => "inbox",
            Self::Junk => "junk",
            Self::Sent => "sent",
            Self::Drafts => "drafts",
        }
    }

    pub fn from_str(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "junk" => Self::Junk,
            "sent" => Self::Sent,
            "drafts" => Self::Drafts,
            _ => Self::Inbox,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum MailCategory {
    Otp,
    Security,
    Billing,
    Order,
    #[default]
    General,
}

impl MailCategory {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Otp => "otp",
            Self::Security => "security",
            Self::Billing => "billing",
            Self::Order => "order",
            Self::General => "general",
        }
    }

    pub fn from_str(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "otp" => Self::Otp,
            "security" => Self::Security,
            "billing" => Self::Billing,
            "order" => Self::Order,
            _ => Self::General,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ActionLink {
    pub label: String,
    pub url: String,
    pub domain: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FolderCounts {
    pub inbox: u32,
    pub inbox_unread: u32,
    pub junk: u32,
    pub junk_unread: u32,
    pub sent: u32,
    pub drafts: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ProviderKind {
    Gmail,
    Qq,
    #[serde(rename = "163")]
    Netease163,
    #[serde(rename = "126")]
    Netease126,
    Outlook,
    Custom,
}

impl ProviderKind {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Gmail => "gmail",
            Self::Qq => "qq",
            Self::Netease163 => "163",
            Self::Netease126 => "126",
            Self::Outlook => "outlook",
            Self::Custom => "custom",
        }
    }

    pub fn from_str(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "gmail" => Self::Gmail,
            "qq" => Self::Qq,
            "163" => Self::Netease163,
            "126" => Self::Netease126,
            "outlook" => Self::Outlook,
            _ => Self::Custom,
        }
    }

    /// 163 / 126 require RFC 2971 IMAP ID after LOGIN to prevent "Unsafe Login".
    pub fn requires_imap_id(&self) -> bool {
        matches!(self, Self::Netease163 | Self::Netease126)
    }

    pub fn default_host(&self) -> &'static str {
        match self {
            Self::Gmail => "imap.gmail.com",
            Self::Qq => "imap.qq.com",
            Self::Netease163 => "imap.163.com",
            Self::Netease126 => "imap.126.com",
            Self::Outlook => "outlook.office365.com",
            Self::Custom => "",
        }
    }

    pub fn default_port(&self) -> u16 {
        993
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum AuthType {
    Password,
    OAuth2,
}

impl AuthType {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Password => "password",
            Self::OAuth2 => "oauth2",
        }
    }

    pub fn from_str(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "oauth2" => Self::OAuth2,
            _ => Self::Password,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ProxyProtocol {
    Http,
    Socks5,
}

impl ProxyProtocol {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Http => "http",
            Self::Socks5 => "socks5",
        }
    }

    pub fn from_str(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "socks5" => Self::Socks5,
            _ => Self::Http,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ThemeMode {
    System,
    Light,
    Dark,
}

impl ThemeMode {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::System => "system",
            Self::Light => "light",
            Self::Dark => "dark",
        }
    }

    pub fn from_str(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "light" => Self::Light,
            "dark" => Self::Dark,
            _ => Self::System,
        }
    }
}

/// Sensitive credentials encrypted via Windows DPAPI before hitting SQLite.
/// NEVER serialize or return this struct over Tauri IPC.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum AccountSecret {
    Password {
        password: String,
    },
    OAuth2 {
        client_id: String,
        tenant: String,
        access_token: String,
        refresh_token: String,
        /// Unix timestamp in seconds when access_token expires
        expires_at: i64,
    },
}

/// Internal account record including DPAPI ciphertext blob.
#[derive(Debug, Clone)]
pub struct AccountRecord {
    pub id: String,
    pub provider: ProviderKind,
    pub label: String,
    pub color: String,
    pub email: String,
    pub imap_host: String,
    pub imap_port: u16,
    pub use_tls: bool,
    pub auth_type: AuthType,
    pub secret_dpapi_b64: String,
    pub oauth_client_id: Option<String>,
    pub use_proxy: bool,
    pub uid_validity: Option<u32>,
    pub last_uid: Option<u32>,
    pub last_sync_at: Option<i64>,
    pub last_error: Option<String>,
    pub enabled: bool,
    pub created_at: i64,
}

/// Frontend-safe account view. Never exposes secrets.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountSummary {
    pub id: String,
    pub provider: ProviderKind,
    pub label: String,
    pub color: String,
    pub email: String,
    pub imap_host: String,
    pub imap_port: u16,
    pub use_tls: bool,
    pub auth_type: AuthType,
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
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateAccountInput {
    pub provider: ProviderKind,
    pub label: String,
    pub color: String,
    pub email: String,
    pub imap_host: Option<String>,
    pub imap_port: Option<u16>,
    pub use_tls: Option<bool>,
    pub auth_type: AuthType,
    pub password: Option<String>,
    /// References a sealed in-memory OAuth token bundle obtained from `start_outlook_oauth`
    pub oauth_session_id: Option<String>,
    pub oauth_client_id: Option<String>,
    pub use_proxy: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateAccountInput {
    pub id: String,
    pub label: Option<String>,
    pub color: Option<String>,
    pub imap_host: Option<String>,
    pub imap_port: Option<u16>,
    pub use_tls: Option<bool>,
    pub password: Option<String>,
    pub oauth_session_id: Option<String>,
    pub oauth_client_id: Option<String>,
    pub use_proxy: Option<bool>,
    pub enabled: Option<bool>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TestConnectionInput {
    pub provider: ProviderKind,
    pub email: String,
    pub imap_host: Option<String>,
    pub imap_port: Option<u16>,
    pub use_tls: Option<bool>,
    pub auth_type: AuthType,
    pub password: Option<String>,
    pub oauth_session_id: Option<String>,
    /// Optionally test an already saved account using its stored DPAPI secret
    pub existing_account_id: Option<String>,
    pub use_proxy: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TestConnectionResult {
    pub ok: bool,
    pub message: String,
    pub inbox_total: Option<u32>,
    pub latency_ms: u64,
}

/// Decrypted runtime proxy configuration (internal only).
#[derive(Debug, Clone)]
pub struct ProxyConfig {
    pub enabled: bool,
    pub protocol: ProxyProtocol,
    pub host: String,
    pub port: u16,
    pub username: Option<String>,
    pub password: Option<String>,
}

/// Frontend-safe application settings.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppSettingsView {
    pub proxy_enabled: bool,
    pub proxy_protocol: ProxyProtocol,
    pub proxy_host: String,
    pub proxy_port: u16,
    pub proxy_username: Option<String>,
    pub proxy_has_password: bool,
    pub poll_interval_sec: u64,
    pub max_messages_per_account: u32,
    pub theme: ThemeMode,
    pub notify_on_otp: bool,
    #[serde(default)]
    pub auto_copy_otp: bool,
    #[serde(default)]
    pub launch_on_startup: bool,
    #[serde(default = "default_true")]
    pub start_minimized: bool,
    pub close_to_tray: bool,
    pub outlook_default_client_id: Option<String>,
}

fn default_true() -> bool {
    true
}

impl Default for AppSettingsView {
    fn default() -> Self {
        Self {
            proxy_enabled: false,
            proxy_protocol: ProxyProtocol::Http,
            proxy_host: "127.0.0.1".to_string(),
            proxy_port: 7890,
            proxy_username: None,
            proxy_has_password: false,
            poll_interval_sec: 60,
            max_messages_per_account: 30,
            theme: ThemeMode::System,
            notify_on_otp: true,
            auto_copy_otp: false,
            launch_on_startup: false,
            start_minimized: true,
            close_to_tray: true,
            outlook_default_client_id: None,
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateSettingsInput {
    pub proxy_enabled: Option<bool>,
    pub proxy_protocol: Option<ProxyProtocol>,
    pub proxy_host: Option<String>,
    pub proxy_port: Option<u16>,
    pub proxy_username: Option<String>,
    /// Set to Some("") to clear password, Some("secret") to update, None to keep existing
    pub proxy_password: Option<String>,
    pub poll_interval_sec: Option<u64>,
    pub max_messages_per_account: Option<u32>,
    pub theme: Option<ThemeMode>,
    pub notify_on_otp: Option<bool>,
    pub auto_copy_otp: Option<bool>,
    pub launch_on_startup: Option<bool>,
    pub start_minimized: Option<bool>,
    pub close_to_tray: Option<bool>,
    pub outlook_default_client_id: Option<String>,
}

#[derive(Debug, Clone)]
pub struct NewMessageRecord {
    pub folder: FolderKind,
    pub category: MailCategory,
    pub has_action_link: bool,
    pub id: String,
    pub account_id: String,
    pub uid: u32,
    pub uid_validity: u32,
    pub message_id: Option<String>,
    pub subject: String,
    pub from_name: String,
    pub from_email: String,
    pub to_raw: String,
    pub date_ts: i64,
    pub snippet: String,
    pub text_body: Option<String>,
    pub html_body: Option<String>,
    pub otp_code: Option<String>,
    pub otp_confidence: u8,
    pub fetched_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MessageSummary {
    pub folder: FolderKind,
    pub category: MailCategory,
    pub has_action_link: bool,
    pub id: String,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub account_email: String,
    pub provider: ProviderKind,
    pub uid: u32,
    pub subject: String,
    pub from_name: String,
    pub from_email: String,
    pub date_ts: i64,
    pub snippet: String,
    pub otp_code: Option<String>,
    pub otp_confidence: u8,
    pub is_read_local: bool,
    pub has_html: bool,
    pub fetched_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MessageDetail {
    pub action_links: Vec<ActionLink>,
    pub dark_reader_applied: bool,
    pub summary: MessageSummary,
    pub to_raw: String,
    pub message_id: Option<String>,
    pub text_body: Option<String>,
    pub sanitized_html: Option<String>,
    pub has_remote_images: bool,
    pub remote_images_loaded: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MessageFilter {
    pub account_id: Option<String>,
    pub providers: Option<Vec<ProviderKind>>,
    pub folder: Option<FolderKind>,
    pub category: Option<MailCategory>,
    pub search: Option<String>,
    pub otp_only: Option<bool>,
    pub limit: Option<u32>,
    pub offset: Option<u32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OAuthStartResult {
    pub session_id: String,
    pub email_hint: Option<String>,
    pub expires_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncStatusEvent {
    pub account_id: String,
    pub state: String,
    pub error: Option<String>,
    pub synced_at: Option<i64>,
    pub new_count: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NewOtpEvent {
    pub auto_copied: bool,
    pub message_id: String,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub from_name: String,
    pub subject: String,
    pub otp_code: String,
    pub date_ts: i64,
}
