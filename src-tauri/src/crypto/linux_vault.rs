use crate::crypto::VaultBackend;
use crate::error::{AppError, AppResult};
use aes_gcm::{
    aead::{Aead, KeyInit, Payload},
    Aes256Gcm, Nonce,
};
use base64::{engine::general_purpose::STANDARD, Engine};
use maildock_core::vault::SecretVault;
use rand::{rngs::OsRng, RngCore};
use std::io::Write;
use std::path::Path;
use zeroize::Zeroizing;

const WIRE_PREFIX: &str = "mdk1:";
const VAULT_AAD: &[u8] = b"maildock-linux-vault-v1";
const KEY_LEN: usize = 32;
const NONCE_LEN: usize = 12;
const TAG_LEN: usize = 16;
const KEY_FILE_NAME: &str = ".master.key";
const DB_FILE_NAME: &str = "maildock.db";
#[cfg(target_os = "linux")]
const KEYRING_SERVICE: &str = "com.maildock.desktop";
#[cfg(target_os = "linux")]
const KEYRING_USER: &str = "master-key-v1";
const KEYRING_LOCKED_ERR: &str =
    "无法访问 Linux 系统密钥环，请先解锁 GNOME Keyring / KWallet 后重试";

pub struct LinuxVault {
    key: Zeroizing<[u8; KEY_LEN]>,
}

impl LinuxVault {
    pub fn from_key(key: [u8; KEY_LEN]) -> Self {
        Self {
            key: Zeroizing::new(key),
        }
    }

    #[cfg(target_os = "linux")]
    pub fn open(data_dir: &Path) -> AppResult<(Self, VaultBackend)> {
        Self::open_with_keyring(data_dir, &SystemKeyring)
    }

    fn open_with_keyring(
        data_dir: &Path,
        keyring: &dyn KeyringStore,
    ) -> AppResult<(Self, VaultBackend)> {
        let key_path = data_dir.join(KEY_FILE_NAME);
        if let Some(key) = read_key_file_if_exists(&key_path)? {
            return Ok((Self { key }, VaultBackend::LinuxKeyFile));
        }

        let db_exists = data_dir.join(DB_FILE_NAME).exists();
        match keyring.get_master_key() {
            KeyringLookup::Found(encoded) => {
                let key = decode_key_b64(&encoded)?;
                Ok((Self { key }, VaultBackend::LinuxSecretService))
            }
            KeyringLookup::AccessError(reason) => {
                if db_exists {
                    tracing::error!(
                        "Linux keyring lookup failed while maildock.db already exists: {reason}"
                    );
                    return Err(AppError::Crypto(KEYRING_LOCKED_ERR.into()));
                }
                tracing::warn!(
                    "Linux 系统密钥环不可用 ({reason})，降级为本机 0600 密钥文件"
                );
                let key = generate_master_key();
                write_key_file_atomic(data_dir, &key_path, &key)?;
                Ok((Self { key }, VaultBackend::LinuxKeyFile))
            }
            KeyringLookup::Missing => {
                let key = generate_master_key();
                let encoded = encode_key_b64(&key);
                match keyring.set_master_key(&encoded) {
                    Ok(()) => match keyring.get_master_key() {
                        KeyringLookup::Found(read_back)
                            if decode_key_b64(&read_back).is_ok_and(|k| *k == *key) =>
                        {
                            return Ok((Self { key }, VaultBackend::LinuxSecretService));
                        }
                        KeyringLookup::Found(_) => {
                            tracing::warn!(
                                "Linux 系统密钥环读回校验不一致，降级为本机 0600 密钥文件"
                            );
                        }
                        KeyringLookup::Missing => {
                            tracing::warn!(
                                "Linux 系统密钥环未持久化主密钥，降级为本机 0600 密钥文件"
                            );
                        }
                        KeyringLookup::AccessError(reason) => {
                            tracing::warn!(
                                "Linux 系统密钥环读回校验失败 ({reason})，降级为本机 0600 密钥文件"
                            );
                        }
                    },
                    Err(reason) => {
                        tracing::warn!(
                            "写入 Linux 系统密钥环失败 ({reason})，降级为本机 0600 密钥文件"
                        );
                    }
                }
                write_key_file_atomic(data_dir, &key_path, &key)?;
                Ok((Self { key }, VaultBackend::LinuxKeyFile))
            }
        }
    }
}

