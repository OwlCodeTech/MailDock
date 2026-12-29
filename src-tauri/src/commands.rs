use crate::{
    autostart,
    crypto::dpapi,
    error::{AppError, AppResult},
    mail::{
        imap_client::test_imap_connection,
        oauth_outlook::{run_outlook_pkce_flow, DEFAULT_TENANT},
        otp::{extract_action_links, parse_https_url},
        proxy::validate_host,
        sanitizer::sanitize_email_html,
    },
    models::*,
    AppState,
};
use chrono::Utc;
use tauri::{AppHandle, State};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_opener::OpenerExt;
use uuid::Uuid;

fn label(value: &str) -> AppResult<String> {
    let value = value.trim();
    if value.is_empty() {
        return Err(AppError::Validation("账户名称不能为空".into()));
    }
    Ok(value.into())
}

fn email_address(raw: &str) -> AppResult<String> {
    let email = raw.trim();
    if email.len() > 254
        || email.chars().any(|c| c.is_control() || c.is_whitespace())
        || !email.split_once('@').is_some_and(|(local, domain)| {
            !local.is_empty()
                && local.len() <= 64
                && !local.starts_with('.')
                && !local.ends_with('.')
                && !local.contains("..")
                && !local.contains(['<', '>', ',', ';', ':', '\\', '"'])
                && domain.split('.').all(|part| {
                    !part.is_empty()
                        && !part.starts_with('-')
                        && !part.ends_with('-')
                        && part.chars().all(|c| c.is_alphanumeric() || c == '-')
                })
        })
    {
        return Err(AppError::Validation("请输入有效的邮箱地址".into()));
    }
    Ok(email.to_owned())
}

fn endpoint(
    provider: ProviderKind,
    host: Option<&str>,
    port: Option<u16>,
) -> AppResult<(String, u16)> {
    let host = host
        .map(str::trim)
        .filter(|h| !h.is_empty())
        .unwrap_or_else(|| provider.default_host());
    let port = port.unwrap_or_else(|| provider.default_port());
    validate_host(host, port)?;
    Ok((host.into(), port))
}

fn password_secret(provider: ProviderKind, mut password: String) -> AppResult<AccountSecret> {
    if provider == ProviderKind::Gmail {
        password.retain(|c| !c.is_ascii_whitespace());
    }
    if password.trim().is_empty() || password.contains(['\r', '\n', '\0']) {
        return Err(AppError::Validation("请输入有效的邮箱密码或授权码".into()));
    }
    Ok(AccountSecret::Password { password })
}

fn summary(state: &AppState, id: &str) -> AppResult<AccountSummary> {
    state
        .db
        .list_account_summaries()?
        .into_iter()
        .find(|a| a.id == id)
        .ok_or_else(|| AppError::NotFound("邮箱账户不存在".into()))
}

fn session_id(id: Option<&str>) -> AppResult<&str> {
    id.filter(|s| !s.is_empty())
        .ok_or_else(|| AppError::Validation("请先完成 Outlook 授权".into()))
}

#[tauri::command]
pub fn list_accounts(state: State<'_, AppState>) -> AppResult<Vec<AccountSummary>> {
    state.db.list_account_summaries()
}

#[tauri::command]
pub fn create_account(
    app: AppHandle,
    state: State<'_, AppState>,
    input: CreateAccountInput,
) -> AppResult<AccountSummary> {
    let label = label(&input.label)?;
    let email = email_address(&input.email)?;
    let (imap_host, imap_port) =
        endpoint(input.provider, input.imap_host.as_deref(), input.imap_port)?;
    let secret = match input.auth_type {
        AuthType::Password => password_secret(input.provider, input.password.unwrap_or_default())?,
        AuthType::OAuth2 => state
            .oauth_store
            .take(session_id(input.oauth_session_id.as_deref())?)?,
    };
    let oauth_client_id = match &secret {
        AccountSecret::OAuth2 { client_id, .. } => Some(client_id.clone()),
        AccountSecret::Password { .. } => input.oauth_client_id,
    };
    let account = AccountRecord {
        id: Uuid::new_v4().to_string(),
        provider: input.provider,
        label,
        color: input.color,
        email,
        imap_host,
        imap_port,
        use_tls: input.use_tls.unwrap_or(true),
        auth_type: input.auth_type,
        secret_dpapi_b64: dpapi::protect_json(&secret)?,
        oauth_client_id,
        use_proxy: input.use_proxy,
        uid_validity: None,
        last_uid: None,
        last_sync_at: None,
        last_error: None,
        enabled: true,
        created_at: Utc::now().timestamp(),
    };
    state.db.insert_account(&account)?;
    let account_id = account.id;
    let created = summary(&state, &account_id)?;
    let manager = state.sync_manager.clone();
    tauri::async_runtime::spawn(async move {
        let _ = manager.sync_account(&app, &account_id, true).await;
    });
    Ok(created)
}

