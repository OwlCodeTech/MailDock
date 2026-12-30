use crate::{show_and_focus_main_window, AppState};
use tauri::{
    menu::{Menu, MenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    AppHandle, Manager,
};

pub fn setup_tray(app: &AppHandle) -> tauri::Result<()> {
    let open = MenuItem::with_id(app, "open", "打开 MailDock", true, None::<&str>)?;
    let sync = MenuItem::with_id(app, "sync", "立即刷新全部", true, None::<&str>)?;
    let quit = MenuItem::with_id(app, "quit", "退出 MailDock", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&open, &sync, &quit])?;
    let mut tray = TrayIconBuilder::new()
        .tooltip("MailDock — 多邮箱验证码收信工具")
        .menu(&menu)
        .show_menu_on_left_click(cfg!(target_os = "linux"))
        .on_menu_event(|app, event| match event.id.as_ref() {
            "open" => show_and_focus_main_window(app),
            "sync" => {
                let app = app.clone();
                let manager = app.state::<AppState>().sync_manager.clone();
                tauri::async_runtime::spawn(async move {
                    let _ = manager.sync_all_accounts().await;
                });
            }
            "quit" => app.exit(0),
            _ => {}
        })
        .on_tray_icon_event(|tray, event| {
            if let TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            } = event
            {
                show_and_focus_main_window(tray.app_handle());
            }
        });
    if let Some(icon) = app.default_window_icon() {
        tray = tray.icon(icon.clone());
    }
    tray.build(app)?;
    Ok(())
}
