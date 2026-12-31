pub mod autostart;
pub mod commands;
pub mod crypto;
mod events;
pub mod popup;
pub mod tray;
use maildock_core::{
    db::Database,
    mail::oauth_outlook::PendingOAuthStore,
    sync::{SyncEngine, SyncPolicy},
};
pub use maildock_core::{error, models, service::MailService as AppState};
use serde::Serialize;
use std::sync::Arc;
use tauri::Manager;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PlatformInfo {
    pub os: String,
    pub vault_backend: crypto::VaultBackend,
    pub autostart_supported: bool,
    pub tray_available: bool,
}

fn current_os_name() -> &'static str {
    if cfg!(windows) {
        "windows"
    } else if cfg!(target_os = "linux") {
        "linux"
    } else if cfg!(target_os = "macos") {
        "macos"
    } else {
        std::env::consts::OS
    }
}

pub fn show_and_focus_main_window(app: &tauri::AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
        #[cfg(windows)]
        if !window.is_focused().unwrap_or(false) && !window.is_always_on_top().unwrap_or(false) {
            let _ = window.set_always_on_top(true);
            let _ = window.set_always_on_top(false);
            let _ = window.set_focus();
        }
    }
}

pub fn run() {
    let builder = tauri::Builder::default();
    #[cfg(not(any(target_os = "android", target_os = "ios")))]
    let builder = builder.plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
        show_and_focus_main_window(app);
    }));

    builder
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_clipboard_manager::init())
        .setup(|app| {
            let dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&dir)?;
            let (vault, vault_backend) = crypto::platform_vault(&dir)?;
            let db = Arc::new(Database::open(&dir.join("maildock.db"), vault)?);
            #[cfg(any(windows, target_os = "linux"))]
            match autostart::read_autostart() {
                Ok(enabled) if db.get_settings_view()?.launch_on_startup != enabled => {
                    db.update_settings(&models::UpdateSettingsInput {
                        launch_on_startup: Some(enabled),
                        ..Default::default()
                    })?;
                }
                Err(e) => tracing::warn!("无法读取启动项，保留本地设置: {e}"),
                _ => {}
            }
            let popup_manager = Arc::new(popup::PopupManager::new());
            app.manage(popup_manager.clone());
            let sync_manager = Arc::new(SyncEngine::new(
                db.clone(),
                Arc::new(events::TauriEventSink {
                    app: app.handle().clone(),
                    db: db.clone(),
                    popup: popup_manager,
                }),
                SyncPolicy::desktop(),
            ));
            app.manage(AppState {
                db,
                oauth_store: Arc::new(PendingOAuthStore::default()),
                sync_manager: sync_manager.clone(),
            });
            #[cfg(target_os = "linux")]
            let tray_available = match tray::setup_tray(app.handle()) {
                Ok(()) => true,
                Err(e) => {
                    tracing::warn!("系统托盘不可用，已降级为普通窗口模式: {e}");
                    false
                }
            };
            #[cfg(not(target_os = "linux"))]
            let tray_available = {
                tray::setup_tray(app.handle())?;
                true
            };
            app.manage(PlatformInfo {
                os: current_os_name().to_string(),
                vault_backend,
                autostart_supported: cfg!(any(windows, target_os = "linux")),
                tray_available,
            });
            if tray_available && std::env::args().any(|arg| arg == "--minimized") {
                if let Some(window) = app.get_webview_window("main") {
                    let _ = window.hide();
                }
            }
            tauri::async_runtime::spawn(sync_manager.polling_loop());
            Ok(())
        })
        .on_window_event(|window, event| {
            if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                if window.label() == popup::POPUP_WINDOW_LABEL {
                    api.prevent_close();
                    window
                        .state::<Arc<popup::PopupManager>>()
                        .clear(window.app_handle());
                    return;
                }
                if window.label() == "main" {
                    let should_hide_to_tray = window.state::<PlatformInfo>().tray_available
                        && window
                            .state::<AppState>()
                            .db
                            .get_settings_view()
                            .is_ok_and(|s| s.close_to_tray);
                    if should_hide_to_tray {
                        api.prevent_close();
                        let _ = window.hide();
                    } else {
                        if let Some(popup_win) =
                            window.app_handle().get_webview_window(popup::POPUP_WINDOW_LABEL)
                        {
                            let _ = popup_win.destroy();
                        }
                        window.app_handle().exit(0);
                    }
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            commands::get_platform_info,
            commands::list_accounts,
            commands::create_account,
            commands::update_account,
            commands::delete_account,
            commands::test_connection,
            commands::start_outlook_oauth,
            commands::list_messages,
            commands::get_message_detail,
            commands::mark_message_read,
            commands::mark_message_starred,
            commands::send_mail,
            commands::delete_message,
            commands::restore_message,
            commands::empty_trash,
            commands::mark_all_read,
            commands::sync_folder_now,
            commands::sync_provider_group_now,
            commands::get_folder_counts,
            commands::open_external_url,
            commands::sync_account_now,
            commands::sync_all_now,
            commands::get_settings,
            commands::update_settings,
            commands::popup_get_queue,
            commands::popup_dismiss,
            commands::popup_resize,
            commands::popup_open_message,
            commands::popup_mark_read,
            commands::popup_mute_sender,
            commands::copy_to_clipboard,
            commands::export_encrypted_config,
            commands::import_encrypted_config,
            commands::get_or_create_push_e2ee_key,
            commands::regenerate_push_e2ee_key,
            commands::test_push_relay,
            commands::list_vault_entries,
            commands::create_vault_entry,
            commands::update_vault_entry,
            commands::delete_vault_entry,
            commands::list_attachments,
            commands::get_attachment_cache_stats,
            commands::download_attachment,
            commands::delete_local_attachment_file,
            commands::clear_local_attachment_cache,
            commands::open_local_attachment,
            commands::reveal_local_attachment,
        ])
        .run(tauri::generate_context!())
        .expect("error while running MailDock");
}