impl SecretVault for LinuxVault {
    fn seal(&self, plaintext: &[u8]) -> AppResult<String> {
        seal_with_key(&self.key, plaintext)
    }

    fn unseal(&self, sealed: &str) -> AppResult<Vec<u8>> {
        unseal_with_key(&self.key, sealed)
    }
}

pub fn seal_with_key(key: &[u8; KEY_LEN], plaintext: &[u8]) -> AppResult<String> {
    let cipher = Aes256Gcm::new_from_slice(key)
        .map_err(|_| AppError::Crypto("无效的本地主密钥".into()))?;
    let mut nonce_bytes = [0u8; NONCE_LEN];
    OsRng.fill_bytes(&mut nonce_bytes);
    let ciphertext = cipher
        .encrypt(
            Nonce::from_slice(&nonce_bytes),
            Payload {
                msg: plaintext,
                aad: VAULT_AAD,
            },
        )
        .map_err(|_| AppError::Crypto("AES-256-GCM 加密失败".into()))?;

    let mut combined = Vec::with_capacity(NONCE_LEN + ciphertext.len());
    combined.extend_from_slice(&nonce_bytes);
    combined.extend_from_slice(&ciphertext);
    Ok(format!("{WIRE_PREFIX}{}", STANDARD.encode(&combined)))
}

pub fn unseal_with_key(key: &[u8; KEY_LEN], sealed: &str) -> AppResult<Vec<u8>> {
    let encoded = sealed
        .strip_prefix(WIRE_PREFIX)
        .ok_or_else(|| AppError::Crypto("密文前缀无效".into()))?;
    let raw = STANDARD
        .decode(encoded)
        .map_err(|_| AppError::Crypto("密文 Base64 编码无效".into()))?;
    if raw.len() < NONCE_LEN + TAG_LEN {
        return Err(AppError::Crypto("密文长度无效".into()));
    }
    let (nonce_bytes, ciphertext) = raw.split_at(NONCE_LEN);
    let cipher = Aes256Gcm::new_from_slice(key)
        .map_err(|_| AppError::Crypto("无效的本地主密钥".into()))?;
    cipher
        .decrypt(
            Nonce::from_slice(nonce_bytes),
            Payload {
                msg: ciphertext,
                aad: VAULT_AAD,
            },
        )
        .map_err(|_| AppError::Crypto("本地解密失败，密钥不匹配或密文已被篡改".into()))
}

fn generate_master_key() -> Zeroizing<[u8; KEY_LEN]> {
    let mut key = Zeroizing::new([0u8; KEY_LEN]);
    OsRng.fill_bytes(&mut *key);
    key
}

fn encode_key_b64(key: &[u8; KEY_LEN]) -> Zeroizing<String> {
    Zeroizing::new(STANDARD.encode(key))
}

fn decode_key_b64(encoded: &str) -> AppResult<Zeroizing<[u8; KEY_LEN]>> {
    let decoded = Zeroizing::new(
        STANDARD
            .decode(encoded.trim())
            .map_err(|_| AppError::Crypto("系统密钥环中的主密钥编码无效".into()))?,
    );
    if decoded.len() != KEY_LEN {
        return Err(AppError::Crypto("系统密钥环中的主密钥长度无效".into()));
    }
    let mut key = Zeroizing::new([0u8; KEY_LEN]);
    key.copy_from_slice(&decoded);
    Ok(key)
}

fn read_key_file_if_exists(key_path: &Path) -> AppResult<Option<Zeroizing<[u8; KEY_LEN]>>> {
    let raw = match std::fs::read(key_path) {
        Ok(bytes) => Zeroizing::new(bytes),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(e) => {
            return Err(AppError::Crypto(format!("无法读取本机密钥文件: {e}")));
        }
    };
    if raw.len() != KEY_LEN {
        return Err(AppError::Crypto(
            "本机密钥文件格式或长度无效，已拒绝覆盖以保护现有凭据".into(),
        ));
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        if let Ok(meta) = std::fs::metadata(key_path) {
            if (meta.permissions().mode() & 0o777) != 0o600 {
                let _ =
                    std::fs::set_permissions(key_path, std::fs::Permissions::from_mode(0o600));
            }
        }
    }
    let mut key = Zeroizing::new([0u8; KEY_LEN]);
    key.copy_from_slice(&raw);
    Ok(Some(key))
}

