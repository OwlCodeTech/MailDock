use crate::{
    autostart,
    popup::{PopupItem, PopupManager},
    AppState, PlatformInfo,
};
use chrono::Utc;
use maildock_core::{
    error::{AppError, AppResult},
    mail::{
        oauth_outlook::{run_outlook_pkce_flow, DEFAULT_TENANT},
        otp::parse_https_url,
    },
    models::*,
    push::{dispatch_push_notification, PushOtpPayload},
    service,
    transfer::*,
};
use std::path::{Path, PathBuf};
use std::sync::Arc;
use tauri::{AppHandle, Emitter, Manager, State};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_opener::OpenerExt;
use uuid::Uuid;

fn attachments_root_dir(app: &AppHandle) -> AppResult<PathBuf> {
    Ok(app
        .path()
        .app_data_dir()
        .map_err(|e| AppError::Internal(format!("无法获取应用数据目录: {e}")))?
        .join("attachments"))
}

fn verify_attachment_path_within_root(root_dir: &Path, raw_path: &str) -> AppResult<String> {
    let canonical_root = std::fs::canonicalize(root_dir)
        .map_err(|_| AppError::NotFound("附件缓存目录不存在".into()))?;
    let canonical_file = std::fs::canonicalize(raw_path)
        .map_err(|_| AppError::NotFound("本地附件文件不存在或已被移除".into()))?;
    if !canonical_file.is_file()
        || canonical_file == canonical_root
        || !canonical_file.starts_with(&canonical_root)
    {
        return Err(AppError::Validation("附件路径无效或超出允许范围".into()));
    }
    let path_str = canonical_file
        .to_str()
        .ok_or_else(|| AppError::Validation("本地附件路径编码无效".into()))?;
    #[cfg(windows)]
    let path_str = if !path_str.starts_with(r"\\?\UNC\") {
        path_str.strip_prefix(r"\\?\").unwrap_or(path_str)
    } else {
        path_str
    };
    Ok(path_str.to_owned())
}

fn resolve_verified_local_attachment(
    app: &AppHandle,
    state: &AppState,
    attachment_id: &str,
) -> AppResult<String> {
    let record = state
        .db
        .get_attachment_record(attachment_id)?
        .ok_or_else(|| AppError::NotFound("附件不存在".into()))?;
    let raw_path = record
        .summary
        .local_path
        .as_deref()
        .ok_or_else(|| AppError::Validation("附件尚未下载到本地".into()))?;
    let root_dir = attachments_root_dir(app)?;
    verify_attachment_path_within_root(&root_dir, raw_path)
}

#[tauri::command]
pub fn get_platform_info(info: State<'_, PlatformInfo>) -> PlatformInfo {
    info.inner().clone()
}

#[tauri::command]
pub fn list_accounts(state: State<'_, AppState>) -> AppResult<Vec<AccountSummary>> {
    state.db.list_account_summaries()
}

#[tauri::command]
pub fn create_account(
    state: State<'_, AppState>,
    input: CreateAccountInput,
) -> AppResult<AccountSummary> {
    let created = service::create_account(&state, input)?;
    let account_id = created.id.clone();
    let manager = state.sync_manager.clone();
    tauri::async_runtime::spawn(async move {
        let _ = manager.sync_account(&account_id, true).await;
    });
    Ok(created)
}

#[tauri::command]
pub async fn update_account(
    state: State<'_, AppState>,
    input: UpdateAccountInput,
) -> AppResult<AccountSummary> {
    service::update_account(&state, input).await
}

#[tauri::command]
pub async fn delete_account(state: State<'_, AppState>, account_id: String) -> AppResult<()> {
    service::delete_account(&state, account_id).await
}

#[tauri::command]
pub async fn test_connection(
    state: State<'_, AppState>,
    input: TestConnectionInput,
) -> AppResult<TestConnectionResult> {
    service::test_connection(&state, input).await
}

#[tauri::command]
pub async fn start_outlook_oauth(
    app: AppHandle,
    state: State<'_, AppState>,
    client_id: String,
    tenant: Option<String>,
    use_proxy: bool,
) -> AppResult<OAuthStartResult> {
    let proxy = state.sync_manager.proxy(use_proxy)?;
    let (secret, email_hint) = run_outlook_pkce_flow(
        client_id.trim(),
        tenant.as_deref().unwrap_or(DEFAULT_TENANT),
        proxy.as_ref(),
        |url| {
            app.opener()
                .open_url(url, None::<&str>)
                .map_err(|_| AppError::OAuth("无法启动系统浏览器".into()))
        },
    )
    .await?;
    let AccountSecret::OAuth2 { expires_at, .. } = secret else {
        return Err(AppError::OAuth("授权结果无效".into()));
    };
    let session_id = state.oauth_store.insert(secret);
    Ok(OAuthStartResult {
        session_id,
        email_hint,
        expires_at,
    })
}

#[tauri::command]
pub fn list_messages(
    state: State<'_, AppState>,
    filter: MessageFilter,
) -> AppResult<Vec<MessageSummary>> {
    state.db.list_messages(&filter)
}

#[tauri::command]
pub fn get_message_detail(
    state: State<'_, AppState>,
    message_id: String,
    load_remote_images: bool,
    dark_mode: Option<bool>,
) -> AppResult<MessageDetail> {
    service::get_message_detail(&state, message_id, load_remote_images, dark_mode)
}

#[tauri::command]
pub fn mark_message_read(
    state: State<'_, AppState>,
    message_id: String,
    is_read: bool,
) -> AppResult<()> {
    state.db.mark_message_read(&message_id, is_read)
}

#[tauri::command]
pub fn mark_message_starred(
    state: State<'_, AppState>,
    message_id: String,
    is_starred: bool,
) -> AppResult<()> {
    state.db.mark_message_starred(&message_id, is_starred)
}

#[tauri::command]
pub async fn send_mail(
    state: State<'_, AppState>,
    input: SendMailInput,
) -> AppResult<SendMailResult> {
    service::send_mail(&state, input).await
}

#[tauri::command]
pub async fn delete_message(
    state: State<'_, AppState>,
    message_id: String,
) -> AppResult<DeleteMessageResult> {
    service::delete_message(&state, message_id).await
}

#[tauri::command]
pub async fn restore_message(
    state: State<'_, AppState>,
    message_id: String,
) -> AppResult<RestoreMessageResult> {
    service::restore_message(&state, message_id).await
}

#[tauri::command]
pub async fn empty_trash(
    state: State<'_, AppState>,
    account_id: Option<String>,
    providers: Option<Vec<ProviderKind>>,
) -> AppResult<EmptyTrashResult> {
    service::empty_trash(&state, account_id, providers).await
}

#[tauri::command]
pub fn mark_all_read(
    state: State<'_, AppState>,
    account_id: Option<String>,
    providers: Option<Vec<ProviderKind>>,
    folder: Option<FolderKind>,
) -> AppResult<()> {
    state
        .db
        .mark_all_read_scoped(account_id.as_deref(), providers.as_deref(), folder)
}

#[tauri::command]
pub fn get_folder_counts(
    state: State<'_, AppState>,
    account_id: Option<String>,
    providers: Option<Vec<ProviderKind>>,
) -> AppResult<FolderCounts> {
    state
        .db
        .get_folder_counts(account_id.as_deref(), providers.as_deref())
}

#[tauri::command]
pub async fn sync_folder_now(
    state: State<'_, AppState>,
    folder: FolderKind,
    account_id: Option<String>,
    providers: Option<Vec<ProviderKind>>,
) -> AppResult<Vec<SyncStatusEvent>> {
    Ok(state
        .sync_manager
        .sync_folder_for_scope(folder, account_id.as_deref(), providers.as_deref())
        .await?
        .statuses)
}

#[tauri::command]
pub async fn sync_provider_group_now(
    state: State<'_, AppState>,
    providers: Vec<ProviderKind>,
    folder: Option<FolderKind>,
) -> AppResult<Vec<SyncStatusEvent>> {
    sync_folder_now(state, folder.unwrap_or_default(), None, Some(providers)).await
}

#[tauri::command]
pub fn open_external_url(app: AppHandle, url: String) -> AppResult<()> {
    let parsed = parse_https_url(&url)
        .ok_or_else(|| AppError::Validation("请输入有效的 HTTPS 链接".into()))?;
    app.opener()
        .open_url(parsed.as_str(), None::<&str>)
        .map_err(|_| AppError::Internal("无法启动系统浏览器".into()))
}

#[tauri::command]
pub async fn sync_account_now(
    state: State<'_, AppState>,
    account_id: String,
) -> AppResult<SyncStatusEvent> {
    state
        .sync_manager
        .sync_account(&account_id, false)
        .await
        .map(|o| o.status)
}

#[tauri::command]
pub async fn sync_all_now(state: State<'_, AppState>) -> AppResult<Vec<SyncStatusEvent>> {
    Ok(state.sync_manager.sync_all_accounts().await?.statuses)
}

#[tauri::command]
pub fn get_settings(state: State<'_, AppState>) -> AppResult<AppSettingsView> {
    state.db.get_settings_view()
}

#[tauri::command]
pub fn update_settings(
    app: AppHandle,
    state: State<'_, AppState>,
    input: UpdateSettingsInput,
) -> AppResult<AppSettingsView> {
    let settings = state.db.update_settings_with(&input, |settings| {
        if input.launch_on_startup.is_some() || input.start_minimized.is_some() {
            autostart::set_autostart(settings.launch_on_startup, settings.start_minimized)?;
        }
        Ok(())
    })?;
    state.sync_manager.notify_settings_changed();
    let _ = app.emit("settings:updated", &settings);
    Ok(settings)
}

#[tauri::command]
pub fn popup_get_queue(popup: State<'_, Arc<PopupManager>>) -> Vec<PopupItem> {
    popup.snapshot()
}

#[tauri::command]
pub fn popup_dismiss(app: AppHandle, popup: State<'_, Arc<PopupManager>>, id: String) {
    popup.dismiss(&app, &id);
}

#[tauri::command]
pub fn popup_resize(
    app: AppHandle,
    popup: State<'_, Arc<PopupManager>>,
    height: f64,
) -> AppResult<()> {
    popup.resize_and_anchor(&app, height)
}

#[tauri::command]
pub fn popup_open_message(
    app: AppHandle,
    popup: State<'_, Arc<PopupManager>>,
    popup_id: String,
    message_id: String,
) {
    popup.dismiss(&app, &popup_id);
    crate::show_and_focus_main_window(&app);
    let _ = app.emit_to(
        "main",
        "mail:focus-message",
        serde_json::json!({ "messageId": message_id }),
    );
}

#[tauri::command]
pub fn popup_mark_read(
    app: AppHandle,
    state: State<'_, AppState>,
    popup: State<'_, Arc<PopupManager>>,
    popup_id: String,
    message_id: String,
) -> AppResult<()> {
    state.db.mark_message_read(&message_id, true)?;
    popup.dismiss(&app, &popup_id);
    let _ = app.emit(
        "mail:updated",
        serde_json::json!({ "accountId": "", "folder": FolderKind::Inbox, "newCount": 0 }),
    );
    Ok(())
}

fn extract_sender_email_candidate(raw: &str) -> String {
    let trimmed = raw.trim();
    match (trimmed.rfind('<'), trimmed.rfind('>')) {
        (Some(lt), Some(gt)) if lt < gt => trimmed[lt + 1..gt].trim().to_ascii_lowercase(),
        _ => trimmed
            .trim_matches(|c| c == '"' || c == '\'' || c == '<' || c == '>')
            .trim()
            .to_ascii_lowercase(),
    }
}

#[tauri::command]
pub fn popup_mute_sender(
    app: AppHandle,
    state: State<'_, AppState>,
    popup: State<'_, Arc<PopupManager>>,
    popup_id: String,
    from_email: String,
) -> AppResult<AppSettingsView> {
    let candidate = extract_sender_email_candidate(&from_email);
    let normalized = normalize_sender_rules(&[candidate])?;
    let target = normalized
        .into_iter()
        .next()
        .ok_or_else(|| AppError::Validation("发件人地址为空，无法静音".into()))?;

    let current = state.db.get_settings_view()?;
    let next_vip: Vec<String> = current
        .vip_senders
        .into_iter()
        .filter(|rule| !rule.eq_ignore_ascii_case(&target))
        .collect();
    let mut next_muted = current.muted_senders;
    if !next_muted.iter().any(|rule| rule.eq_ignore_ascii_case(&target)) {
        next_muted.push(target);
    }

    let updated = state.db.update_settings(&UpdateSettingsInput {
        vip_senders: Some(next_vip),
        muted_senders: Some(next_muted),
        ..Default::default()
    })?;
    state.sync_manager.notify_settings_changed();
    popup.dismiss(&app, &popup_id);
    let _ = app.emit("settings:updated", &updated);
    Ok(updated)
}

#[tauri::command]
pub fn copy_to_clipboard(app: AppHandle, text: String) -> AppResult<()> {
    app.clipboard()
        .write_text(text)
        .map_err(|_| AppError::Internal("无法写入剪贴板".into()))
}

#[tauri::command]
pub async fn export_encrypted_config(
    state: State<'_, AppState>,
    input: ExportConfigInput,
) -> AppResult<ExportConfigOutput> {
    let db = state.db.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let sealed_json = export_from_database(&db, &input)?;
        let qr_chunks = encode_qr_chunks(&sealed_json, 700)?;
        Ok(ExportConfigOutput {
            sealed_json,
            qr_chunks,
        })
    })
    .await
    .map_err(|_| AppError::Internal("Export failed".into()))?
}

