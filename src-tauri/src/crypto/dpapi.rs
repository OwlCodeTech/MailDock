use crate::error::{AppError, AppResult};
use base64::{engine::general_purpose::STANDARD, Engine};
use maildock_core::vault::SecretVault;

#[cfg(windows)]
fn transform(input: &[u8], decrypt: bool) -> AppResult<Vec<u8>> {
    use std::ptr::{null, null_mut};
    use windows_sys::Win32::{
        Foundation::LocalFree,
        Security::Cryptography::{
            CryptProtectData, CryptUnprotectData, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB,
        },
    };
    use zeroize::Zeroize;

    struct Output(CRYPT_INTEGER_BLOB);
    impl Drop for Output {
        fn drop(&mut self) {
            if !self.0.pbData.is_null() {
                // DPAPI transfers ownership of the LocalAlloc buffer to us.
                unsafe {
                    std::slice::from_raw_parts_mut(self.0.pbData, self.0.cbData as usize).zeroize();
                    LocalFree(self.0.pbData.cast());
                }
            }
        }
    }
    fn blob(bytes: &[u8]) -> AppResult<CRYPT_INTEGER_BLOB> {
        Ok(CRYPT_INTEGER_BLOB {
            cbData: bytes
                .len()
                .try_into()
                .map_err(|_| AppError::Crypto("Input too large".into()))?,
            pbData: bytes.as_ptr().cast_mut(),
        })
    }
    if input.is_empty() {
        return Err(AppError::Crypto("Empty DPAPI input".into()));
    }
    let source = blob(input)?;
    let entropy = blob(b"MailDock-v1-DPAPI-Entropy")?;
    let mut output = Output(CRYPT_INTEGER_BLOB {
        cbData: 0,
        pbData: null_mut(),
    });
    // Both input blobs are read-only and remain alive through the synchronous call.
    let ok = unsafe {
        if decrypt {
            CryptUnprotectData(
                &source,
                null_mut(),
                &entropy,
                null(),
                null(),
                CRYPTPROTECT_UI_FORBIDDEN,
                &mut output.0,
            )
        } else {
            CryptProtectData(
                &source,
                null(),
                &entropy,
                null(),
                null(),
                CRYPTPROTECT_UI_FORBIDDEN,
                &mut output.0,
            )
        }
    };
    if ok == 0 {
        return Err(AppError::Crypto(
            std::io::Error::last_os_error().to_string(),
        ));
    }
    if output.0.pbData.is_null() || output.0.cbData == 0 {
        return Err(AppError::Crypto("Empty DPAPI output".into()));
    }
    // Copy before the guard wipes and releases the native allocation.
    Ok(unsafe { std::slice::from_raw_parts(output.0.pbData, output.0.cbData as usize) }.to_vec())
}

#[cfg(not(windows))]
fn transform(_: &[u8], _: bool) -> AppResult<Vec<u8>> {
    Err(AppError::Crypto("DPAPI requires Windows".into()))
}

pub fn protect_bytes(input: &[u8]) -> AppResult<Vec<u8>> {
    transform(input, false)
}

pub fn unprotect_bytes(input: &[u8]) -> AppResult<Vec<u8>> {
    transform(input, true)
}

pub fn protect_to_base64(input: &[u8]) -> AppResult<String> {
    Ok(STANDARD.encode(protect_bytes(input)?))
}

pub fn unprotect_from_base64(input: &str) -> AppResult<Vec<u8>> {
    unprotect_bytes(
        &STANDARD
            .decode(input)
            .map_err(|_| AppError::Crypto("Invalid base64".into()))?,
    )
}

pub struct DpapiVault;

impl SecretVault for DpapiVault {
    fn seal(&self, plaintext: &[u8]) -> AppResult<String> {
        protect_to_base64(plaintext)
    }
    fn unseal(&self, sealed: &str) -> AppResult<Vec<u8>> {
        unprotect_from_base64(sealed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn invalid_inputs() {
        assert!(protect_bytes(&[]).is_err());
        assert!(unprotect_bytes(&[]).is_err());
        assert!(unprotect_from_base64("!").is_err());
        assert!(unprotect_bytes(b"garbage").is_err());
    }

    #[cfg(windows)]
    #[test]
    fn round_trip_and_tamper() {
        let plain = b"secret\0bytes";
        let mut sealed = protect_bytes(plain).unwrap();
        assert_ne!(sealed, plain);
        assert_eq!(unprotect_bytes(&sealed).unwrap(), plain);
        sealed[0] ^= 1;
        assert!(unprotect_bytes(&sealed).is_err());
    }

    #[cfg(windows)]
    #[test]
    fn json_round_trip() {
        let value = serde_json::json!({"password":"密码"});
        let sealed = maildock_core::vault::seal_json(&DpapiVault, &value).unwrap();
        assert_eq!(
            maildock_core::vault::unseal_json::<serde_json::Value>(&DpapiVault, &sealed).unwrap(),
            value
        );
    }

    #[cfg(windows)]
    #[test]
    fn legacy_dpapi_json_and_stored_proxy_survive_reopen() -> AppResult<()> {
        use maildock_core::{
            db::Database,
            models::{AccountSecret, UpdateSettingsInput},
            vault::unseal_json,
        };
        use std::sync::Arc;
        let legacy = protect_to_base64(br#"{"kind":"password","password":"legacy"}"#)?;
        let secret: AccountSecret = unseal_json(&DpapiVault, &legacy)?;
        assert!(matches!(secret,AccountSecret::Password{password} if password=="legacy"));
        let dir = tempfile::tempdir()?;
        let path = dir.path().join("maildock.db");
        let db = Database::open(&path, Arc::new(DpapiVault))?;
        db.update_settings(&UpdateSettingsInput {
            proxy_password: Some("proxy".into()),
            ..Default::default()
        })?;
        let key = db.ensure_push_e2ee_key()?;
        drop(db);
        let reopened = Database::open(&path, Arc::new(DpapiVault))?;
        assert_eq!(
            reopened.get_proxy_config()?.password.as_deref(),
            Some("proxy")
        );
        assert_eq!(reopened.ensure_push_e2ee_key()?, key);
        Ok(())
    }
}
