pub mod autostart;
pub mod commands;
pub mod crypto;
pub mod db;
pub mod error;
pub mod mail;
pub mod models;
pub mod sync;
pub mod tray;

use crate::{db::Database, mail::oauth_outlook::PendingOAuthStore, sync::scheduler::SyncManager};
use std::sync::Arc;
use tauri::Manager;

pub struct AppState {
    pub db: Arc<Database>,
    pub oauth_store: Arc<PendingOAuthStore>,
    pub sync_manager: Arc<SyncManager>,
}

pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_clipboard_manager::init())
        .setup(|app| {
            if std::env::args().any(|arg| arg == "--minimized") {
                if let Some(window) = app.get_webview_window("main") {
                    let _ = window.hide();
                }
            }
            let dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&dir)?;
            let db = Arc::new(Database::open(&dir.join("maildock.db"))?);
            #[cfg(windows)]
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
            let sync_manager = Arc::new(SyncManager::new(db.clone()));
            app.manage(AppState {
                db,
                oauth_store: Arc::new(PendingOAuthStore::default()),
                sync_manager: sync_manager.clone(),
            });
            tray::setup_tray(app.handle())?;
            sync_manager.start_polling_loop(app.handle().clone());
            Ok(())
        })
        .on_window_event(|window, event| {
            if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                if window.label() == "main"
                    && window
                        .state::<AppState>()
                        .db
                        .get_settings_view()
                        .is_ok_and(|s| s.close_to_tray)
                {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            commands::list_accounts,
            commands::create_account,
            commands::update_account,
            commands::delete_account,
            commands::test_connection,
            commands::start_outlook_oauth,
            commands::list_messages,
            commands::get_message_detail,
            commands::mark_message_read,
            commands::mark_all_read,
            commands::sync_folder_now,
            commands::sync_provider_group_now,
            commands::get_folder_counts,
            commands::open_external_url,
            commands::sync_account_now,
            commands::sync_all_now,
            commands::get_settings,
            commands::update_settings,
            commands::copy_to_clipboard,
        ])
        .run(tauri::generate_context!())
        .expect("error while running MailDock");
}
