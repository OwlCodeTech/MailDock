use crate::error::{AppError, AppResult};
use std::path::Path;

pub fn build_startup_command(exe_path: &Path, start_minimized: bool) -> String {
    format!(
        "\"{}\"{}",
        exe_path.display(),
        if start_minimized { " --minimized" } else { "" }
    )
}

fn escape_desktop_exec_arg(raw: &str) -> String {
    let mut escaped = String::with_capacity(raw.len() + 2);
    escaped.push('"');
    for ch in raw.chars() {
        match ch {
            '\\' => escaped.push_str(r"\\\\"),
            '"' => escaped.push_str(r#"\\""#),
            '$' => escaped.push_str(r"\\$"),
            '`' => escaped.push_str(r"\\`"),
            '%' => escaped.push_str("%%"),
            '\n' => escaped.push_str(r"\n"),
            '\r' => escaped.push_str(r"\r"),
            '\t' => escaped.push_str(r"\t"),
            _ => escaped.push(ch),
        }
    }
    escaped.push('"');
    escaped
}

pub fn build_linux_desktop_entry(exe_path: &Path, start_minimized: bool) -> String {
    let exec_target = escape_desktop_exec_arg(&exe_path.to_string_lossy());
    let exec_line = if start_minimized {
        format!("{exec_target} --minimized")
    } else {
        exec_target
    };
    format!(
        "[Desktop Entry]\n\
         Type=Application\n\
         Version=1.0\n\
         Name=MailDock\n\
         Exec={exec_line}\n\
         Icon=maildock\n\
         Terminal=false\n\
         Categories=Network;Email;\n\
         X-GNOME-Autostart-enabled=true\n\
         StartupWMClass=maildock\n"
    )
}

#[cfg(any(target_os = "linux", test))]
fn parse_desktop_entry_enabled(content: &str) -> bool {
    let mut has_exec = false;
    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed.eq_ignore_ascii_case("Hidden=true")
            || trimmed.eq_ignore_ascii_case("X-GNOME-Autostart-enabled=false")
        {
            return false;
        }
        if let Some(val) = trimmed.strip_prefix("Exec=") {
            if !val.trim().is_empty() {
                has_exec = true;
            }
        }
    }
    has_exec
}

#[cfg(any(target_os = "linux", test))]
fn xdg_autostart_path_from(
    xdg_config_home: Option<&std::ffi::OsStr>,
    home: Option<&std::ffi::OsStr>,
) -> AppResult<std::path::PathBuf> {
    let config_dir = match xdg_config_home {
        Some(val) if !val.is_empty() => std::path::PathBuf::from(val),
        _ => {
            let home = home
                .filter(|v| !v.is_empty())
                .ok_or_else(|| {
                    AppError::Internal(
                        "无法确定用户配置目录 (XDG_CONFIG_HOME / HOME 未设置)".into(),
                    )
                })?;
            std::path::PathBuf::from(home).join(".config")
        }
    };
    Ok(config_dir.join("autostart").join("maildock.desktop"))
}

#[cfg(any(target_os = "linux", test))]
fn resolve_linux_executable_from(
    appimage: Option<&std::ffi::OsStr>,
    current_exe: std::path::PathBuf,
) -> std::path::PathBuf {
    if let Some(path) = appimage.filter(|v| !v.is_empty()) {
        return std::path::PathBuf::from(path);
    }
    current_exe
}

#[cfg(any(target_os = "linux", test))]
fn write_or_remove_desktop_entry(
    path: &Path,
    exe: Option<&Path>,
    enabled: bool,
    start_minimized: bool,
) -> AppResult<()> {
    if enabled {
        let exe = exe.ok_or_else(|| AppError::Internal("无法获取程序路径".into()))?;
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)
                .map_err(|e| AppError::Internal(format!("无法创建 XDG 自启动目录: {e}")))?;
        }
        let content = build_linux_desktop_entry(exe, start_minimized);
        std::fs::write(path, content)
            .map_err(|e| AppError::Internal(format!("无法写入 XDG 自启动配置: {e}")))?;
    } else {
        match std::fs::remove_file(path) {
            Ok(()) => {}
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(e) => {
                return Err(AppError::Internal(format!("无法移除 XDG 自启动配置: {e}")));
            }
        }
    }
    Ok(())
}

