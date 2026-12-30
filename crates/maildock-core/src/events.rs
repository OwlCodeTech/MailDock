use crate::models::{FolderKind, NewMailEvent, NewOtpEvent, SyncStatusEvent};

pub trait EventSink: Send + Sync {
    fn on_sync_status(&self, event: &SyncStatusEvent);
    fn on_mail_updated(&self, account_id: &str, folder: FolderKind, new_count: u32);
    fn on_new_otp(&self, event: &NewOtpEvent);
    fn on_new_mail(&self, event: &NewMailEvent);
}
pub struct NoopEventSink;
impl EventSink for NoopEventSink {
    fn on_sync_status(&self, _: &SyncStatusEvent) {}
    fn on_mail_updated(&self, _: &str, _: FolderKind, _: u32) {}
    fn on_new_otp(&self, _: &NewOtpEvent) {}
    fn on_new_mail(&self, _: &NewMailEvent) {}
}
