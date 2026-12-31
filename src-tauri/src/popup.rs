use chrono::Utc;
use maildock_core::{
    error::{AppError, AppResult},
    models::{NewMailEvent, NewOtpEvent},
};
use serde::{Deserialize, Serialize};
use std::sync::Mutex;
use tauri::{AppHandle, Emitter, Manager, WebviewUrl, WebviewWindow, WebviewWindowBuilder};
use uuid::Uuid;

pub const POPUP_WINDOW_LABEL: &str = "notify-popup";
pub const POPUP_EVENT_QUEUE_UPDATED: &str = "popup:queue-updated";
pub const POPUP_LOGICAL_WIDTH: f64 = 364.0;
pub const POPUP_INITIAL_LOGICAL_HEIGHT: f64 = 190.0;
pub const POPUP_MIN_LOGICAL_HEIGHT: f64 = 96.0;
pub const POPUP_MAX_LOGICAL_HEIGHT: f64 = 540.0;
pub const POPUP_MARGIN_LOGICAL: f64 = 16.0;
pub const POPUP_MAX_ITEMS: usize = 3;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum PopupItem {
    Otp {
        id: String,
        otp: NewOtpEvent,
        created_at_ms: i64,
    },
    Mail {
        id: String,
        mail: NewMailEvent,
        created_at_ms: i64,
    },
}

