use maildock_core::{
    db::Database,
    events::EventSink,
    models::{FolderKind, NewOtpEvent, SyncStatusEvent},
    push::{dispatch_push_notification, PushOtpPayload},
};
use std::sync::Arc;
use tauri::{AppHandle, Emitter};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_notification::NotificationExt;

pub struct TauriEventSink {
    pub app: AppHandle,
    pub db: Arc<Database>,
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
}
