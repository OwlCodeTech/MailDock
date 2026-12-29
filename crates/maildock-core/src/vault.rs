use crate::error::{AppError, AppResult};
use serde::{de::DeserializeOwned, Serialize};
use zeroize::Zeroizing;

pub trait SecretVault: Send + Sync {
    fn seal(&self, plaintext: &[u8]) -> AppResult<String>;
    fn unseal(&self, sealed: &str) -> AppResult<Vec<u8>>;
}

pub fn seal_json<T: Serialize>(vault: &dyn SecretVault, value: &T) -> AppResult<String> {
    let mut bytes = Zeroizing::new(Vec::new());
    serde_json::to_writer(&mut *bytes, value)?;
    vault.seal(&bytes)
}
pub fn unseal_json<T: DeserializeOwned>(vault: &dyn SecretVault, sealed: &str) -> AppResult<T> {
    let bytes = Zeroizing::new(vault.unseal(sealed)?);
    serde_json::from_slice(&bytes).map_err(|_| AppError::Crypto("Invalid protected JSON".into()))
}

/// Test fixture only. Prefix and base64 provide no confidentiality.
#[cfg(any(test, feature = "test-vault"))]
pub struct MemoryVault;
#[cfg(any(test, feature = "test-vault"))]
impl SecretVault for MemoryVault {
    fn seal(&self, plaintext: &[u8]) -> AppResult<String> {
        use base64::{engine::general_purpose::STANDARD, Engine};
        Ok(format!("memv1:{}", STANDARD.encode(plaintext)))
    }
    fn unseal(&self, sealed: &str) -> AppResult<Vec<u8>> {
        use base64::{engine::general_purpose::STANDARD, Engine};
        sealed
            .strip_prefix("memv1:")
            .and_then(|s| STANDARD.decode(s).ok())
            .ok_or_else(|| AppError::Crypto("Invalid test secret".into()))
    }
}