fn write_key_file_atomic(
    data_dir: &Path,
    key_path: &Path,
    key: &[u8; KEY_LEN],
) -> AppResult<()> {
    std::fs::create_dir_all(data_dir)
        .map_err(|e| AppError::Crypto(format!("无法创建凭据数据目录: {e}")))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(data_dir, std::fs::Permissions::from_mode(0o700))
            .map_err(|e| AppError::Crypto(format!("无法设置凭据目录权限: {e}")))?;
    }

    let mut suffix_bytes = [0u8; 8];
    OsRng.fill_bytes(&mut suffix_bytes);
    let mut suffix = String::with_capacity(16);
    for b in suffix_bytes {
        use std::fmt::Write as _;
        let _ = write!(suffix, "{b:02x}");
    }
    let tmp_path = data_dir.join(format!("{KEY_FILE_NAME}.tmp.{suffix}"));

    let write_res = (|| -> std::io::Result<()> {
        let mut opts = std::fs::OpenOptions::new();
        opts.write(true).create_new(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            opts.mode(0o600);
        }
        let mut file = opts.open(&tmp_path)?;
        file.write_all(key)?;
        file.flush()?;
        file.sync_all()?;
        Ok(())
    })();

    if let Err(e) = write_res {
        let _ = std::fs::remove_file(&tmp_path);
        return Err(AppError::Crypto(format!("无法写入本机密钥文件: {e}")));
    }

    if let Err(e) = std::fs::rename(&tmp_path, key_path) {
        let _ = std::fs::remove_file(&tmp_path);
        return Err(AppError::Crypto(format!("无法保存本机密钥文件: {e}")));
    }

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(key_path, std::fs::Permissions::from_mode(0o600))
            .map_err(|e| AppError::Crypto(format!("无法设置本机密钥文件权限: {e}")))?;
    }

    Ok(())
}

enum KeyringLookup {
    Found(Zeroizing<String>),
    Missing,
    AccessError(String),
}

trait KeyringStore {
    fn get_master_key(&self) -> KeyringLookup;
    fn set_master_key(&self, encoded: &str) -> Result<(), String>;
}

#[cfg(target_os = "linux")]
struct SystemKeyring;

#[cfg(target_os = "linux")]
impl KeyringStore for SystemKeyring {
    fn get_master_key(&self) -> KeyringLookup {
        let entry = match keyring::Entry::new(KEYRING_SERVICE, KEYRING_USER) {
            Ok(entry) => entry,
            Err(e) => return KeyringLookup::AccessError(e.to_string()),
        };
        match entry.get_password() {
            Ok(secret) => KeyringLookup::Found(Zeroizing::new(secret)),
            Err(keyring::Error::NoEntry) => KeyringLookup::Missing,
            Err(e) => KeyringLookup::AccessError(e.to_string()),
        }
    }

