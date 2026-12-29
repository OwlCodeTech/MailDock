pub mod commands;
pub mod crypto;
pub mod db;
pub mod error;
pub mod mail;
pub mod models;
pub mod sync;
pub mod tray;

pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_clipboard_manager::init())
        .run(tauri::generate_context!())
        .expect("error while running MailDock");
}
