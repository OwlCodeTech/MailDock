use crate::{
    db::Database,
    error::{AppError, AppResult},
    models::*,
    vault::unseal_json,
};
use aes_gcm::{
    aead::{Aead, Payload},
    Aes256Gcm, KeyInit, Nonce,
};
use argon2::{Algorithm, Argon2, Params, Version};
use base64::{
    engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD},
    Engine,
};
use flate2::{read::DeflateDecoder, write::DeflateEncoder, Compression};
use rand::{rngs::OsRng, RngCore};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::BTreeMap,
    io::{Read, Write},
};
use zeroize::Zeroizing;

const AAD: &[u8] = b"maildock-transfer-v1";
const COSTS: (u32, u32, u32) = (19456, 2, 1);
const MAX_JSON: usize = 4 * 1024 * 1024;
const MAX_SEALED: usize = 6 * 1024 * 1024;

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportConfigInput {
    pub account_ids: Option<Vec<String>>,
    pub include_proxy: bool,
    pub include_push_pairing: bool,
    pub passphrase: String,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportConfigOutput {
    pub sealed_json: String,
    pub qr_chunks: Vec<String>,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportVaultEntry {
    pub entry_kind: VaultEntryKind,
    pub title: String,
    pub username: Option<String>,
    pub password: Option<String>,
    pub url: Option<String>,
    pub note: String,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportAccount {
    #[serde(default)]
    pub vault_entries: Vec<ExportVaultEntry>,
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
    pub secret: AccountSecret,
    pub oauth_client_id: Option<String>,
    pub use_proxy: bool,
    pub notify_enabled: bool,
}
#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PushPairing {
    pub relay_mode: PushRelayMode,
    pub relay_url: Option<String>,
    pub relay_token: Option<String>,
    pub e2ee_key_b64: Option<String>,
}
#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportBundle {
    pub v: u32,
    pub accounts: Vec<ExportAccount>,
    pub proxy: Option<ProxyConfig>,
    pub push_pairing: Option<PushPairing>,
    #[serde(default)]
    pub alias_domains: Vec<String>,
    #[serde(default)]
    pub notification_mode: Option<NotificationMode>,
    #[serde(default)]
    pub vip_senders: Vec<String>,
    #[serde(default)]
    pub muted_senders: Vec<String>,
}
#[derive(Serialize, Deserialize)]
pub struct SealedTransferEnvelope {
    pub v: u32,
    pub kdf: String,
    pub m_cost: u32,
    pub t_cost: u32,
    pub p_cost: u32,
    pub salt_b64: String,
    pub nonce_b64: String,
    pub ct_b64: String,
}
#[derive(Clone, Copy, PartialEq, Eq)]
pub enum ImportConflictStrategy {
    UpdateExisting,
    SkipExisting,
}
impl From<bool> for ImportConflictStrategy {
    fn from(update: bool) -> Self {
        if update {
            Self::UpdateExisting
        } else {
            Self::SkipExisting
        }
    }
}
#[derive(Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportReport {
    pub added: u32,
    pub updated: u32,
    pub skipped: u32,
    pub proxy_imported: bool,
    pub push_pairing_imported: bool,
}

fn invalid() -> AppError {
    AppError::Validation("Invalid or oversized MailDock transfer".into())
}
fn crypto_error() -> AppError {
    AppError::Crypto("Invalid transfer or passphrase".into())
}
fn cipher(passphrase: &str, salt: &[u8; 16]) -> AppResult<Aes256Gcm> {
    if passphrase.chars().count() < 6 {
        return Err(AppError::Validation(
            "Use at least six characters for the transfer passphrase".into(),
        ));
    }
    let params = Params::new(COSTS.0, COSTS.1, COSTS.2, Some(32)).map_err(|_| crypto_error())?;
    let mut key = Zeroizing::new([0; 32]);
    Argon2::new(Algorithm::Argon2id, Version::V0x13, params)
        .hash_password_into(passphrase.as_bytes(), salt, &mut *key)
        .map_err(|_| crypto_error())?;
    Aes256Gcm::new_from_slice(&*key).map_err(|_| crypto_error())
}