#[tauri::command]
pub async fn update_account(
    state: State<'_, AppState>,
    input: UpdateAccountInput,
) -> AppResult<AccountSummary> {
    let _guard = state.sync_manager.lock_account(&input.id).await;
    let mut account = state.sync_manager.account(&input.id)?;
    if let Some(value) = input.label {
        account.label = label(&value)?;
    }
    if let Some(value) = input.color {
        account.color = value;
    }
    (account.imap_host, account.imap_port) = endpoint(
        account.provider,
        input.imap_host.as_deref().or(Some(&account.imap_host)),
        input.imap_port.or(Some(account.imap_port)),
    )?;
    account.use_tls = input.use_tls.unwrap_or(account.use_tls);
    account.use_proxy = input.use_proxy.unwrap_or(account.use_proxy);
    account.enabled = input.enabled.unwrap_or(account.enabled);
    if let Some(value) = input.oauth_client_id {
        account.oauth_client_id = (!value.is_empty()).then_some(value);
    }
    let password = input.password.filter(|v| !v.is_empty());
    let oauth = input.oauth_session_id.filter(|v| !v.is_empty());
    match (password, oauth) {
        (Some(_), Some(_)) => return Err(AppError::Validation("请只选择一种登录方式".into())),
        (Some(password), None) => {
            account.secret_dpapi_b64 =
                dpapi::protect_json(&password_secret(account.provider, password)?)?;
            account.auth_type = AuthType::Password;
            account.oauth_client_id = None;
        }
        (None, Some(id)) => {
            let secret = state.oauth_store.take(&id)?;
            account.secret_dpapi_b64 = dpapi::protect_json(&secret)?;
            account.auth_type = AuthType::OAuth2;
            if let AccountSecret::OAuth2 { client_id, .. } = secret {
                account.oauth_client_id = Some(client_id);
            }
        }
        (None, None) => {}
    }
    state.db.update_account(&account)?;
    summary(&state, &account.id)
}

#[tauri::command]
pub async fn delete_account(state: State<'_, AppState>, account_id: String) -> AppResult<()> {
    let _guard = state.sync_manager.lock_account(&account_id).await;
    state.db.delete_account(&account_id)
}