#[tauri::command]
pub async fn import_encrypted_config(
    state: State<'_, AppState>,
    sealed_json: String,
    passphrase: String,
    update_existing: bool,
) -> AppResult<ImportReport> {
    let db = state.db.clone();
    tauri::async_runtime::spawn_blocking(move || {
        import_into_database(&db, &sealed_json, &passphrase, update_existing.into())
    })
    .await
    .map_err(|_| AppError::Internal("Import failed".into()))?
}

#[tauri::command]
pub fn get_or_create_push_e2ee_key(state: State<'_, AppState>) -> AppResult<String> {
    state.db.ensure_push_e2ee_key()
}

#[tauri::command]
pub fn regenerate_push_e2ee_key(state: State<'_, AppState>) -> AppResult<String> {
    state.db.regenerate_push_e2ee_key()
}

#[tauri::command]
pub async fn test_push_relay(state: State<'_, AppState>) -> AppResult<()> {
    let mut config = state.db.get_push_runtime_config()?;
    config.e2ee_enabled = true;
    config.e2ee_key_b64 = Some(state.db.ensure_push_e2ee_key()?);
    let id = Uuid::new_v4().to_string();
    let payload = PushOtpPayload {
        event_id: id.clone(),
        account_id: "maildock-test".into(),
        account_label: "MailDock".into(),
        account_color: "#2563eb".into(),
        from_name: "MailDock".into(),
        subject: "Push test".into(),
        otp_code: "000000".into(),
        message_id: Some(id),
        uid_validity: 0,
        uid: 0,
        date_ts: Utc::now().timestamp(),
    };
    dispatch_push_notification(&config, &payload, Some(&state.db.get_proxy_config()?)).await
}

