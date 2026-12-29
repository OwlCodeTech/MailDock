use crate::{
    error::{AppError, AppResult},
    mail::proxy::build_http_client,
    models::{NewOtpEvent, ProxyConfig},
};
use aes_gcm::{
    aead::{Aead, Payload},
    Aes256Gcm, KeyInit, Nonce,
};
use base64::{engine::general_purpose::STANDARD, Engine};
use rand::{rngs::OsRng, RngCore};
use serde::{Deserialize, Serialize};
use std::time::Duration;
use zeroize::Zeroizing;

const AAD: &[u8] = b"maildock-push-v1";
const ALG: &str = "AES-256-GCM";

#[derive(Debug, Default, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub enum PushRelayMode {
    #[default]
    Disabled,
    Webhook,
    Ntfy,
    FcmRelay,
}

#[derive(Default, Serialize, Deserialize)]
pub struct PushSecrets {
    pub relay_token: Option<String>,
    pub e2ee_key_b64: Option<String>,
}

#[derive(Clone)]
pub struct PushRelayRuntimeConfig {
    pub enabled: bool,
    pub mode: PushRelayMode,
    pub url: Option<String>,
    pub token: Option<String>,
    pub device_token: Option<String>,
    pub e2ee_enabled: bool,
    pub e2ee_key_b64: Option<String>,
}

#[derive(Clone, Serialize, Deserialize, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PushOtpPayload {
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
impl From<&NewOtpEvent> for PushOtpPayload {
    fn from(e: &NewOtpEvent) -> Self {
        Self {
            event_id: uuid::Uuid::new_v4().to_string(),
            account_id: e.account_id.clone(),
            account_label: e.account_label.clone(),
            account_color: e.account_color.clone(),
            from_name: e.from_name.clone(),
            subject: e.subject.clone(),
            otp_code: e.otp_code.clone(),
            message_id: e.message_id.clone(),
            uid_validity: e.uid_validity,
            uid: e.uid,
            date_ts: e.date_ts,
        }
    }
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EncryptedPushEnvelope {
    pub v: u32,
    pub alg: String,
    #[serde(alias = "nonce_b64")]
    pub nonce_b64: String,
    #[serde(alias = "ct_b64")]
    pub ct_b64: String,
}

pub fn generate_e2ee_key_b64() -> String {
    let mut key = Zeroizing::new([0; 32]);
    OsRng.fill_bytes(&mut *key);
    STANDARD.encode(key.as_slice())
}

pub(crate) fn decode_key(s: &str) -> AppResult<Zeroizing<Vec<u8>>> {
    let invalid = || AppError::Validation("Expected a base64-encoded 32-byte push key".into());
    let key = Zeroizing::new(STANDARD.decode(s).map_err(|_| invalid())?);
    if key.len() != 32 {
        return Err(invalid());
    }
    Ok(key)
}

fn crypto_error() -> AppError {
    AppError::Crypto("Invalid encrypted push message or key".into())
}

pub fn seal_push_payload(
    key_b64: &str,
    payload: &PushOtpPayload,
) -> AppResult<EncryptedPushEnvelope> {
    let key = decode_key(key_b64)?;
    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|_| crypto_error())?;
    let mut nonce = [0; 12];
    OsRng.fill_bytes(&mut nonce);
    let bytes = Zeroizing::new(serde_json::to_vec(payload)?);
    let ct = cipher
        .encrypt(
            Nonce::from_slice(&nonce),
            Payload {
                msg: &bytes,
                aad: AAD,
            },
        )
        .map_err(|_| crypto_error())?;
    Ok(EncryptedPushEnvelope {
        v: 1,
        alg: ALG.into(),
        nonce_b64: STANDARD.encode(nonce),
        ct_b64: STANDARD.encode(ct),
    })
}

pub fn open_push_payload(
    key_b64: &str,
    envelope: &EncryptedPushEnvelope,
) -> AppResult<PushOtpPayload> {
    if envelope.v != 1 || envelope.alg != ALG {
        return Err(crypto_error());
    }
    let key = decode_key(key_b64)?;
    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|_| crypto_error())?;
    let nonce: [u8; 12] = STANDARD
        .decode(&envelope.nonce_b64)
        .map_err(|_| crypto_error())?
        .try_into()
        .map_err(|_| crypto_error())?;
    let ct = STANDARD
        .decode(&envelope.ct_b64)
        .map_err(|_| crypto_error())?;
    let bytes = Zeroizing::new(
        cipher
            .decrypt(Nonce::from_slice(&nonce), Payload { msg: &ct, aad: AAD })
            .map_err(|_| crypto_error())?,
    );
    Ok(serde_json::from_slice(&bytes)?)
}