pub fn seal_transfer_bundle(bundle: &ExportBundle, passphrase: &str) -> AppResult<String> {
    let bytes = Zeroizing::new(serde_json::to_vec(bundle)?);
    if bundle.v != 1 || bytes.len() > MAX_JSON {
        return Err(invalid());
    }
    let mut salt = [0; 16];
    let mut nonce = [0; 12];
    OsRng.fill_bytes(&mut salt);
    OsRng.fill_bytes(&mut nonce);
    let cipher = cipher(passphrase, &salt)?;
    let mut encoder = DeflateEncoder::new(Vec::new(), Compression::default());
    encoder.write_all(&bytes)?;
    let compressed = Zeroizing::new(encoder.finish()?);
    let ct = cipher
        .encrypt(
            Nonce::from_slice(&nonce),
            Payload {
                msg: &compressed,
                aad: AAD,
            },
        )
        .map_err(|_| crypto_error())?;
    Ok(serde_json::to_string(&SealedTransferEnvelope {
        v: 1,
        kdf: "argon2id".into(),
        m_cost: COSTS.0,
        t_cost: COSTS.1,
        p_cost: COSTS.2,
        salt_b64: STANDARD.encode(salt),
        nonce_b64: STANDARD.encode(nonce),
        ct_b64: STANDARD.encode(ct),
    })?)
}

pub fn open_transfer_bundle(sealed_json: &str, passphrase: &str) -> AppResult<ExportBundle> {
    if sealed_json.len() > MAX_SEALED {
        return Err(invalid());
    }
    let envelope: SealedTransferEnvelope =
        serde_json::from_str(sealed_json).map_err(|_| invalid())?;
    // Only the fixed v1 costs are supported. Untrusted headers cannot set KDF resource use.
    if envelope.v != 1
        || envelope.kdf != "argon2id"
        || (envelope.m_cost, envelope.t_cost, envelope.p_cost) != COSTS
    {
        return Err(invalid());
    }
    let salt: [u8; 16] = STANDARD
        .decode(envelope.salt_b64)
        .map_err(|_| invalid())?
        .try_into()
        .map_err(|_| invalid())?;
    let nonce: [u8; 12] = STANDARD
        .decode(envelope.nonce_b64)
        .map_err(|_| invalid())?
        .try_into()
        .map_err(|_| invalid())?;
    let ct = STANDARD.decode(envelope.ct_b64).map_err(|_| invalid())?;
    let compressed = Zeroizing::new(
        cipher(passphrase, &salt)?
            .decrypt(Nonce::from_slice(&nonce), Payload { msg: &ct, aad: AAD })
            .map_err(|_| crypto_error())?,
    );
    let mut bytes = Zeroizing::new(Vec::new());
    DeflateDecoder::new(&compressed[..])
        .take(MAX_JSON as u64 + 1)
        .read_to_end(&mut bytes)
        .map_err(|_| invalid())?;
    if bytes.len() > MAX_JSON {
        return Err(invalid());
    }
    let bundle: ExportBundle = serde_json::from_slice(&bytes).map_err(|_| invalid())?;
    if bundle.v != 1 {
        return Err(invalid());
    }
    Ok(bundle)
}

fn transfer_id(raw: &str) -> String {
    let hash = Sha256::digest(raw.as_bytes());
    format!("{:02x}{:02x}", hash[0], hash[1])
}