#[tauri::command]
pub fn list_vault_entries(
    state: State<'_, AppState>,
    account_id: Option<String>,
    search: Option<String>,
) -> AppResult<Vec<AccountVaultEntry>> {
    state
        .db
        .list_vault_entries(account_id.as_deref(), search.as_deref())
}

#[tauri::command]
pub fn create_vault_entry(
    state: State<'_, AppState>,
    input: CreateVaultEntryInput,
) -> AppResult<AccountVaultEntry> {
    state.db.create_vault_entry(input)
}

#[tauri::command]
pub fn update_vault_entry(
    state: State<'_, AppState>,
    input: UpdateVaultEntryInput,
) -> AppResult<AccountVaultEntry> {
    state.db.update_vault_entry(input)
}

#[tauri::command]
pub fn delete_vault_entry(state: State<'_, AppState>, entry_id: String) -> AppResult<()> {
    state.db.delete_vault_entry(&entry_id)
}

#[tauri::command]
pub fn list_attachments(
    state: State<'_, AppState>,
    filter: AttachmentFilter,
) -> AppResult<Vec<AttachmentSummary>> {
    state.db.list_attachments(&filter)
}

#[tauri::command]
pub fn get_attachment_cache_stats(
    state: State<'_, AppState>,
    account_id: Option<String>,
) -> AppResult<AttachmentCacheStats> {
    state.db.get_attachment_cache_stats(account_id.as_deref())
}