#[cfg(any(target_os = "linux", test))]
fn read_desktop_entry_enabled_at(path: &Path) -> AppResult<bool> {
    match std::fs::read_to_string(path) {
        Ok(content) => Ok(parse_desktop_entry_enabled(&content)),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(false),
        Err(e) => Err(AppError::Internal(format!("无法读取 XDG 自启动配置: {e}"))),
    }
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

#[cfg(target_os = "linux")]
mod xdg {
    use super::*;
    use std::path::PathBuf;

    fn autostart_file_path() -> AppResult<PathBuf> {
        let xdg_config_home = std::env::var_os("XDG_CONFIG_HOME");
        let home = std::env::var_os("HOME");
        xdg_autostart_path_from(xdg_config_home.as_deref(), home.as_deref())
    }

    fn resolve_executable() -> AppResult<PathBuf> {
        let appimage = std::env::var_os("APPIMAGE");
        if let Some(path) = appimage.filter(|v| !v.is_empty()) {
            return Ok(PathBuf::from(path));
        }
        let current = std::env::current_exe().map_err(|e| AppError::Internal(e.to_string()))?;
        Ok(resolve_linux_executable_from(None, current))
    }

    pub fn set_autostart(enabled: bool, start_minimized: bool) -> AppResult<()> {
        let path = autostart_file_path()?;
        if enabled {
            let exe = resolve_executable()?;
            write_or_remove_desktop_entry(&path, Some(&exe), true, start_minimized)
        } else {
            write_or_remove_desktop_entry(&path, None, false, start_minimized)
        }
    }

    pub(crate) fn read_autostart() -> AppResult<bool> {
        let path = autostart_file_path()?;
        read_desktop_entry_enabled_at(&path)
    }
}

#[cfg(windows)]
pub(crate) use registry::read_autostart;
#[cfg(windows)]
pub use registry::set_autostart;

#[cfg(target_os = "linux")]
pub(crate) use xdg::read_autostart;
#[cfg(target_os = "linux")]
pub use xdg::set_autostart;

#[cfg(not(any(windows, target_os = "linux")))]
pub fn set_autostart(enabled: bool, _start_minimized: bool) -> AppResult<()> {
    if enabled {
        return Err(AppError::Validation("当前平台不支持开机自动启动".into()));
    }
    Ok(())
}

pub fn is_autostart_enabled() -> bool {
    #[cfg(any(windows, target_os = "linux"))]
    {
        read_autostart().unwrap_or(false)
    }
    #[cfg(not(any(windows, target_os = "linux")))]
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

    #[test]
    fn linux_desktop_entry_formats_and_escapes_exec_correctly() {
        let entry = build_linux_desktop_entry(Path::new("/usr/bin/maildock"), false);
        assert!(entry.starts_with("[Desktop Entry]\n"));
        assert!(entry.contains("Type=Application\n"));
        assert!(entry.contains("Version=1.0\n"));
        assert!(entry.contains("Name=MailDock\n"));
        assert!(entry.contains("Exec=\"/usr/bin/maildock\"\n"));
        assert!(entry.contains("Icon=maildock\n"));
        assert!(entry.contains("Terminal=false\n"));
        assert!(entry.contains("Categories=Network;Email;\n"));
        assert!(entry.contains("X-GNOME-Autostart-enabled=true\n"));
        assert!(entry.contains("StartupWMClass=maildock\n"));
        assert!(parse_desktop_entry_enabled(&entry));

        let appimage_entry = build_linux_desktop_entry(
            Path::new("/home/alice/My Apps/MailDock 100% $v1.AppImage"),
            true,
        );
        assert!(appimage_entry.contains(
            "Exec=\"/home/alice/My Apps/MailDock 100%% \\\\$v1.AppImage\" --minimized\n"
        ));
        assert!(parse_desktop_entry_enabled(&appimage_entry));
    }

    #[test]
    fn desktop_entry_parser_respects_disabled_flags() {
        assert!(!parse_desktop_entry_enabled(
            "[Desktop Entry]\nExec=/usr/bin/maildock\nHidden=true\n"
        ));
        assert!(!parse_desktop_entry_enabled(
            "[Desktop Entry]\nExec=/usr/bin/maildock\nX-GNOME-Autostart-enabled=false\n"
        ));
        assert!(!parse_desktop_entry_enabled("[Desktop Entry]\nName=MailDock\n"));
    }

    #[test]
    fn xdg_path_appimage_and_roundtrip_lifecycle() -> AppResult<()> {
        use std::ffi::OsStr;
        use std::path::PathBuf;

        // XDG_CONFIG_HOME overrides HOME/.config
        assert_eq!(
            xdg_autostart_path_from(Some(OsStr::new("/tmp/xdg")), Some(OsStr::new("/home/u")))?,
            PathBuf::from("/tmp/xdg")
                .join("autostart")
                .join("maildock.desktop")
        );
        // Empty XDG_CONFIG_HOME falls back to HOME/.config
        assert_eq!(
            xdg_autostart_path_from(Some(OsStr::new("")), Some(OsStr::new("/home/u")))?,
            PathBuf::from("/home/u")
                .join(".config")
                .join("autostart")
                .join("maildock.desktop")
        );
        assert!(xdg_autostart_path_from(None, None).is_err());

        // APPIMAGE takes precedence over current_exe
        assert_eq!(
            resolve_linux_executable_from(
                Some(OsStr::new("/home/u/MailDock.AppImage")),
                PathBuf::from("/tmp/.mount_abc/usr/bin/maildock")
            ),
            PathBuf::from("/home/u/MailDock.AppImage")
        );
        assert_eq!(
            resolve_linux_executable_from(
                Some(OsStr::new("")),
                PathBuf::from("/usr/bin/maildock")
            ),
            PathBuf::from("/usr/bin/maildock")
        );

        // Full write -> read -> disable -> read lifecycle on disk
        let dir = tempfile::tempdir()?;
        let desktop_path = dir.path().join("autostart").join("maildock.desktop");
        assert!(!read_desktop_entry_enabled_at(&desktop_path)?);
        write_or_remove_desktop_entry(
            &desktop_path,
            Some(Path::new("/usr/bin/maildock")),
            true,
            true,
        )?;
        assert!(read_desktop_entry_enabled_at(&desktop_path)?);
        let content = std::fs::read_to_string(&desktop_path)?;
        assert!(content.contains("Exec=\"/usr/bin/maildock\" --minimized"));

        write_or_remove_desktop_entry(&desktop_path, None, false, false)?;
        assert!(!desktop_path.exists());
        assert!(!read_desktop_entry_enabled_at(&desktop_path)?);
        // Removing again when absent is idempotent
        write_or_remove_desktop_entry(&desktop_path, None, false, false)?;
        Ok(())
    }
}
