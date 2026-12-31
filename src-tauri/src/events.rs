use crate::popup::PopupManager;
use maildock_core::{
    db::Database,
    events::EventSink,
    models::{FolderKind, NewMailEvent, NewOtpEvent, SyncStatusEvent},
    push::{dispatch_push_notification, PushOtpPayload},
};
use std::sync::Arc;
use tauri::{AppHandle, Emitter};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_notification::NotificationExt;

pub struct TauriEventSink {
    pub app: AppHandle,
    pub db: Arc<Database>,
    pub popup: Arc<PopupManager>,
}
impl EventSink for TauriEventSink {
    fn on_sync_status(&self, event: &SyncStatusEvent) {
        let _ = self.app.emit("sync:status", event);
    }
    fn on_mail_updated(&self, id: &str, folder: FolderKind, new_count: u32) {
        let _ = self.app.emit(
            "mail:updated",
            serde_json::json!({"accountId":id,"folder":folder,"newCount":new_count}),
        );
    }
    fn on_new_otp(&self, event: &NewOtpEvent) {
        let app = &self.app;
        let settings = self.db.get_settings_view().unwrap_or_default();
        let mut otp = event.clone();
        // React uses messageId to open the local row. Push uses the RFC Message-ID.
        otp.message_id = Some(otp.local_message_id.clone());
        if settings.auto_copy_otp {
            otp.auto_copied = app.clipboard().write_text(&otp.otp_code).is_ok();
            if !otp.auto_copied {
                tracing::warn!("无法自动复制验证码");
            }
        }
        let _ = app.emit("otp:new", &otp);
        if settings.notify_on_otp {
            if let Err(popup_err) = self.popup.push_otp(app, otp.clone()) {
                tracing::warn!("无法显示验证码浮动弹窗，回退至系统通知: {popup_err}");
                let suffix = if otp.auto_copied {
                    "（已自动复制）"
                } else {
                    ""
                };
                if let Err(e) = app
                    .notification()
                    .builder()
                    .title(format!("新验证码 {}{suffix}", otp.otp_code))
                    .body(format!(
                        "[{}] {} — {}",
                        otp.account_label, otp.from_name, otp.subject
                    ))
                    .show()
                {
                    tracing::warn!("无法发送验证码通知: {e}");
                }
            }
        }

        if settings.push_relay_enabled {
            let db = self.db.clone();
            let payload = PushOtpPayload::from(event);
            tauri::async_runtime::spawn(async move {
                let result = async {
                    let config = db.get_push_runtime_config()?;
                    let proxy = db.get_proxy_config()?;
                    dispatch_push_notification(&config, &payload, Some(&proxy)).await
                }
                .await;
                if let Err(error) = result {
                    tracing::warn!("Push relay failed: {error}");
                }
            });
        }
    }
    fn on_new_mail(&self, event: &NewMailEvent) {
        let app = &self.app;
        let mut mail = event.clone();
        // Keep messageId aligned with localMessageId so React can open the local row either way.
        mail.message_id = Some(mail.local_message_id.clone());
        let _ = app.emit("mail:new", &mail);

        if let Err(popup_err) = self.popup.push_mail(app, mail) {
            tracing::warn!("无法显示新邮件浮动弹窗，回退至系统通知: {popup_err}");
            let sender_display = if event.from_name.trim().is_empty() {
                let email = event.from_email.trim();
                if email.is_empty() {
                    "新邮件"
                } else {
                    email
                }
            } else {
                event.from_name.trim()
            };
            let title = format!("{sender_display} · {}", event.account_label);
            let body = format_mail_notification_body(&event.subject, &event.snippet);
            if let Err(e) = app
                .notification()
                .builder()
                .title(title)
                .body(body)
                .show()
            {
                tracing::warn!("无法发送新邮件系统通知: {e}");
            }
        }
    }
}

fn format_mail_notification_body(subject: &str, snippet: &str) -> String {
    const MAX_CHARS: usize = 140;
    let subj = subject.trim();
    let subj = if subj.is_empty() { "(无主题)" } else { subj };
    let clean_snippet: String = snippet.split_whitespace().collect::<Vec<_>>().join(" ");
    let combined = if clean_snippet.is_empty() {
        subj.to_string()
    } else {
        format!("{subj}\n{clean_snippet}")
    };
    if combined.chars().count() <= MAX_CHARS {
        combined
    } else {
        let mut truncated: String = combined.chars().take(MAX_CHARS - 1).collect();
        truncated.push('…');
        truncated
    }
}

#[cfg(test)]
mod tests {
    use super::format_mail_notification_body;

    #[test]
    fn formats_and_truncates_mail_notification_body_safely() {
        assert_eq!(format_mail_notification_body("", ""), "(无主题)");
        assert_eq!(
            format_mail_notification_body("  订单已发货  ", "  您的包裹\n  已在途中 "),
            "订单已发货\n您的包裹 已在途中"
        );
        let long_snippet = "你好世界".repeat(50);
        let body = format_mail_notification_body("重要通知", &long_snippet);
        assert_eq!(body.chars().count(), 140);
        assert!(body.ends_with('…'));
    }
}