#[tauri::command]
pub async fn download_attachment(
    app: AppHandle,
    state: State<'_, AppState>,
    attachment_id: String,
) -> AppResult<AttachmentSummary> {
    let dest_dir = attachments_root_dir(&app)?;
    service::download_attachment(&state, &attachment_id, &dest_dir).await
}

#[tauri::command]
pub fn delete_local_attachment_file(
    state: State<'_, AppState>,
    attachment_id: String,
) -> AppResult<u64> {
    service::delete_local_attachment_file(&state.db, &attachment_id)
}

#[tauri::command]
pub fn clear_local_attachment_cache(
    state: State<'_, AppState>,
    account_id: Option<String>,
) -> AppResult<u64> {
    service::clear_local_attachment_cache(&state.db, account_id.as_deref())
}

#[tauri::command]
pub fn open_local_attachment(
    app: AppHandle,
    state: State<'_, AppState>,
    attachment_id: String,
) -> AppResult<()> {
    let path_str = resolve_verified_local_attachment(&app, &state, &attachment_id)?;
    app.opener()
        .open_path(&path_str, None::<&str>)
        .map_err(|_| AppError::Internal("无法打开本地附件".into()))
}

#[tauri::command]
pub fn reveal_local_attachment(
    app: AppHandle,
    state: State<'_, AppState>,
    attachment_id: String,
) -> AppResult<()> {
    let path_str = resolve_verified_local_attachment(&app, &state, &attachment_id)?;
    app.opener()
        .reveal_item_in_dir(&path_str)
        .map_err(|_| AppError::Internal("无法在文件管理器中显示附件".into()))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn verifies_attachment_path_confined_to_root() -> AppResult<()> {
        let root = tempfile::tempdir()?;
        let outside = tempfile::tempdir()?;
        let acc_dir = root.path().join("acc-1");
        std::fs::create_dir_all(&acc_dir)?;

        let valid_file = acc_dir.join("abcd_report.pdf");
        std::fs::write(&valid_file, b"hello")?;
        let outside_file = outside.path().join("secret.txt");
        std::fs::write(&outside_file, b"nope")?;

        let verified = verify_attachment_path_within_root(
            root.path(),
            valid_file.to_str().unwrap(),
        )?;
        assert!(Path::new(&verified).is_file());

        // Reject outside file, directory itself, and missing file
        assert!(
            verify_attachment_path_within_root(root.path(), outside_file.to_str().unwrap())
                .is_err()
        );
        assert!(
            verify_attachment_path_within_root(root.path(), acc_dir.to_str().unwrap()).is_err()
        );
        assert!(
            verify_attachment_path_within_root(root.path(), root.path().to_str().unwrap()).is_err()
        );
        let missing = acc_dir.join("missing.pdf");
        assert!(
            verify_attachment_path_within_root(root.path(), missing.to_str().unwrap()).is_err()
        );
        Ok(())
    }
}