    fn set_master_key(&self, encoded: &str) -> Result<(), String> {
        let entry =
            keyring::Entry::new(KEYRING_SERVICE, KEYRING_USER).map_err(|e| e.to_string())?;
        entry.set_password(encoded).map_err(|e| e.to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    struct MockKeyring {
        stored: Mutex<Option<String>>,
        fail_get: Option<String>,
        fail_set: Option<String>,
        drop_writes: bool,
    }

    impl MockKeyring {
        fn working() -> Self {
            Self {
                stored: Mutex::new(None),
                fail_get: None,
                fail_set: None,
                drop_writes: false,
            }
        }

        fn with_existing(key: &[u8; KEY_LEN]) -> Self {
            Self {
                stored: Mutex::new(Some(STANDARD.encode(key))),
                fail_get: None,
                fail_set: None,
                drop_writes: false,
            }
        }

        fn locked(reason: &str) -> Self {
            Self {
                stored: Mutex::new(None),
                fail_get: Some(reason.into()),
                fail_set: Some(reason.into()),
                drop_writes: false,
            }
        }

        fn non_persisting() -> Self {
            Self {
                stored: Mutex::new(None),
                fail_get: None,
                fail_set: None,
                drop_writes: true,
            }
        }
    }

    impl KeyringStore for MockKeyring {
        fn get_master_key(&self) -> KeyringLookup {
            if let Some(err) = &self.fail_get {
                return KeyringLookup::AccessError(err.clone());
            }
            match self.stored.lock().unwrap().clone() {
                Some(v) => KeyringLookup::Found(Zeroizing::new(v)),
                None => KeyringLookup::Missing,
            }
        }

        fn set_master_key(&self, encoded: &str) -> Result<(), String> {
            if let Some(err) = &self.fail_set {
                return Err(err.clone());
            }
            if !self.drop_writes {
                *self.stored.lock().unwrap() = Some(encoded.to_string());
            }
            Ok(())
        }
    }

    #[test]
    fn aes_gcm_roundtrip_and_tamper_detection() {
        let key = [0x42u8; KEY_LEN];
        let vault = LinuxVault::from_key(key);
        let plain = b"secret\0payload-utf8-\xe5\xaf\x86\xe7\xa0\x81";

        let sealed1 = vault.seal(plain).unwrap();
        let sealed2 = vault.seal(plain).unwrap();
        assert!(sealed1.starts_with(WIRE_PREFIX));
        assert_ne!(sealed1, sealed2, "fresh random nonce must vary ciphertext");
        assert_eq!(vault.unseal(&sealed1).unwrap(), plain);
        assert_eq!(vault.unseal(&sealed2).unwrap(), plain);

        // Wrong prefix / garbage / truncated inputs
        assert!(vault.unseal("").is_err());
        assert!(vault.unseal("not-mdk1").is_err());
        assert!(vault.unseal("mdk1:!!!").is_err());
        assert!(vault.unseal("mdk1:AAAA").is_err());

        // Tamper ciphertext
        let mut raw = STANDARD
            .decode(sealed1.strip_prefix(WIRE_PREFIX).unwrap())
            .unwrap();
        let last = raw.len() - 1;
        raw[last] ^= 0x01;
        let tampered = format!("{WIRE_PREFIX}{}", STANDARD.encode(&raw));
        assert!(vault.unseal(&tampered).is_err());

        // Wrong key
        let wrong_vault = LinuxVault::from_key([0x99u8; KEY_LEN]);
        assert!(wrong_vault.unseal(&sealed1).is_err());
    }

    #[test]
    fn json_roundtrip_and_database_reopen() -> AppResult<()> {
        use maildock_core::{
            db::Database,
            models::UpdateSettingsInput,
            vault::{seal_json, unseal_json},
        };
        use std::sync::Arc;

        let dir = tempfile::tempdir()?;
        let keyring = MockKeyring::locked("no dbus");
        let (vault, backend) = LinuxVault::open_with_keyring(dir.path(), &keyring)?;
        assert_eq!(backend, VaultBackend::LinuxKeyFile);

        let value = serde_json::json!({"password": "密码-123"});
        let sealed = seal_json(&vault, &value)?;
        assert_eq!(unseal_json::<serde_json::Value>(&vault, &sealed)?, value);

        let db_path = dir.path().join(DB_FILE_NAME);
        let db = Database::open(&db_path, Arc::new(vault))?;
        db.update_settings(&UpdateSettingsInput {
            proxy_password: Some("proxy-pass".into()),
            ..Default::default()
        })?;
        let key = db.ensure_push_e2ee_key()?;
        drop(db);

        // Reopen: existing .master.key must be reused even if keyring becomes available later
        let keyring_later = MockKeyring::working();
        let (vault2, backend2) = LinuxVault::open_with_keyring(dir.path(), &keyring_later)?;
        assert_eq!(backend2, VaultBackend::LinuxKeyFile);
        let reopened = Database::open(&db_path, Arc::new(vault2))?;
        assert_eq!(
            reopened.get_proxy_config()?.password.as_deref(),
            Some("proxy-pass")
        );
        assert_eq!(reopened.ensure_push_e2ee_key()?, key);
        Ok(())
    }

    #[test]
    fn existing_key_file_takes_priority_and_rejects_corrupted_file() {
        let dir = tempfile::tempdir().unwrap();
        let key = [0xABu8; KEY_LEN];
        std::fs::write(dir.path().join(KEY_FILE_NAME), key).unwrap();

        let keyring = MockKeyring::with_existing(&[0x11u8; KEY_LEN]);
        let (vault, backend) = LinuxVault::open_with_keyring(dir.path(), &keyring).unwrap();
        assert_eq!(backend, VaultBackend::LinuxKeyFile);
        let sealed = seal_with_key(&key, b"hello").unwrap();
        assert_eq!(vault.unseal(&sealed).unwrap(), b"hello");

        // Corrupted length must error without overwriting
        std::fs::write(dir.path().join(KEY_FILE_NAME), b"short").unwrap();
        assert!(LinuxVault::open_with_keyring(dir.path(), &keyring).is_err());
        assert_eq!(
            std::fs::read(dir.path().join(KEY_FILE_NAME)).unwrap(),
            b"short"
        );
    }

    #[test]
    fn existing_keyring_entry_is_reused() {
        let dir = tempfile::tempdir().unwrap();
        let key = [0x55u8; KEY_LEN];
        let keyring = MockKeyring::with_existing(&key);

        let (vault, backend) = LinuxVault::open_with_keyring(dir.path(), &keyring).unwrap();
        assert_eq!(backend, VaultBackend::LinuxSecretService);
        assert!(!dir.path().join(KEY_FILE_NAME).exists());

        let sealed = seal_with_key(&key, b"keyring-data").unwrap();
        assert_eq!(vault.unseal(&sealed).unwrap(), b"keyring-data");
    }

    #[test]
    fn existing_db_with_locked_keyring_refuses_to_generate_new_key() {
        let dir = tempfile::tempdir().unwrap();
        std::fs::write(dir.path().join(DB_FILE_NAME), b"existing-db").unwrap();
        let keyring = MockKeyring::locked("collection locked");

        let err = LinuxVault::open_with_keyring(dir.path(), &keyring)
            .err()
            .expect("must fail when db exists and keyring is locked");
        assert!(
            err.to_string().contains(KEYRING_LOCKED_ERR),
            "unexpected error: {err}"
        );
        assert!(
            !dir.path().join(KEY_FILE_NAME).exists(),
            "must not silently write .master.key when db already exists"
        );
    }

    #[test]
    fn fresh_setup_uses_verified_secret_service_or_falls_back_to_key_file() {
        // Working keyring persists and passes read-back verification
        let dir1 = tempfile::tempdir().unwrap();
        let working = MockKeyring::working();
        let (v1, b1) = LinuxVault::open_with_keyring(dir1.path(), &working).unwrap();
        assert_eq!(b1, VaultBackend::LinuxSecretService);
        assert!(!dir1.path().join(KEY_FILE_NAME).exists());
        let ct = v1.seal(b"persisted").unwrap();
        let (v1_reopen, b1_reopen) = LinuxVault::open_with_keyring(dir1.path(), &working).unwrap();
        assert_eq!(b1_reopen, VaultBackend::LinuxSecretService);
        assert_eq!(v1_reopen.unseal(&ct).unwrap(), b"persisted");

        // Non-persisting keyring fails read-back verification and falls back to .master.key
        let dir2 = tempfile::tempdir().unwrap();
        let silent = MockKeyring::non_persisting();
        let (v2, b2) = LinuxVault::open_with_keyring(dir2.path(), &silent).unwrap();
        assert_eq!(b2, VaultBackend::LinuxKeyFile);
        let key_path = dir2.path().join(KEY_FILE_NAME);
        assert!(key_path.exists());
        assert_eq!(std::fs::read(&key_path).unwrap().len(), KEY_LEN);
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let file_mode = std::fs::metadata(&key_path).unwrap().permissions().mode() & 0o777;
            let dir_mode = std::fs::metadata(dir2.path()).unwrap().permissions().mode() & 0o777;
            assert_eq!(file_mode, 0o600);
            assert_eq!(dir_mode, 0o700);
        }
        let ct2 = v2.seal(b"fallback").unwrap();
        let (v2_reopen, b2_reopen) = LinuxVault::open_with_keyring(dir2.path(), &silent).unwrap();
        assert_eq!(b2_reopen, VaultBackend::LinuxKeyFile);
        assert_eq!(v2_reopen.unseal(&ct2).unwrap(), b"fallback");
    }
}
