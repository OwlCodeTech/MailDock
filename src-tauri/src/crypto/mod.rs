pub mod dpapi;
#[cfg(any(target_os = "linux", test))]
pub mod linux_vault;

use crate::error::AppResult;
use maildock_core::vault::SecretVault;
use serde::Serialize;
use std::path::Path;
use std::sync::Arc;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum VaultBackend {
    WindowsDpapi,
    LinuxSecretService,
    LinuxKeyFile,
}

pub fn platform_vault(data_dir: &Path) -> AppResult<(Arc<dyn SecretVault>, VaultBackend)> {
    #[cfg(windows)]
    {
        let _ = data_dir;
        Ok((Arc::new(dpapi::DpapiVault), VaultBackend::WindowsDpapi))
    }
    #[cfg(target_os = "linux")]
    {
        let (vault, backend) = linux_vault::LinuxVault::open(data_dir)?;
        Ok((Arc::new(vault), backend))
    }
    #[cfg(not(any(windows, target_os = "linux")))]
    {
        let _ = data_dir;
        Err(crate::error::AppError::Crypto(
            "当前平台暂不支持本地凭据加密存储".into(),
        ))
    }
}
