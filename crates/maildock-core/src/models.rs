pub use crate::push::PushRelayMode;
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum FolderKind {
    #[default]
    Inbox,
    Junk,
    Sent,
    Drafts,
    Trash,
}

impl FolderKind {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Inbox => "inbox",
            Self::Junk => "junk",
            Self::Sent => "sent",
            Self::Drafts => "drafts",
            Self::Trash => "trash",
        }
    }

    pub fn from_db(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "junk" => Self::Junk,
            "sent" => Self::Sent,
            "drafts" => Self::Drafts,
            "trash" => Self::Trash,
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
    Promotion,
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
            Self::Promotion => "promotion",
            Self::General => "general",
        }
    }

    pub fn from_db(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "otp" => Self::Otp,
            "security" => Self::Security,
            "billing" => Self::Billing,
            "order" => Self::Order,
            "promotion" => Self::Promotion,
            _ => Self::General,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum NotificationMode {
    OtpOnly,
    #[default]
    SmartImportant,
    All,
}

impl NotificationMode {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::OtpOnly => "otpOnly",
            Self::SmartImportant => "smartImportant",
            Self::All => "all",
        }
    }

    pub fn from_db(s: &str) -> Self {
        match s.trim().to_ascii_lowercase().as_str() {
            "otponly" | "otp_only" => Self::OtpOnly,
            "all" => Self::All,
            _ => Self::SmartImportant,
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
    pub trash: u32,
    pub trash_unread: u32,
    pub all_unread: u32,
    pub starred: u32,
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

    pub fn from_db(s: &str) -> Self {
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

/// Resolve the SMTP server `(host, port, implicit_tls)` for an account.
///
/// Explicit `smtp_host` takes precedence (defaulting to port 465 / implicit TLS, or
/// STARTTLS when a non-465 port such as 587 is specified). Otherwise provider-specific
/// defaults are used, and `Custom` derives `smtp.<rest>` from `imap.<rest>` if present.
pub fn resolve_smtp_endpoint(
    provider: ProviderKind,
    imap_host: &str,
    smtp_host: Option<&str>,
    smtp_port: Option<u16>,
) -> (String, u16, bool) {
    if let Some(host) = smtp_host.map(str::trim).filter(|h| !h.is_empty()) {
        let port = smtp_port.unwrap_or(465);
        return (host.to_owned(), port, port == 465);
    }
    match provider {
        ProviderKind::Gmail => {
            let port = smtp_port.unwrap_or(465);
            ("smtp.gmail.com".to_owned(), port, port == 465)
        }
        ProviderKind::Qq => {
            let port = smtp_port.unwrap_or(465);
            ("smtp.qq.com".to_owned(), port, port == 465)
        }
        ProviderKind::Netease163 => {
            let port = smtp_port.unwrap_or(465);
            ("smtp.163.com".to_owned(), port, port == 465)
        }
        ProviderKind::Netease126 => {
            let port = smtp_port.unwrap_or(465);
            ("smtp.126.com".to_owned(), port, port == 465)
        }
        ProviderKind::Outlook => {
            let port = smtp_port.unwrap_or(587);
            ("smtp.office365.com".to_owned(), port, port == 465)
        }
        ProviderKind::Custom => {
            let trimmed = imap_host.trim();
            let host = if trimmed.len() > 5 && trimmed[..5].eq_ignore_ascii_case("imap.") {
                format!("smtp.{}", &trimmed[5..])
            } else {
                trimmed.to_owned()
            };
            let port = smtp_port.unwrap_or(465);
            (host, port, port == 465)
        }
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

    pub fn from_db(s: &str) -> Self {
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

    pub fn from_db(s: &str) -> Self {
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

    pub fn from_db(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "light" => Self::Light,
            "dark" => Self::Dark,
            _ => Self::System,
        }
    }
}

pub const DEFAULT_ACCENT_COLOR: &str = "graphite";
pub const MAX_ALIAS_DOMAINS: usize = 20;
pub const MAX_NOTIFICATION_SENDER_RULES: usize = 200;

pub const ACCENT_COLOR_PRESETS: &[&str] = &[
    "graphite",
    "ocean",
    "sage",
    "amber",
    "terracotta",
    "indigo",
    "plum",
    "slate",
];

pub fn normalize_accent_color(raw: &str) -> crate::error::AppResult<String> {
    let normalized = raw.trim().to_ascii_lowercase();
    if normalized.is_empty() {
        return Ok(DEFAULT_ACCENT_COLOR.to_owned());
    }
    if ACCENT_COLOR_PRESETS.contains(&normalized.as_str()) {
        return Ok(normalized);
    }
    let bytes = normalized.as_bytes();
    if bytes.len() == 7 && bytes[0] == b'#' && bytes[1..].iter().all(u8::is_ascii_hexdigit) {
        return Ok(normalized);
    }
    Err(crate::error::AppError::Validation("无效的主题色配置".into()))
}

fn is_valid_dns_domain(domain: &str) -> bool {
    if !(3..=253).contains(&domain.len()) || !domain.contains('.') {
        return false;
    }
    let labels: Vec<&str> = domain.split('.').collect();
    if labels.len() < 2 {
        return false;
    }
    for label in &labels {
        if !(1..=63).contains(&label.len())
            || label.starts_with('-')
            || label.ends_with('-')
            || !label
                .bytes()
                .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
        {
            return false;
        }
    }
    let tld = labels[labels.len() - 1];
    let is_alpha_tld = tld.len() >= 2 && tld.bytes().all(|b| b.is_ascii_lowercase());
    let is_punycode_tld = tld.starts_with("xn--") && tld.len() > 4;
    is_alpha_tld || is_punycode_tld
}

pub fn normalize_alias_domains(raw: &[String]) -> crate::error::AppResult<Vec<String>> {
    let mut result = Vec::new();
    for entry in raw {
        let trimmed = entry.trim();
        if trimmed.is_empty() {
            continue;
        }
        let candidate = trimmed
            .strip_prefix('@')
            .unwrap_or(trimmed)
            .to_ascii_lowercase();
        if !is_valid_dns_domain(&candidate) {
            return Err(crate::error::AppError::Validation(format!(
                "无效的自定义域名：{trimmed}"
            )));
        }
        if !result.contains(&candidate) {
            result.push(candidate);
        }
    }
    if result.len() > MAX_ALIAS_DOMAINS {
        return Err(crate::error::AppError::Validation(format!(
            "最多支持配置 {MAX_ALIAS_DOMAINS} 个自定义域名"
        )));
    }
    Ok(result)
}

fn is_valid_rule_email(email: &str) -> bool {
    let Some((local, host)) = email.split_once('@') else {
        return false;
    };
    if local.is_empty()
        || local.len() > 64
        || email.len() > 254
        || host.contains('@')
        || !is_valid_dns_domain(host)
    {
        return false;
    }
    if local.starts_with('.') || local.ends_with('.') || local.contains("..") {
        return false;
    }
    local.bytes().all(|b| {
        b.is_ascii_lowercase()
            || b.is_ascii_digit()
            || b"!#$%&'*+-/=?^_`{|}~.".contains(&b)
    })
}

fn normalize_sender_email(from_email: &str) -> Option<String> {
    let trimmed = from_email.trim();
    if trimmed.is_empty() {
        return None;
    }
    let candidate = match (trimmed.rfind('<'), trimmed.rfind('>')) {
        (Some(lt), Some(gt)) if lt < gt => trimmed[lt + 1..gt].trim(),
        _ => trimmed
            .trim_matches(|c| c == '"' || c == '\'' || c == '<' || c == '>')
            .trim(),
    };
    let (local, host) = candidate.split_once('@')?;
    if local.is_empty()
        || host.is_empty()
        || host.contains('@')
        || candidate.chars().any(char::is_whitespace)
    {
        return None;
    }
    Some(candidate.to_ascii_lowercase())
}

pub fn normalize_sender_rules(raw: &[String]) -> crate::error::AppResult<Vec<String>> {
    let mut result = Vec::new();
    for entry in raw {
        let trimmed = entry.trim();
        if trimmed.is_empty() {
            continue;
        }
        let lower = trimmed.to_ascii_lowercase();
        let normalized = if let Some(domain) = lower.strip_prefix('@') {
            if !is_valid_dns_domain(domain) {
                return Err(crate::error::AppError::Validation(format!(
                    "无效的发件人规则：{trimmed}"
                )));
            }
            format!("@{domain}")
        } else if lower.contains('@') {
            if !is_valid_rule_email(&lower) {
                return Err(crate::error::AppError::Validation(format!(
                    "无效的发件人规则：{trimmed}"
                )));
            }
            lower
        } else if is_valid_dns_domain(&lower) {
            format!("@{lower}")
        } else {
            return Err(crate::error::AppError::Validation(format!(
                "无效的发件人规则：{trimmed}"
            )));
        };
        if !result.contains(&normalized) {
            result.push(normalized);
        }
    }
    if result.len() > MAX_NOTIFICATION_SENDER_RULES {
        return Err(crate::error::AppError::Validation(format!(
            "最多支持配置 {MAX_NOTIFICATION_SENDER_RULES} 条发件人规则"
        )));
    }
    Ok(result)
}

pub fn sender_matches_exact(from_email: &str, rules: &[String]) -> bool {
    let Some(sender) = normalize_sender_email(from_email) else {
        return false;
    };
    rules.iter().any(|rule| {
        let rule = rule.trim();
        !rule.starts_with('@') && rule.contains('@') && rule.eq_ignore_ascii_case(&sender)
    })
}

pub fn sender_matches_domain(from_email: &str, rules: &[String]) -> bool {
    let Some(sender) = normalize_sender_email(from_email) else {
        return false;
    };
    let Some((_, host)) = sender.split_once('@') else {
        return false;
    };
    rules.iter().any(|rule| {
        let rule = rule.trim();
        let domain = if let Some(d) = rule.strip_prefix('@') {
            d.trim()
        } else if !rule.contains('@') {
            rule
        } else {
            return false;
        };
        if domain.is_empty() {
            return false;
        }
        let domain_lower = domain.to_ascii_lowercase();
        host == domain_lower
            || (host.len() > domain_lower.len()
                && host.ends_with(&domain_lower)
                && host.as_bytes()[host.len() - domain_lower.len() - 1] == b'.')
    })
}

/// Evaluate personal VIP / Mute overrides for non-OTP Inbox mail.
/// Exact email rules take precedence over domain rules; within the same specificity, mute beats VIP.
/// Returns `Some(true)` for VIP notify, `Some(false)` for muted silence, `None` for no rule match.
pub fn evaluate_sender_override(
    from_email: &str,
    vip_senders: &[String],
    muted_senders: &[String],
) -> Option<bool> {
    if sender_matches_exact(from_email, muted_senders) {
        return Some(false);
    }
    if sender_matches_exact(from_email, vip_senders) {
        return Some(true);
    }
    if sender_matches_domain(from_email, muted_senders) {
        return Some(false);
    }
    if sender_matches_domain(from_email, vip_senders) {
        return Some(true);
    }
    None
}

fn parse_recipient_addresses(raw: &str) -> Vec<String> {
    let mut out = Vec::new();
    for part in raw.split([',', ';']) {
        let trimmed = part.trim();
        if trimmed.is_empty() {
            continue;
        }
        let candidate = match (trimmed.rfind('<'), trimmed.rfind('>')) {
            (Some(lt), Some(gt)) if lt < gt => trimmed[lt + 1..gt].trim(),
            _ => trimmed
                .trim_matches(|c| c == '"' || c == '\'' || c == '<' || c == '>')
                .trim(),
        };
        let Some((local, host)) = candidate.split_once('@') else {
            continue;
        };
        if local.is_empty()
            || host.is_empty()
            || host.contains('@')
            || candidate.chars().any(char::is_whitespace)
        {
            continue;
        }
        let normalized = candidate.to_ascii_lowercase();
        if !out.contains(&normalized) {
            out.push(normalized);
        }
    }
    out
}

pub fn extract_recipient_alias(
    to_raw: &str,
    account_email: &str,
    alias_domains: &[String],
) -> Option<String> {
    let recipients = parse_recipient_addresses(to_raw);
    if recipients.is_empty() {
        return None;
    }
    let account_lower = account_email.trim().to_ascii_lowercase();

    // Priority 1: configured custom alias domain match (differing from account_email).
    for addr in &recipients {
        if addr == &account_lower {
            continue;
        }
        if let Some((_, host)) = addr.split_once('@') {
            if alias_domains.iter().any(|domain| {
                let d = domain.trim();
                let d = d.strip_prefix('@').unwrap_or(d).trim();
                !d.is_empty() && host.eq_ignore_ascii_case(d)
            }) {
                return Some(addr.clone());
            }
        }
    }

    // Priority 2: same-host +tag subaddress (e.g., Gmail/Outlook alice+github@gmail.com).
    if let Some((acct_local, acct_host)) = account_lower.split_once('@') {
        if !acct_local.is_empty() && !acct_host.is_empty() {
            let prefix = format!("{acct_local}+");
            for addr in &recipients {
                if let Some((local, host)) = addr.split_once('@') {
                    if host == acct_host && local.starts_with(&prefix) && local.len() > prefix.len()
                    {
                        return Some(addr.clone());
                    }
                }
            }
        }
    }

    // Priority 3: single-recipient catch-all fallback when recipient != account_email.
    if recipients.len() == 1 && recipients[0] != account_lower {
        return Some(recipients[0].clone());
    }

    None
}

/// Sensitive credentials encrypted via the platform vault before hitting SQLite.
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

/// Internal account record including vault ciphertext blob.
#[derive(Debug, Clone)]
pub struct AccountRecord {
    pub id: String,
    pub provider: ProviderKind,
    pub label: String,
    pub color: String,
    pub email: String,
    pub imap_host: String,
    pub imap_port: u16,
    pub smtp_host: Option<String>,
    pub smtp_port: Option<u16>,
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
    pub notify_enabled: bool,
}

/// Frontend-safe account view. Never exposes secrets.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountSummary {
    #[serde(default)]
    pub vault_entry_count: u32,
    pub id: String,
    pub provider: ProviderKind,
    pub label: String,
    pub color: String,
    pub email: String,
    pub imap_host: String,
    pub imap_port: u16,
    #[serde(default)]
    pub smtp_host: Option<String>,
    #[serde(default)]
    pub smtp_port: Option<u16>,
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
    #[serde(default = "default_true")]
    pub notify_enabled: bool,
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
    #[serde(default)]
    pub smtp_host: Option<String>,
    #[serde(default)]
    pub smtp_port: Option<u16>,
    pub use_tls: Option<bool>,
    pub auth_type: AuthType,
    pub password: Option<String>,
    /// References a sealed in-memory OAuth token bundle obtained from `start_outlook_oauth`
    pub oauth_session_id: Option<String>,
    pub oauth_client_id: Option<String>,
    pub use_proxy: bool,
    #[serde(default = "default_true")]
    pub notify_enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateAccountInput {
    pub id: String,
    pub label: Option<String>,
    pub color: Option<String>,
    pub imap_host: Option<String>,
    pub imap_port: Option<u16>,
    #[serde(default)]
    pub smtp_host: Option<String>,
    #[serde(default)]
    pub smtp_port: Option<u16>,
    pub use_tls: Option<bool>,
    pub password: Option<String>,
    pub oauth_session_id: Option<String>,
    pub oauth_client_id: Option<String>,
    pub use_proxy: Option<bool>,
    pub enabled: Option<bool>,
    pub notify_enabled: Option<bool>,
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
    /// Optionally test an already saved account using its stored secret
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

/// Decrypted proxy. Only serialize inside encrypted transfers.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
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
    #[serde(default = "default_accent_color")]
    pub accent_color: String,
    pub notify_on_otp: bool,
    #[serde(default = "default_true")]
    pub notify_on_new_mail: bool,
    #[serde(default)]
    pub notification_mode: NotificationMode,
    #[serde(default)]
    pub vip_senders: Vec<String>,
    #[serde(default)]
    pub muted_senders: Vec<String>,
    #[serde(default)]
    pub auto_copy_otp: bool,
    #[serde(default = "default_true")]
    pub auto_load_remote_images: bool,
    #[serde(default)]
    pub launch_on_startup: bool,
    #[serde(default = "default_true")]
    pub start_minimized: bool,
    pub close_to_tray: bool,
    pub outlook_default_client_id: Option<String>,
    #[serde(default)]
    pub push_relay_enabled: bool,
    #[serde(default)]
    pub push_relay_mode: PushRelayMode,
    #[serde(default)]
    pub push_relay_url: Option<String>,
    #[serde(default)]
    pub push_relay_has_token: bool,
    #[serde(default)]
    pub push_device_token: Option<String>,
    #[serde(default = "default_true")]
    pub push_e2ee_enabled: bool,
    #[serde(default)]
    pub push_e2ee_has_key: bool,
    #[serde(default)]
    pub alias_domains: Vec<String>,
}

fn default_true() -> bool {
    true
}

fn default_accent_color() -> String {
    DEFAULT_ACCENT_COLOR.to_string()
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
            poll_interval_sec: 30,
            max_messages_per_account: 30,
            theme: ThemeMode::System,
            accent_color: DEFAULT_ACCENT_COLOR.to_string(),
            notify_on_otp: true,
            notify_on_new_mail: true,
            notification_mode: NotificationMode::SmartImportant,
            vip_senders: Vec::new(),
            muted_senders: Vec::new(),
            auto_copy_otp: false,
            auto_load_remote_images: true,
            launch_on_startup: false,
            start_minimized: true,
            close_to_tray: true,
            outlook_default_client_id: None,
            push_relay_enabled: false,
            push_relay_mode: PushRelayMode::Disabled,
            push_relay_url: None,
            push_relay_has_token: false,
            push_device_token: None,
            push_e2ee_enabled: true,
            push_e2ee_has_key: false,
            alias_domains: Vec::new(),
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
    #[serde(default)]
    pub accent_color: Option<String>,
    pub notify_on_otp: Option<bool>,
    #[serde(default)]
    pub notify_on_new_mail: Option<bool>,
    #[serde(default)]
    pub notification_mode: Option<NotificationMode>,
    #[serde(default)]
    pub vip_senders: Option<Vec<String>>,
    #[serde(default)]
    pub muted_senders: Option<Vec<String>>,
    pub auto_copy_otp: Option<bool>,
    #[serde(default)]
    pub auto_load_remote_images: Option<bool>,
    pub launch_on_startup: Option<bool>,
    pub start_minimized: Option<bool>,
    pub close_to_tray: Option<bool>,
    pub outlook_default_client_id: Option<String>,
    #[serde(default)]
    pub push_relay_enabled: Option<bool>,
    #[serde(default)]
    pub push_relay_mode: Option<PushRelayMode>,
    #[serde(default)]
    pub push_relay_url: Option<String>,
    #[serde(default)]
    pub push_relay_token: Option<String>,
    #[serde(default)]
    pub push_device_token: Option<String>,
    #[serde(default)]
    pub push_e2ee_enabled: Option<bool>,
    #[serde(default)]
    pub push_e2ee_key_b64: Option<String>,
    #[serde(default)]
    pub alias_domains: Option<Vec<String>>,
}

#[derive(Debug, Clone)]
pub struct NewMessageRecord {
    pub attachments: Vec<crate::mail::parser::ParsedAttachment>,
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
    #[serde(default)]
    pub to_raw: String,
    pub date_ts: i64,
    pub snippet: String,
    pub otp_code: Option<String>,
    pub otp_confidence: u8,
    pub is_read_local: bool,
    #[serde(default)]
    pub is_starred: bool,
    pub has_html: bool,
    pub fetched_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MessageDetail {
    #[serde(default)]
    pub attachments: Vec<AttachmentSummary>,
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
    #[serde(default)]
    pub unread_only: Option<bool>,
    #[serde(default)]
    pub starred_only: Option<bool>,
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

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NewMailEvent {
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
    #[serde(default)]
    pub category: MailCategory,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum VaultEntryKind {
    #[default]
    Credential,
    Note,
}

impl VaultEntryKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Credential => "credential",
            Self::Note => "note",
        }
    }
    #[allow(clippy::should_implement_trait)]
    pub fn from_str(value: &str) -> Self {
        match value {
            "note" => Self::Note,
            _ => Self::Credential,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum AttachmentFileKind {
    Image,
    Video,
    Document,
    Audio,
    Archive,
    #[default]
    Other,
}

impl AttachmentFileKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Image => "image",
            Self::Video => "video",
            Self::Document => "document",
            Self::Audio => "audio",
            Self::Archive => "archive",
            Self::Other => "other",
        }
    }
    #[allow(clippy::should_implement_trait)]
    pub fn from_str(value: &str) -> Self {
        match value {
            "image" => Self::Image,
            "video" => Self::Video,
            "document" => Self::Document,
            "audio" => Self::Audio,
            "archive" => Self::Archive,
            _ => Self::Other,
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VaultEntrySecret {
    pub username: Option<String>,
    pub password: Option<String>,
    pub url: Option<String>,
    pub note: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountVaultEntry {
    pub id: String,
    pub account_id: String,
    pub account_label: String,
    pub account_color: String,
    pub account_email: String,
    pub entry_kind: VaultEntryKind,
    pub title: String,
    pub username: Option<String>,
    pub password: Option<String>,
    pub url: Option<String>,
    pub note: String,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateVaultEntryInput {
    pub account_id: String,
    #[serde(default)]
    pub entry_kind: VaultEntryKind,
    pub title: String,
    pub username: Option<String>,
    pub password: Option<String>,
    pub url: Option<String>,
    #[serde(default)]
    pub note: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateVaultEntryInput {
    pub id: String,
    pub entry_kind: Option<VaultEntryKind>,
    pub title: Option<String>,
    pub username: Option<String>,
    pub password: Option<String>,
    pub url: Option<String>,
    pub note: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NewAttachmentRecord {
    pub id: String,
    pub message_id: String,
    pub account_id: String,
    pub part_index: u32,
    pub filename: String,
    pub mime_type: String,
    pub file_kind: AttachmentFileKind,
    pub size_bytes: u64,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AttachmentSummary {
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
    pub file_kind: AttachmentFileKind,
    pub size_bytes: u64,
    pub local_path: Option<String>,
    pub downloaded_at: Option<i64>,
    pub created_at: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AttachmentFilter {
    pub account_id: Option<String>,
    pub file_kind: Option<AttachmentFileKind>,
    pub downloaded_only: Option<bool>,
    pub search: Option<String>,
    pub limit: Option<u32>,
    pub offset: Option<u32>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AttachmentCacheStats {
    pub total_count: u32,
    pub downloaded_count: u32,
    pub downloaded_bytes: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OutgoingAttachment {
    pub filename: String,
    #[serde(default)]
    pub mime_type: Option<String>,
    /// Raw file path on local filesystem (preferred for Desktop & Android to avoid huge JSON/IPC base64)
    /// OR inline bytes via base64 (`content_base64`) when convenient.
    #[serde(default)]
    pub file_path: Option<String>,
    #[serde(default)]
    pub content_base64: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SendMailInput {
    pub account_id: String,
    pub to: Vec<String>,
    #[serde(default)]
    pub cc: Vec<String>,
    pub subject: String,
    pub text_body: String,
    #[serde(default)]
    pub in_reply_to: Option<String>,
    #[serde(default)]
    pub references: Option<String>,
    #[serde(default)]
    pub attachments: Vec<OutgoingAttachment>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SendMailResult {
    pub message_id: String,
    pub sent_at: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum DeleteMode {
    MovedToTrash,
    DeletedPermanently,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeleteMessageResult {
    pub message_id: String,
    pub mode: DeleteMode,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RestoreMessageResult {
    pub message_id: String,
    pub restored_folder: FolderKind,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EmptyTrashResult {
    pub deleted_count: u32,
    pub affected_accounts: u32,
    pub failed_accounts: Vec<String>,
}

pub fn classify_attachment_kind(mime_type: &str, filename: &str) -> AttachmentFileKind {
    use AttachmentFileKind::*;
    let mime = mime_type
        .split(';')
        .next()
        .unwrap_or_default()
        .trim()
        .to_ascii_lowercase();
    let ext = filename
        .rsplit_once('.')
        .map(|(_, ext)| ext.to_ascii_lowercase())
        .unwrap_or_default();
    let ext = ext.as_str();
    if mime.starts_with("image/")
        || matches!(
            ext,
            "png" | "jpg" | "jpeg" | "gif" | "webp" | "bmp" | "heic" | "heif" | "svg" | "ico"
        )
    {
        Image
    } else if mime.starts_with("video/")
        || matches!(
            ext,
            "mp4" | "mov" | "mkv" | "webm" | "avi" | "m4v" | "3gp" | "flv"
        )
    {
        Video
    } else if mime.starts_with("audio/")
        || matches!(ext, "mp3" | "wav" | "m4a" | "aac" | "flac" | "ogg" | "opus")
    {
        Audio
    } else if mime.starts_with("text/")
        || mime.starts_with("application/vnd.openxmlformats-officedocument.")
        || mime.starts_with("application/vnd.ms-")
            && ["word", "excel", "powerpoint"]
                .iter()
                .any(|s| mime.contains(s))
        || matches!(
            mime.as_str(),
            "application/pdf"
                | "application/msword"
                | "application/msexcel"
                | "application/mspowerpoint"
        )
        || matches!(
            ext,
            "pdf"
                | "doc"
                | "docx"
                | "xls"
                | "xlsx"
                | "ppt"
                | "pptx"
                | "txt"
                | "md"
                | "csv"
                | "rtf"
                | "odt"
                | "ods"
                | "odp"
                | "json"
                | "xml"
                | "html"
                | "log"
                | "epub"
        )
    {
        Document
    } else if matches!(
        mime.as_str(),
        "application/zip"
            | "application/x-zip-compressed"
            | "application/vnd.rar"
            | "application/x-rar-compressed"
            | "application/x-rar"
            | "application/x-7z-compressed"
            | "application/x-tar"
            | "application/gzip"
            | "application/x-gzip"
    ) || matches!(
        ext,
        "zip" | "rar" | "7z" | "tar" | "gz" | "tgz" | "bz2" | "xz" | "apk"
    ) {
        Archive
    } else {
        Other
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::error::AppError;

    #[test]
    fn normalize_accent_color_accepts_empty_presets_and_hex() {
        assert_eq!(normalize_accent_color("").unwrap(), DEFAULT_ACCENT_COLOR);
        assert_eq!(normalize_accent_color("   ").unwrap(), DEFAULT_ACCENT_COLOR);

        assert_eq!(ACCENT_COLOR_PRESETS.len(), 8);
        for preset in ACCENT_COLOR_PRESETS {
            assert_eq!(normalize_accent_color(preset).unwrap(), *preset);
            assert_eq!(
                normalize_accent_color(&format!("  {}  ", preset.to_ascii_uppercase())).unwrap(),
                *preset
            );
        }

        assert_eq!(normalize_accent_color("#2563EB").unwrap(), "#2563eb");
        assert_eq!(normalize_accent_color("  #3A7D5C ").unwrap(), "#3a7d5c");
    }

    #[test]
    fn normalize_accent_color_rejects_invalid_values() {
        for invalid in [
            "#fff",
            "red",
            "#gggggg",
            "javascript:x",
            "#12345",
            "#1234567",
            "2563eb",
        ] {
            let err = normalize_accent_color(invalid).unwrap_err();
            assert!(
                matches!(err, AppError::Validation(_)),
                "expected Validation error for {invalid:?}, got {err:?}"
            );
        }
    }

    #[test]
    fn normalize_alias_domains_validates_normalizes_dedups_and_caps() {
        let normalized = normalize_alias_domains(&[
            "  ".into(),
            "@Example.COM".into(),
            "sub.my-domain.io".into(),
            "example.com".into(),
            "xn--bcher-kva.xn--p1ai".into(),
            "".into(),
        ])
        .unwrap();
        assert_eq!(
            normalized,
            vec!["example.com", "sub.my-domain.io", "xn--bcher-kva.xn--p1ai"]
        );

        for invalid in [
            "@",
            "localhost",
            "a.b",
            "bad domain.com",
            "https://example.com",
            "user@example.com",
            "example.com:80",
            "-leading.com",
            "trailing-.com",
            "double..dot.com",
            "numtld.123",
            "bad_underscore.com",
            "a.xn--",
        ] {
            let err = normalize_alias_domains(&[invalid.into()]).unwrap_err();
            assert!(
                matches!(err, AppError::Validation(_)),
                "expected Validation error for {invalid:?}, got {err:?}"
            );
        }

        let max_exact: Vec<String> = (0..MAX_ALIAS_DOMAINS)
            .map(|i| format!("d{i}.example.com"))
            .collect();
        assert_eq!(
            normalize_alias_domains(&max_exact).unwrap().len(),
            MAX_ALIAS_DOMAINS
        );

        let mut too_many = max_exact;
        too_many.push("overflow.example.com".into());
        assert!(matches!(
            normalize_alias_domains(&too_many),
            Err(AppError::Validation(_))
        ));
    }

    #[test]
    fn extract_recipient_alias_priorities_and_suppression() {
        let domains = vec!["mydomain.com".into(), "alt.dev".into()];

        // Priority 1: configured custom domain match (even in multi-recipient mail).
        assert_eq!(
            extract_recipient_alias(
                "Main <me@gmail.com>, GitHub <GitHub@MyDomain.com>",
                "me@gmail.com",
                &domains
            )
            .as_deref(),
            Some("github@mydomain.com")
        );

        // Priority 2: same-host +tag subaddress.
        assert_eq!(
            extract_recipient_alias(
                "Alice <alice+openai@gmail.com>; bob@other.com",
                "Alice@Gmail.com",
                &[]
            )
            .as_deref(),
            Some("alice+openai@gmail.com")
        );

        // Priority 3: single-recipient catch-all fallback before alias_domains configured.
        assert_eq!(
            extract_recipient_alias("Service <billing@unlisted.dev>", "me@gmail.com", &[])
                .as_deref(),
            Some("billing@unlisted.dev")
        );

        // Multi-recipient group email without alias domain or +tag -> None.
        assert_eq!(
            extract_recipient_alias("a@other.com, b@other.com", "me@gmail.com", &[]),
            None
        );
        assert_eq!(
            extract_recipient_alias("me@gmail.com, bob@other.com", "me@gmail.com", &domains),
            None
        );

        // Exact match with account email -> None (even when account uses an alias domain).
        assert_eq!(
            extract_recipient_alias("ME@MYDOMAIN.COM", "me@mydomain.com", &domains),
            None
        );
        assert_eq!(extract_recipient_alias("", "me@gmail.com", &domains), None);
    }

    #[test]
    fn resolve_smtp_endpoint_defaults_and_overrides() {
        assert_eq!(
            resolve_smtp_endpoint(ProviderKind::Gmail, "imap.gmail.com", None, None),
            ("smtp.gmail.com".into(), 465, true)
        );
        assert_eq!(
            resolve_smtp_endpoint(ProviderKind::Qq, "imap.qq.com", None, None),
            ("smtp.qq.com".into(), 465, true)
        );
        assert_eq!(
            resolve_smtp_endpoint(ProviderKind::Netease163, "imap.163.com", None, None),
            ("smtp.163.com".into(), 465, true)
        );
        assert_eq!(
            resolve_smtp_endpoint(ProviderKind::Netease126, "imap.126.com", None, None),
            ("smtp.126.com".into(), 465, true)
        );
        assert_eq!(
            resolve_smtp_endpoint(ProviderKind::Outlook, "outlook.office365.com", None, None),
            ("smtp.office365.com".into(), 587, false)
        );
        assert_eq!(
            resolve_smtp_endpoint(ProviderKind::Custom, "imap.example.org", None, None),
            ("smtp.example.org".into(), 465, true)
        );
        assert_eq!(
            resolve_smtp_endpoint(ProviderKind::Custom, "IMAP.Example.Org", None, Some(587)),
            ("smtp.Example.Org".into(), 587, false)
        );
        assert_eq!(
            resolve_smtp_endpoint(ProviderKind::Custom, "mail.example.org", None, None),
            ("mail.example.org".into(), 465, true)
        );
        assert_eq!(
            resolve_smtp_endpoint(
                ProviderKind::Gmail,
                "imap.gmail.com",
                Some("  smtp.relay.local  "),
                None
            ),
            ("smtp.relay.local".into(), 465, true)
        );
        assert_eq!(
            resolve_smtp_endpoint(
                ProviderKind::Custom,
                "imap.example.org",
                Some("mailout.example.org"),
                Some(587)
            ),
            ("mailout.example.org".into(), 587, false)
        );
        // Blank explicit smtp_host falls back to provider default.
        assert_eq!(
            resolve_smtp_endpoint(
                ProviderKind::Outlook,
                "outlook.office365.com",
                Some("  "),
                None
            ),
            ("smtp.office365.com".into(), 587, false)
        );
    }

    #[test]
    fn notification_mode_and_promotion_category_roundtrip() {
        assert_eq!(MailCategory::Promotion.as_str(), "promotion");
        assert_eq!(MailCategory::from_db("PROMOTION"), MailCategory::Promotion);

        assert_eq!(NotificationMode::default(), NotificationMode::SmartImportant);
        assert_eq!(NotificationMode::OtpOnly.as_str(), "otpOnly");
        assert_eq!(NotificationMode::SmartImportant.as_str(), "smartImportant");
        assert_eq!(NotificationMode::All.as_str(), "all");

        assert_eq!(NotificationMode::from_db("otpOnly"), NotificationMode::OtpOnly);
        assert_eq!(NotificationMode::from_db("otp_only"), NotificationMode::OtpOnly);
        assert_eq!(
            NotificationMode::from_db("smartImportant"),
            NotificationMode::SmartImportant
        );
        assert_eq!(
            NotificationMode::from_db("smart_important"),
            NotificationMode::SmartImportant
        );
        assert_eq!(NotificationMode::from_db("all"), NotificationMode::All);
        assert_eq!(
            NotificationMode::from_db("unknown"),
            NotificationMode::SmartImportant
        );

        let json = serde_json::to_string(&NotificationMode::SmartImportant).unwrap();
        assert_eq!(json, "\"smartImportant\"");
        assert_eq!(
            serde_json::from_str::<NotificationMode>("\"otpOnly\"").unwrap(),
            NotificationMode::OtpOnly
        );
    }

    #[test]
    fn normalize_sender_rules_validates_dedups_and_caps() {
        let normalized = normalize_sender_rules(&[
            "  ".into(),
            "Newsletter@OpenAI.COM".into(),
            "@Example.COM".into(),
            "example.com".into(),
            "sub.shop.io".into(),
            "newsletter@openai.com".into(),
        ])
        .unwrap();
        assert_eq!(
            normalized,
            vec!["newsletter@openai.com", "@example.com", "@sub.shop.io"]
        );

        for invalid in [
            "@",
            "@@example.com",
            "localhost",
            "bad@localhost",
            "user@bad_domain.com",
            "user name@example.com",
            "user@@example.com",
            ".leading@example.com",
            "trailing.@example.com",
            "double..dot@example.com",
            "https://example.com",
        ] {
            assert!(
                matches!(
                    normalize_sender_rules(&[invalid.into()]),
                    Err(AppError::Validation(_))
                ),
                "expected validation error for {invalid:?}"
            );
        }

        let max_exact: Vec<String> = (0..MAX_NOTIFICATION_SENDER_RULES)
            .map(|i| format!("user{i}@example.com"))
            .collect();
        assert_eq!(
            normalize_sender_rules(&max_exact).unwrap().len(),
            MAX_NOTIFICATION_SENDER_RULES
        );

        let mut too_many = max_exact;
        too_many.push("overflow@example.com".into());
        assert!(matches!(
            normalize_sender_rules(&too_many),
            Err(AppError::Validation(_))
        ));
    }

    #[test]
    fn sender_override_precedence_and_domain_boundaries() {
        let vip = vec!["boss@shop.com".into(), "@bank.com".into()];
        let muted = vec!["@shop.com".into(), "spam@bank.com".into()];

        // Exact VIP overrides domain mute
        assert_eq!(
            evaluate_sender_override("Boss@Shop.COM", &vip, &muted),
            Some(true)
        );
        // Domain mute silences other senders on that domain and subdomains
        assert_eq!(
            evaluate_sender_override("promo@shop.com", &vip, &muted),
            Some(false)
        );
        assert_eq!(
            evaluate_sender_override("deals@mail.shop.com", &vip, &muted),
            Some(false)
        );
        // Exact mute overrides domain VIP
        assert_eq!(
            evaluate_sender_override("spam@bank.com", &vip, &muted),
            Some(false)
        );
        // Domain VIP matches exact domain and subdomains, NOT suffix-spoofed domains
        assert_eq!(
            evaluate_sender_override("alert@bank.com", &vip, &muted),
            Some(true)
        );
        assert_eq!(
            evaluate_sender_override("alert@mail.bank.com", &vip, &muted),
            Some(true)
        );
        assert_eq!(
            evaluate_sender_override("phish@evilbank.com", &vip, &muted),
            None
        );
        assert_eq!(
            evaluate_sender_override("phish@evil-bank.com", &vip, &muted),
            None
        );
        // Exact mute beats exact VIP on conflict
        assert_eq!(
            evaluate_sender_override(
                "both@example.com",
                &["both@example.com".into()],
                &["both@example.com".into()]
            ),
            Some(false)
        );
    }
}