impl PopupItem {
    pub fn id(&self) -> &str {
        match self {
            Self::Otp { id, .. } | Self::Mail { id, .. } => id,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PhysicalRect {
    pub x: i32,
    pub y: i32,
    pub width: u32,
    pub height: u32,
}

#[derive(Debug)]
struct PopupStateInner {
    queue: Vec<PopupItem>,
    logical_height: f64,
}

impl Default for PopupStateInner {
    fn default() -> Self {
        Self {
            queue: Vec::new(),
            logical_height: POPUP_INITIAL_LOGICAL_HEIGHT,
        }
    }
}

#[derive(Debug, Default)]
pub struct PopupManager {
    inner: Mutex<PopupStateInner>,
}

pub fn clamp_logical_height(height: f64) -> f64 {
    if !height.is_finite() {
        return POPUP_INITIAL_LOGICAL_HEIGHT;
    }
    height.clamp(POPUP_MIN_LOGICAL_HEIGHT, POPUP_MAX_LOGICAL_HEIGHT)
}

/// Computes the physical pixel rectangle anchored flush to the bottom-right corner
/// of a monitor's usable work area (above the taskbar) with a logical margin.
#[allow(clippy::too_many_arguments)]
pub fn compute_bottom_right_position(
    work_x: i32,
    work_y: i32,
    work_w: u32,
    work_h: u32,
    scale_factor: f64,
    logical_w: f64,
    logical_h: f64,
    margin_logical: f64,
) -> PhysicalRect {
    let scale = if scale_factor.is_finite() && scale_factor > 0.0 {
        scale_factor
    } else {
        1.0
    };
    let phys_w = (logical_w.max(1.0) * scale).round().max(1.0) as u32;
    let phys_h = (logical_h.max(1.0) * scale).round().max(1.0) as u32;
    let margin = (margin_logical.max(0.0) * scale).round() as i32;

    let min_x = work_x;
    let min_y = work_y;
    let max_x = work_x
        .saturating_add(work_w as i32)
        .saturating_sub(phys_w as i32);
    let max_y = work_y
        .saturating_add(work_h as i32)
        .saturating_sub(phys_h as i32);

    let desired_x = max_x.saturating_sub(margin);
    let desired_y = max_y.saturating_sub(margin);

    let x = desired_x.clamp(min_x, max_x.max(min_x));
    let y = desired_y.clamp(min_y, max_y.max(min_y));

    PhysicalRect {
        x,
        y,
        width: phys_w,
        height: phys_h,
    }
}

fn enqueue_item(queue: &mut Vec<PopupItem>, item: PopupItem) {
    queue.push(item);
    if queue.len() > POPUP_MAX_ITEMS {
        let overflow = queue.len() - POPUP_MAX_ITEMS;
        queue.drain(0..overflow);
    }
}

fn remove_item_by_id(queue: &mut Vec<PopupItem>, id: &str) -> bool {
    let before = queue.len();
    queue.retain(|item| item.id() != id);
    queue.len() != before
}

impl PopupManager {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn snapshot(&self) -> Vec<PopupItem> {
        self.inner
            .lock()
            .map(|guard| guard.queue.clone())
            .unwrap_or_default()
    }

    pub fn push_otp(&self, app: &AppHandle, otp: NewOtpEvent) -> AppResult<()> {
        let item = PopupItem::Otp {
            id: Uuid::new_v4().to_string(),
            otp,
            created_at_ms: Utc::now().timestamp_millis(),
        };
        self.push_item(app, item)
    }

    pub fn push_mail(&self, app: &AppHandle, mail: NewMailEvent) -> AppResult<()> {
        let item = PopupItem::Mail {
            id: Uuid::new_v4().to_string(),
            mail,
            created_at_ms: Utc::now().timestamp_millis(),
        };
        self.push_item(app, item)
    }

    fn push_item(&self, app: &AppHandle, item: PopupItem) -> AppResult<()> {
        let item_id = item.id().to_owned();
        let (snapshot, logical_height) = {
            let mut guard = self
                .inner
                .lock()
                .map_err(|_| AppError::Internal("通知弹窗队列锁已损坏".into()))?;
            enqueue_item(&mut guard.queue, item);
            (guard.queue.clone(), guard.logical_height)
        };

        let window = match ensure_popup_window(app) {
            Ok(win) => win,
            Err(err) => {
                if let Ok(mut guard) = self.inner.lock() {
                    remove_item_by_id(&mut guard.queue, &item_id);
                }
                return Err(err);
            }
        };

        let _ = app.emit_to(POPUP_WINDOW_LABEL, POPUP_EVENT_QUEUE_UPDATED, &snapshot);

        if let Err(err) = anchor_and_show_without_focus(&window, logical_height, true) {
            if let Ok(mut guard) = self.inner.lock() {
                remove_item_by_id(&mut guard.queue, &item_id);
            }
            return Err(err);
        }

        Ok(())
    }

    pub fn dismiss(&self, app: &AppHandle, id: &str) {
        let remaining = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            remove_item_by_id(&mut guard.queue, id);
            if guard.queue.is_empty() {
                guard.logical_height = POPUP_INITIAL_LOGICAL_HEIGHT;
            }
            guard.queue.clone()
        };

        let _ = app.emit_to(POPUP_WINDOW_LABEL, POPUP_EVENT_QUEUE_UPDATED, &remaining);
        if remaining.is_empty() {
            if let Some(window) = app.get_webview_window(POPUP_WINDOW_LABEL) {
                let _ = window.hide();
            }
        }
    }

    pub fn clear(&self, app: &AppHandle) {
        if let Ok(mut guard) = self.inner.lock() {
            guard.queue.clear();
            guard.logical_height = POPUP_INITIAL_LOGICAL_HEIGHT;
        }
        let empty: Vec<PopupItem> = Vec::new();
        let _ = app.emit_to(POPUP_WINDOW_LABEL, POPUP_EVENT_QUEUE_UPDATED, &empty);
        if let Some(window) = app.get_webview_window(POPUP_WINDOW_LABEL) {
            let _ = window.hide();
        }
    }

    pub fn resize_and_anchor(&self, app: &AppHandle, logical_height: f64) -> AppResult<()> {
        let clamped = clamp_logical_height(logical_height);
        let has_items = {
            let mut guard = self
                .inner
                .lock()
                .map_err(|_| AppError::Internal("通知弹窗队列锁已损坏".into()))?;
            if guard.queue.is_empty() {
                return Ok(());
            }
            guard.logical_height = clamped;
            true
        };

        if !has_items {
            return Ok(());
        }

        if let Some(window) = app.get_webview_window(POPUP_WINDOW_LABEL) {
            anchor_and_show_without_focus(&window, clamped, true)?;
        }
        Ok(())
    }
}

fn ensure_popup_window(app: &AppHandle) -> AppResult<WebviewWindow> {
    if let Some(existing) = app.get_webview_window(POPUP_WINDOW_LABEL) {
        return Ok(existing);
    }

    WebviewWindowBuilder::new(
        app,
        POPUP_WINDOW_LABEL,
        WebviewUrl::App("index.html?view=notify-popup".into()),
    )
    .title("MailDock 通知")
    .decorations(false)
    .transparent(true)
    .always_on_top(true)
    .skip_taskbar(true)
    .focused(false)
    .resizable(false)
    .shadow(false)
    .visible(false)
    .inner_size(POPUP_LOGICAL_WIDTH, POPUP_INITIAL_LOGICAL_HEIGHT)
    .build()
    .map_err(|e| AppError::Internal(format!("无法创建桌面通知弹窗: {e}")))
}

fn compute_window_target_rect(window: &WebviewWindow, logical_height: f64) -> Option<PhysicalRect> {
    let monitor = window
        .primary_monitor()
        .ok()
        .flatten()
        .or_else(|| window.current_monitor().ok().flatten())?;
    let work = monitor.work_area();
    let scale = monitor.scale_factor();
    Some(compute_bottom_right_position(
        work.position.x,
        work.position.y,
        work.size.width,
        work.size.height,
        scale,
        POPUP_LOGICAL_WIDTH,
        logical_height,
        POPUP_MARGIN_LOGICAL,
    ))
}

fn anchor_and_show_without_focus(
    window: &WebviewWindow,
    logical_height: f64,
    ensure_visible: bool,
) -> AppResult<()> {
    let clamped_h = clamp_logical_height(logical_height);
    let target_rect = compute_window_target_rect(window, clamped_h);

    #[cfg(windows)]
    {
        let rect = target_rect.unwrap_or_else(|| {
            compute_bottom_right_position(
                0,
                0,
                1920,
                1040,
                1.0,
                POPUP_LOGICAL_WIDTH,
                clamped_h,
                POPUP_MARGIN_LOGICAL,
            )
        });
        show_without_focus_windows(window, rect, ensure_visible)
    }

    #[cfg(not(windows))]
    {
        if let Some(rect) = target_rect {
            let _ = window.set_size(tauri::PhysicalSize::new(rect.width, rect.height));
            let _ = window.set_position(tauri::PhysicalPosition::new(rect.x, rect.y));
        } else {
            let _ = window.set_size(tauri::LogicalSize::new(POPUP_LOGICAL_WIDTH, clamped_h));
        }
        if ensure_visible {
            window
                .show()
                .map_err(|e| AppError::Internal(format!("无法显示通知弹窗: {e}")))?;
        }
        Ok(())
    }
}

#[cfg(windows)]
fn show_without_focus_windows(
    window: &WebviewWindow,
    rect: PhysicalRect,
    ensure_visible: bool,
) -> AppResult<()> {
    use windows_sys::Win32::Foundation::HWND;
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        SetWindowPos, ShowWindow, HWND_TOPMOST, SWP_NOACTIVATE, SWP_NOOWNERZORDER, SWP_SHOWWINDOW,
        SW_SHOWNOACTIVATE,
    };

    let hwnd = window
        .hwnd()
        .map_err(|e| AppError::Internal(format!("无法获取通知弹窗句柄: {e}")))?;
    let raw_hwnd = hwnd.0 as HWND;
    let flags = SWP_NOACTIVATE
        | SWP_NOOWNERZORDER
        | if ensure_visible { SWP_SHOWWINDOW } else { 0 };

    // SAFETY: `raw_hwnd` is a valid Win32 HWND owned by Tauri for the live WebviewWindow.
    // `ShowWindow(..., SW_SHOWNOACTIVATE)` and `SetWindowPos(..., SWP_NOACTIVATE)` display and
    // anchor the topmost notification popup without stealing foreground keyboard focus.
    unsafe {
        if ensure_visible {
            ShowWindow(raw_hwnd, SW_SHOWNOACTIVATE);
        }
        let ok = SetWindowPos(
            raw_hwnd,
            HWND_TOPMOST,
            rect.x,
            rect.y,
            rect.width as i32,
            rect.height as i32,
            flags,
        );
        if ok == 0 {
            return Err(AppError::Internal("设置桌面通知弹窗位置失败".into()));
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use maildock_core::models::MailCategory;

    fn sample_otp(id: &str, code: &str) -> PopupItem {
        PopupItem::Otp {
            id: id.to_owned(),
            otp: NewOtpEvent {
                auto_copied: false,
                local_message_id: format!("msg-{id}"),
                message_id: Some(format!("msg-{id}")),
                uid_validity: 1,
                uid: 10,
                account_id: "acc-1".into(),
                account_label: "Work".into(),
                account_color: "#225cc7".into(),
                from_name: "GitHub".into(),
                subject: "Verification code".into(),
                otp_code: code.into(),
                date_ts: 1_700_000_000,
            },
            created_at_ms: 1_700_000_000_000,
        }
    }

    fn sample_mail(id: &str) -> PopupItem {
        PopupItem::Mail {
            id: id.to_owned(),
            mail: NewMailEvent {
                local_message_id: format!("mail-{id}"),
                message_id: Some(format!("mail-{id}")),
                uid_validity: 1,
                uid: 20,
                account_id: "acc-1".into(),
                account_label: "Work".into(),
                account_color: "#225cc7".into(),
                from_name: "Alice".into(),
                from_email: "alice@example.com".into(),
                subject: "Quarterly Review".into(),
                snippet: "Please review the notes.".into(),
                date_ts: 1_700_000_001,
                category: MailCategory::General,
            },
            created_at_ms: 1_700_000_001_000,
        }
    }

    #[test]
    fn queue_caps_at_three_newest_and_dismisses_cleanly() {
        let mut queue = Vec::new();
        enqueue_item(&mut queue, sample_otp("1", "111111"));
        enqueue_item(&mut queue, sample_mail("2"));
        enqueue_item(&mut queue, sample_otp("3", "333333"));
        enqueue_item(&mut queue, sample_mail("4"));

        let ids: Vec<&str> = queue.iter().map(PopupItem::id).collect();
        assert_eq!(ids, vec!["2", "3", "4"]);

        assert!(remove_item_by_id(&mut queue, "3"));
        assert!(!remove_item_by_id(&mut queue, "nonexistent"));
        let remaining: Vec<&str> = queue.iter().map(PopupItem::id).collect();
        assert_eq!(remaining, vec!["2", "4"]);
    }

    #[test]
    fn popup_item_serializes_with_camel_case_kind_and_fields() {
        let otp_json = serde_json::to_value(sample_otp("p1", "654321")).unwrap();
        assert_eq!(otp_json["kind"], "otp");
        assert_eq!(otp_json["id"], "p1");
        assert_eq!(otp_json["createdAtMs"], 1_700_000_000_000_i64);
        assert_eq!(otp_json["otp"]["otpCode"], "654321");

        let mail_json = serde_json::to_value(sample_mail("p2")).unwrap();
        assert_eq!(mail_json["kind"], "mail");
        assert_eq!(mail_json["id"], "p2");
        assert_eq!(mail_json["createdAtMs"], 1_700_000_001_000_i64);
        assert_eq!(mail_json["mail"]["fromEmail"], "alice@example.com");
    }

    #[test]
    fn bottom_right_position_handles_100_125_and_150_percent_dpi() {
        // 100% DPI on 1920x1080 with 40px bottom taskbar (work area 1920x1040)
        let r100 = compute_bottom_right_position(0, 0, 1920, 1040, 1.0, 364.0, 190.0, 16.0);
        assert_eq!(
            r100,
            PhysicalRect {
                x: 1540,
                y: 834,
                width: 364,
                height: 190,
            }
        );

        // 125% DPI on 1920x1080 with 50px bottom taskbar (work area 1920x1030)
        // 364 * 1.25 = 455, 190 * 1.25 = 237.5 -> 238, margin 16 * 1.25 = 20
        let r125 = compute_bottom_right_position(0, 0, 1920, 1030, 1.25, 364.0, 190.0, 16.0);
        assert_eq!(
            r125,
            PhysicalRect {
                x: 1445,
                y: 772,
                width: 455,
                height: 238,
            }
        );

        // 150% DPI on 2560x1440 with 60px bottom taskbar and non-zero monitor origin (work area at x=1920, y=0)
        // 364 * 1.5 = 546, 190 * 1.5 = 285, margin 16 * 1.5 = 24
        let r150 = compute_bottom_right_position(1920, 0, 2560, 1380, 1.5, 364.0, 190.0, 16.0);
        assert_eq!(
            r150,
            PhysicalRect {
                x: 3910,
                y: 1071,
                width: 546,
                height: 285,
            }
        );
    }

    #[test]
    fn height_clamp_and_tiny_work_area_stay_in_bounds() {
        assert_eq!(clamp_logical_height(20.0), POPUP_MIN_LOGICAL_HEIGHT);
        assert_eq!(clamp_logical_height(900.0), POPUP_MAX_LOGICAL_HEIGHT);
        assert_eq!(clamp_logical_height(f64::NAN), POPUP_INITIAL_LOGICAL_HEIGHT);

        let tiny = compute_bottom_right_position(100, 50, 300, 150, 1.0, 364.0, 190.0, 16.0);
        assert_eq!(tiny.x, 100);
        assert_eq!(tiny.y, 50);
    }
}