pub fn encode_qr_chunks(sealed_json: &str, max_chunk_chars: usize) -> AppResult<Vec<String>> {
    if sealed_json.is_empty() || sealed_json.len() > MAX_SEALED {
        return Err(invalid());
    }
    let max = if max_chunk_chars == 0 {
        700
    } else {
        max_chunk_chars
    };
    if max < 200 {
        return Err(AppError::Validation(
            "QR chunks must allow at least 200 characters".into(),
        ));
    }
    let payload = URL_SAFE_NO_PAD.encode(sealed_json);
    // Reserve the header including two five-digit sequence numbers.
    let size = max - "MD1:99999/99999:ffff:".len();
    let total = payload.len().div_ceil(size);
    let id = transfer_id(sealed_json);
    Ok(payload
        .as_bytes()
        .chunks(size)
        .enumerate()
        .map(|(i, bytes)| {
            format!(
                "MD1:{}/{total}:{id}:{}",
                i + 1,
                String::from_utf8_lossy(bytes)
            )
        })
        .collect())
}

pub fn decode_qr_chunks(chunks: &[String]) -> AppResult<String> {
    let mut parts = BTreeMap::new();
    let mut expected = None;
    let mut len = 0;
    for chunk in chunks {
        let mut fields = chunk.split(':');
        if fields.next() != Some("MD1") {
            return Err(invalid());
        }
        let (index, total) = fields
            .next()
            .and_then(|s| s.split_once('/'))
            .ok_or_else(invalid)?;
        let index: usize = index.parse().map_err(|_| invalid())?;
        let total: usize = total.parse().map_err(|_| invalid())?;
        let id = fields.next().ok_or_else(invalid)?;
        let part = fields.next().ok_or_else(invalid)?;
        if index == 0
            || index > total
            || total > chunks.len()
            || id.len() != 4
            || !id.bytes().all(|b| b.is_ascii_hexdigit())
            || part.is_empty()
            || fields.next().is_some()
        {
            return Err(invalid());
        }
        if *expected.get_or_insert((total, id)) != (total, id) {
            return Err(invalid());
        }
        if let Some(previous) = parts.insert(index, part) {
            if part != previous {
                return Err(invalid());
            }
        } else {
            len += part.len();
            if len > MAX_SEALED * 4 / 3 {
                return Err(invalid());
            }
        }
    }
    let (total, id) = expected.ok_or_else(invalid)?;
    if parts.len() != total {
        return Err(invalid());
    }
    let payload: String = parts.into_values().collect();
    let raw = String::from_utf8(URL_SAFE_NO_PAD.decode(payload).map_err(|_| invalid())?)
        .map_err(|_| invalid())?;
    if transfer_id(&raw) != id {
        return Err(invalid());
    }
    Ok(raw)
}

pub fn export_from_database(db: &Database, input: &ExportConfigInput) -> AppResult<String> {
    let mut accounts = vec![];
    for a in db.list_account_records()? {
        if input
            .account_ids
            .as_ref()
            .is_some_and(|ids| !ids.contains(&a.id))
        {
            continue;
        }
        let secret = unseal_json(db.vault.as_ref(), &a.secret_dpapi_b64)?;
        let vault_entries = db
            .list_vault_entries(Some(&a.id), None)?
            .into_iter()
            .map(|v| ExportVaultEntry {
                entry_kind: v.entry_kind,
                title: v.title,
                username: v.username,
                password: v.password,
                url: v.url,
                note: v.note,
            })
            .collect();
        accounts.push(ExportAccount {
            vault_entries,
            id: a.id,
            provider: a.provider,
            label: a.label,
            color: a.color,
            email: a.email,
            imap_host: a.imap_host,
            imap_port: a.imap_port,
            smtp_host: a.smtp_host,
            smtp_port: a.smtp_port,
            use_tls: a.use_tls,
            auth_type: a.auth_type,
            secret,
            oauth_client_id: a.oauth_client_id,
            use_proxy: a.use_proxy,
            notify_enabled: a.notify_enabled,
        });
    }
    let proxy = input
        .include_proxy
        .then(|| db.get_proxy_config())
        .transpose()?;
    let push_pairing = if input.include_push_pairing {
        let cfg = db.get_push_runtime_config()?;
        Some(PushPairing {
            relay_mode: cfg.mode,
            relay_url: cfg.url,
            relay_token: cfg.token,
            e2ee_key_b64: cfg.e2ee_key_b64,
        })
    } else {
        None
    };
    let current_settings = db.get_settings_view()?;
    seal_transfer_bundle(
        &ExportBundle {
            v: 1,
            accounts,
            proxy,
            push_pairing,
            alias_domains: current_settings.alias_domains,
            notification_mode: Some(current_settings.notification_mode),
            vip_senders: current_settings.vip_senders,
            muted_senders: current_settings.muted_senders,
        },
        &input.passphrase,
    )
}

