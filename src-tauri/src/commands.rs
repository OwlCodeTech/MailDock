use crate::{autostart, AppState};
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
use tauri::{AppHandle, State};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_opener::OpenerExt;
use uuid::Uuid;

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
    Ok(settings)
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
