use crate::error::{AppError, AppResult};
use std::path::Path;

pub fn build_startup_command(exe_path: &Path, start_minimized: bool) -> String {
    format!(
        "\"{}\"{}",
        exe_path.display(),
        if start_minimized { " --minimized" } else { "" }
    )
}

#[cfg(windows)]
mod registry {
    use super::*;
    use std::ptr::{null, null_mut};
    use windows_sys::{
        core::w,
        Win32::{
            Foundation::{ERROR_FILE_NOT_FOUND, ERROR_SUCCESS},
            System::Registry::{
                RegCloseKey, RegCreateKeyExW, RegDeleteValueW, RegOpenKeyExW, RegQueryValueExW,
                RegSetValueExW, HKEY, HKEY_CURRENT_USER, KEY_READ, KEY_SET_VALUE,
                REG_OPTION_NON_VOLATILE, REG_SZ,
            },
        },
    };

    struct RunKey(HKEY);

    impl Drop for RunKey {
        fn drop(&mut self) {
            // RunKey owns the handle returned by a successful open or create.
            unsafe {
                RegCloseKey(self.0);
            }
        }
    }

    fn registry_error(status: u32) -> AppError {
        AppError::Internal(format!("无法访问 Windows 启动项 (错误码 {status})"))
    }

    fn open(access: u32, create: bool) -> AppResult<Option<RunKey>> {
        let mut key = null_mut();
        let path = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run");
        let status = if create {
            // A new user profile may not have a Run key yet. Only create it when enabling.
            unsafe {
                RegCreateKeyExW(
                    HKEY_CURRENT_USER,
                    path,
                    0,
                    null(),
                    REG_OPTION_NON_VOLATILE,
                    access,
                    null(),
                    &mut key,
                    null_mut(),
                )
            }
        } else {
            unsafe { RegOpenKeyExW(HKEY_CURRENT_USER, path, 0, access, &mut key) }
        };
        match status {
            ERROR_SUCCESS => Ok(Some(RunKey(key))),
            ERROR_FILE_NOT_FOUND if !create => Ok(None),
            _ => Err(registry_error(status)),
        }
    }

    pub fn set_autostart(enabled: bool, start_minimized: bool) -> AppResult<()> {
        let Some(key) = open(KEY_SET_VALUE, enabled)? else {
            return Ok(());
        };
        let status = if enabled {
            let exe = std::env::current_exe().map_err(|e| AppError::Internal(e.to_string()))?;
            let command: Vec<u16> = build_startup_command(&exe, start_minimized)
                .encode_utf16()
                .chain([0])
                .collect();
            // REG_SZ size is in bytes, including the terminating wide NUL.
            unsafe {
                RegSetValueExW(
                    key.0,
                    w!("MailDock"),
                    0,
                    REG_SZ,
                    command.as_ptr().cast(),
                    std::mem::size_of_val(command.as_slice()) as u32,
                )
            }
        } else {
            unsafe { RegDeleteValueW(key.0, w!("MailDock")) }
        };
        if status == ERROR_SUCCESS || (!enabled && status == ERROR_FILE_NOT_FOUND) {
            Ok(())
        } else {
            Err(registry_error(status))
        }
    }

    pub(crate) fn read_autostart() -> AppResult<bool> {
        let Some(key) = open(KEY_READ, false)? else {
            return Ok(false);
        };
        let mut kind = 0;
        let mut size = 0;
        let status = unsafe {
            RegQueryValueExW(
                key.0,
                w!("MailDock"),
                null(),
                &mut kind,
                null_mut(),
                &mut size,
            )
        };
        match status {
            ERROR_SUCCESS => Ok(kind == REG_SZ && size > 2),
            ERROR_FILE_NOT_FOUND => Ok(false),
            _ => Err(registry_error(status)),
        }
    }
}

#[cfg(windows)]
pub(crate) use registry::read_autostart;
#[cfg(windows)]
pub use registry::set_autostart;

#[cfg(not(windows))]
pub fn set_autostart(enabled: bool, _start_minimized: bool) -> AppResult<()> {
    if enabled {
        return Err(AppError::Validation("仅 Windows 支持开机启动".into()));
    }
    Ok(())
}

pub fn is_autostart_enabled() -> bool {
    #[cfg(windows)]
    {
        read_autostart().unwrap_or(false)
    }
    #[cfg(not(windows))]
    {
        false
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn startup_command_quotes_executable_separately_from_arguments() {
        for exe in [
            r"C:\MailDock.exe",
            r"C:\Program Files\MailDock\MailDock.exe",
        ] {
            assert_eq!(
                build_startup_command(Path::new(exe), false),
                format!("\"{exe}\"")
            );
            assert_eq!(
                build_startup_command(Path::new(exe), true),
                format!("\"{exe}\" --minimized")
            );
        }
    }
}