fn relay_url(raw: &str) -> AppResult<url::Url> {
    let invalid =
        || AppError::Validation("Push relay requires HTTPS or a local development endpoint".into());
    let url = url::Url::parse(raw).map_err(|_| invalid())?;
    if !url.username().is_empty()
        || url.password().is_some()
        || url.fragment().is_some()
        || !(url.scheme() == "https"
            || (url.scheme() == "http"
                && matches!(url.host_str(), Some("localhost" | "127.0.0.1"))))
    {
        return Err(invalid());
    }
    Ok(url)
}

pub async fn dispatch_push_notification(
    config: &PushRelayRuntimeConfig,
    payload: &PushOtpPayload,
    proxy: Option<&ProxyConfig>,
) -> AppResult<()> {
    if !config.enabled {
        return Err(AppError::Validation("Push relay is disabled".into()));
    }
    let channel = match config.mode {
        PushRelayMode::Disabled => {
            return Err(AppError::Validation("Choose a push relay mode".into()))
        }
        PushRelayMode::Webhook => "webhook",
        PushRelayMode::Ntfy => "ntfy",
        PushRelayMode::FcmRelay => "fcm",
    };
    let url = relay_url(config.url.as_deref().unwrap_or_default())?;
    let mut body = serde_json::json!({"v":1,"channel":channel,"deviceToken":config.device_token,"encrypted":config.e2ee_enabled});
    if config.e2ee_enabled {
        let key = config
            .e2ee_key_b64
            .as_deref()
            .ok_or_else(|| AppError::Validation("Missing push key".into()))?;
        body["envelope"] = serde_json::to_value(seal_push_payload(key, payload)?)?;
    } else {
        body["payload"] = serde_json::to_value(payload)?;
    }
    let mut request = build_http_client(proxy, Duration::from_secs(15))?
        .post(url)
        .json(&body);
    if let Some(token) = &config.token {
        request = request.bearer_auth(token);
    }
    if config.mode == PushRelayMode::Ntfy {
        request = request.header("Title", "MailDock").header("Tags", "key");
    }
    let response = request
        .send()
        .await
        .map_err(|_| AppError::Network("Push relay request failed".into()))?;
    if !response.status().is_success() {
        return Err(AppError::Network(format!(
            "Push relay HTTP {}",
            response.status()
        )));
    }
    Ok(())
}

/// Both IMAP and push claim the same local account and message key before delivery.
pub fn open_and_dedup_push_message(
    db: &crate::db::Database,
    raw_json: &str,
    now: i64,
) -> AppResult<Option<PushOtpPayload>> {
    use crate::db::make_dedup_key;
    let cfg = db.get_push_runtime_config()?;
    let raw: serde_json::Value = serde_json::from_str(raw_json)?;
    let mut payload: PushOtpPayload = match raw.get("encrypted") {
        Some(serde_json::Value::Bool(false)) if !cfg.e2ee_enabled && raw["envelope"].is_null() => {
            serde_json::from_value(raw["payload"].clone())?
        }
        Some(serde_json::Value::Bool(true)) | None => {
            let envelope = if raw.get("encrypted").is_some() {
                serde_json::from_value(raw["envelope"].clone())?
            } else {
                serde_json::from_value(raw)?
            };
            open_push_payload(
                cfg.e2ee_key_b64.as_deref().ok_or_else(crypto_error)?,
                &envelope,
            )?
        }
        _ => return Err(crypto_error()),
    };
    payload.account_id = db.local_push_account_id(&payload.account_id)?;
    if db
        .get_account(&payload.account_id)?
        .is_some_and(|a| !a.notify_enabled)
    {
        return Ok(None);
    }
    let key = make_dedup_key(
        payload.message_id.as_deref(),
        payload.uid_validity,
        payload.uid,
    );
    Ok(db
        .try_mark_notified(&payload.account_id, &key, now)?
        .then_some(payload))
}

#[cfg(test)]
mod tests;