pub fn import_into_database(
    db: &Database,
    sealed_json: &str,
    passphrase: &str,
    strategy: ImportConflictStrategy,
) -> AppResult<ImportReport> {
    let bundle = open_transfer_bundle(sealed_json, passphrase)?;
    let mut settings = UpdateSettingsInput::default();
    if let Some(p) = bundle.proxy {
        settings.proxy_enabled = Some(p.enabled);
        settings.proxy_protocol = Some(p.protocol);
        settings.proxy_host = Some(p.host);
        settings.proxy_port = Some(p.port);
        settings.proxy_username = Some(p.username.unwrap_or_default());
        settings.proxy_password = Some(p.password.unwrap_or_default());
    }
    if let Some(p) = bundle.push_pairing {
        settings.push_relay_mode = Some(p.relay_mode);
        settings.push_relay_url = Some(p.relay_url.unwrap_or_default());
        settings.push_relay_token = Some(p.relay_token.unwrap_or_default());
        settings.push_e2ee_key_b64 = Some(p.e2ee_key_b64.unwrap_or_default());
    }
    let current_settings = db.get_settings_view()?;
    if !bundle.alias_domains.is_empty() {
        let incoming = normalize_alias_domains(&bundle.alias_domains)?;
        if !incoming.is_empty() {
            let mut merged = current_settings.alias_domains.clone();
            for domain in incoming {
                if !merged
                    .iter()
                    .any(|existing| existing.eq_ignore_ascii_case(&domain))
                {
                    if merged.len() >= MAX_ALIAS_DOMAINS {
                        break;
                    }
                    merged.push(domain);
                }
            }
            settings.alias_domains = Some(normalize_alias_domains(&merged)?);
        }
    }
    if let Some(mode) = bundle.notification_mode {
        settings.notification_mode = Some(mode);
    }
    if !bundle.vip_senders.is_empty() {
        let incoming = normalize_sender_rules(&bundle.vip_senders)?;
        if !incoming.is_empty() {
            let mut merged = current_settings.vip_senders.clone();
            for rule in incoming {
                if !merged
                    .iter()
                    .any(|existing| existing.eq_ignore_ascii_case(&rule))
                {
                    if merged.len() >= MAX_NOTIFICATION_SENDER_RULES {
                        break;
                    }
                    merged.push(rule);
                }
            }
            settings.vip_senders = Some(normalize_sender_rules(&merged)?);
        }
    }
    if !bundle.muted_senders.is_empty() {
        let incoming = normalize_sender_rules(&bundle.muted_senders)?;
        if !incoming.is_empty() {
            let mut merged = current_settings.muted_senders;
            for rule in incoming {
                if !merged
                    .iter()
                    .any(|existing| existing.eq_ignore_ascii_case(&rule))
                {
                    if merged.len() >= MAX_NOTIFICATION_SENDER_RULES {
                        break;
                    }
                    merged.push(rule);
                }
            }
            settings.muted_senders = Some(normalize_sender_rules(&merged)?);
        }
    }
    db.import_accounts(bundle.accounts, settings, strategy)
}

#[cfg(test)]
mod tests;