#[tauri::command]
pub async fn test_connection(
    state: State<'_, AppState>,
    input: TestConnectionInput,
) -> AppResult<TestConnectionResult> {
    let proxy = state.sync_manager.proxy(input.use_proxy)?;
    let email = email_address(&input.email)?;
    let supplied = match input.auth_type {
        AuthType::Password => input
            .password
            .filter(|v| !v.is_empty())
            .map(|password| password_secret(input.provider, password))
            .transpose()?,
        AuthType::OAuth2 => input
            .oauth_session_id
            .as_deref()
            .filter(|v| !v.is_empty())
            .map(|id| state.oauth_store.peek(id))
            .transpose()?,
    };
    let (host, port, use_tls, secret) = if let Some(secret) = supplied {
        let (host, port) = endpoint(input.provider, input.imap_host.as_deref(), input.imap_port)?;
        (host, port, input.use_tls.unwrap_or(true), secret)
    } else {
        let id = input
            .existing_account_id
            .as_deref()
            .ok_or_else(|| AppError::Validation("请提供密码或完成 OAuth 授权".into()))?;
        let _guard = state.sync_manager.lock_account(id).await;
        let account = state.sync_manager.account(id)?;
        if account.auth_type != input.auth_type
            || !email.eq_ignore_ascii_case(&account.email)
            || account.provider != input.provider
        {
            return Err(AppError::Validation(
                "登录方式或邮箱地址与已保存的账户不匹配".into(),
            ));
        }
        // Never forward saved credentials to a different host in a connection test.
        if input
            .imap_host
            .as_deref()
            .map(str::trim)
            .is_some_and(|host| !host.is_empty() && !host.eq_ignore_ascii_case(&account.imap_host))
        {
            return Err(AppError::Validation(
                "测试新服务器时请重新输入密码或授权".into(),
            ));
        }
        let port = input.imap_port.unwrap_or(account.imap_port);
        validate_host(&account.imap_host, port)?;
        let secret = state
            .sync_manager
            .stored_secret(&account, proxy.as_ref())
            .await?;
        (
            account.imap_host,
            port,
            input.use_tls.unwrap_or(account.use_tls),
            secret,
        )
    };
    test_imap_connection(
        input.provider,
        &email,
        &host,
        port,
        use_tls,
        secret.into(),
        proxy.as_ref(),
    )
    .await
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
    let mut msg = state
        .db
        .get_message_detail(&message_id)?
        .ok_or_else(|| AppError::NotFound("邮件不存在".into()))?;
    state.db.mark_message_read(&message_id, true)?;
    msg.summary.is_read_local = true;
    let action_links = extract_action_links(
        &msg.summary.subject,
        msg.text_body.as_deref(),
        msg.html_body.as_deref(),
    );
    msg.summary.has_action_link = !action_links.is_empty();
    let dark_mode = dark_mode.unwrap_or(false);
    let sanitized = msg
        .html_body
        .as_deref()
        .map(|raw| sanitize_email_html(raw, load_remote_images, dark_mode));
    let has_remote_images = sanitized.as_ref().is_some_and(|s| s.has_remote_images);
    Ok(MessageDetail {
        action_links,
        dark_reader_applied: dark_mode && sanitized.is_some(),
        summary: msg.summary,
        to_raw: msg.to_raw,
        message_id: msg.message_id,
        text_body: msg.text_body,
        sanitized_html: sanitized.map(|s| s.html),
        has_remote_images,
        remote_images_loaded: load_remote_images && has_remote_images,
    })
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
    app: AppHandle,
    state: State<'_, AppState>,
    folder: FolderKind,
    account_id: Option<String>,
    providers: Option<Vec<ProviderKind>>,
) -> AppResult<Vec<SyncStatusEvent>> {
    Ok(state
        .sync_manager
        .sync_folder_for_scope(&app, folder, account_id.as_deref(), providers.as_deref())
        .await)
}

#[tauri::command]
pub async fn sync_provider_group_now(
    app: AppHandle,
    state: State<'_, AppState>,
    providers: Vec<ProviderKind>,
    folder: Option<FolderKind>,
) -> AppResult<Vec<SyncStatusEvent>> {
    sync_folder_now(
        app,
        state,
        folder.unwrap_or_default(),
        None,
        Some(providers),
    )
    .await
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
    app: AppHandle,
    state: State<'_, AppState>,
    account_id: String,
) -> AppResult<SyncStatusEvent> {
    state
        .sync_manager
        .sync_account(&app, &account_id, false)
        .await
}

#[tauri::command]
pub async fn sync_all_now(
    app: AppHandle,
    state: State<'_, AppState>,
) -> AppResult<Vec<SyncStatusEvent>> {
    Ok(state.sync_manager.sync_all_accounts(&app).await)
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn account_validation_and_defaults() {
        for invalid in [
            "",
            "@example.com",
            "bad@",
            "bad@@example.org",
            "bad name@example.org",
            "u@ex..org",
        ] {
            assert!(email_address(invalid).is_err());
        }
        assert_eq!(
            email_address(" user+tag@test.net ").unwrap(),
            "user+tag@test.net"
        );
        assert!(label("  ").is_err());
        assert_eq!(
            endpoint(ProviderKind::Gmail, None, None).unwrap(),
            ("imap.gmail.com".into(), 993)
        );
        assert!(endpoint(ProviderKind::Custom, None, None).is_err());
        assert!(endpoint(ProviderKind::Custom, Some("mail.test"), Some(0)).is_err());
    }

    #[test]
    fn gmail_strips_only_ascii_whitespace() {
        for (provider, expected) in [
            (ProviderKind::Gmail, "abcdef"),
            (ProviderKind::Qq, " ab\tcd ef "),
        ] {
            let secret = password_secret(provider, " ab\tcd ef ".into()).unwrap();
            assert!(matches!(secret,AccountSecret::Password{password} if password==expected));
        }
        assert!(password_secret(ProviderKind::Gmail, " \t".into()).is_err());
    }
}
