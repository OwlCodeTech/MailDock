mod attachments;
pub use attachments::{
    clear_local_attachment_cache, delete_local_attachment_file, download_attachment,
    sanitize_attachment_filename,
};

use crate::{
    db::{make_trash_origin_key, Database},
    error::{AppError, AppResult},
    mail::{
        imap_client::{
            delete_or_trash_imap_message, empty_imap_trash, restore_imap_message,
            test_imap_connection, ImapDeleteParams, ImapEmptyTrashParams, ImapRestoreParams,
        },
        oauth_outlook::PendingOAuthStore,
        otp::extract_action_links,
        proxy::validate_host,
        sanitizer::sanitize_email_html,
        smtp_client::{send_smtp_mail, SmtpSendParams},
    },
    models::*,
    sync::SyncEngine,
    vault::seal_json,
};
use chrono::Utc;
use std::sync::Arc;
use uuid::Uuid;

pub struct MailService {
    pub db: Arc<Database>,
    pub oauth_store: Arc<PendingOAuthStore>,
    pub sync_manager: Arc<SyncEngine>,
}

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

fn summary(state: &MailService, id: &str) -> AppResult<AccountSummary> {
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

pub fn create_account(state: &MailService, input: CreateAccountInput) -> AppResult<AccountSummary> {
    let label = label(&input.label)?;
    let email = email_address(&input.email)?;
    let (imap_host, imap_port) =
        endpoint(input.provider, input.imap_host.as_deref(), input.imap_port)?;
    let smtp_host = input
        .smtp_host
        .as_deref()
        .map(str::trim)
        .filter(|h| !h.is_empty())
        .map(str::to_owned);
    if input.smtp_port == Some(0) {
        return Err(AppError::Validation("SMTP 端口无效".into()));
    }
    if let Some(host) = smtp_host.as_deref() {
        validate_host(host, input.smtp_port.unwrap_or(465))?;
    }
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
        smtp_host,
        smtp_port: input.smtp_port,
        use_tls: input.use_tls.unwrap_or(true),
        auth_type: input.auth_type,
        secret_dpapi_b64: seal_json(state.db.vault.as_ref(), &secret)?,
        oauth_client_id,
        use_proxy: input.use_proxy,
        uid_validity: None,
        last_uid: None,
        last_sync_at: None,
        last_error: None,
        enabled: true,
        notify_enabled: input.notify_enabled,
        created_at: Utc::now().timestamp(),
    };
    state.db.insert_account(&account)?;
    summary(state, &account.id)
}

pub async fn update_account(
    state: &MailService,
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
    if let Some(value) = input.smtp_host {
        let trimmed = value.trim();
        account.smtp_host = (!trimmed.is_empty()).then(|| trimmed.to_owned());
    }
    if let Some(port) = input.smtp_port {
        account.smtp_port = (port > 0).then_some(port);
    }
    if let Some(host) = account.smtp_host.as_deref() {
        validate_host(host, account.smtp_port.unwrap_or(465))?;
    }
    account.use_tls = input.use_tls.unwrap_or(account.use_tls);
    account.use_proxy = input.use_proxy.unwrap_or(account.use_proxy);
    account.notify_enabled = input.notify_enabled.unwrap_or(account.notify_enabled);
    account.enabled = input.enabled.unwrap_or(account.enabled);
    if let Some(value) = input.oauth_client_id {
        account.oauth_client_id = (!value.is_empty()).then_some(value);
    }
    let password = input.password.filter(|v| !v.is_empty());
    let oauth = input.oauth_session_id.filter(|v| !v.is_empty());
    match (password, oauth) {
        (Some(_), Some(_)) => return Err(AppError::Validation("请只选择一种登录方式".into())),
        (Some(password), None) => {
            account.secret_dpapi_b64 = seal_json(
                state.db.vault.as_ref(),
                &password_secret(account.provider, password)?,
            )?;
            account.auth_type = AuthType::Password;
            account.oauth_client_id = None;
        }
        (None, Some(id)) => {
            let secret = state.oauth_store.take(&id)?;
            account.secret_dpapi_b64 = seal_json(state.db.vault.as_ref(), &secret)?;
            account.auth_type = AuthType::OAuth2;
            if let AccountSecret::OAuth2 { client_id, .. } = secret {
                account.oauth_client_id = Some(client_id);
            }
        }
        (None, None) => {}
    }
    state.db.update_account(&account)?;
    summary(state, &account.id)
}

pub async fn delete_account(state: &MailService, account_id: String) -> AppResult<()> {
    let _guard = state.sync_manager.lock_account(&account_id).await;
    clear_local_attachment_cache(&state.db, Some(&account_id))?;
    state.db.delete_account(&account_id)
}

pub async fn send_mail(
    service: &MailService,
    input: SendMailInput,
) -> AppResult<SendMailResult> {
    let _guard = service.sync_manager.lock_account(&input.account_id).await;
    let _permit = service.sync_manager.connection_permit().await?;
    let account = service.sync_manager.account(&input.account_id)?;
    let proxy = service.sync_manager.proxy(account.use_proxy)?;
    let auth = service
        .sync_manager
        .stored_secret(&account, proxy.as_ref())
        .await?
        .into();
    let (smtp_host, smtp_port, implicit_tls) = resolve_smtp_endpoint(
        account.provider,
        &account.imap_host,
        account.smtp_host.as_deref(),
        account.smtp_port,
    );
    send_smtp_mail(&SmtpSendParams {
        provider: account.provider,
        from_email: account.email,
        from_name: account.label,
        smtp_host,
        smtp_port,
        implicit_tls,
        auth,
        proxy,
        input,
    })
    .await
}

pub async fn delete_message(
    service: &MailService,
    message_id: String,
) -> AppResult<DeleteMessageResult> {
    let lookup = || {
        service
            .db
            .get_message_delete_info(&message_id)?
            .ok_or_else(|| AppError::NotFound("邮件不存在".into()))
    };
    let account_id = lookup()?.account_id;
    let _guard = service.sync_manager.lock_account(&account_id).await;
    let info = lookup()?;
    let _permit = service.sync_manager.connection_permit().await?;
    let account = service.sync_manager.account(&info.account_id)?;
    let proxy = service.sync_manager.proxy(account.use_proxy)?;
    let auth = service
        .sync_manager
        .stored_secret(&account, proxy.as_ref())
        .await?
        .into();
    let cached_remote_mailbox = service
        .db
        .get_account_folder_state(&info.account_id, info.folder)?
        .and_then(|s| s.remote_mailbox);
    let cached_trash_mailbox = service
        .db
        .get_account_folder_state(&info.account_id, FolderKind::Trash)?
        .and_then(|s| s.remote_mailbox);
    let mode = delete_or_trash_imap_message(&ImapDeleteParams {
        folder: info.folder,
        cached_remote_mailbox,
        cached_trash_mailbox,
        uid_validity: info.uid_validity,
        uid: info.uid,
        provider: account.provider,
        email: account.email,
        host: account.imap_host,
        port: account.imap_port,
        use_tls: account.use_tls,
        auth,
        proxy,
    })
    .await?;
    if info.folder != FolderKind::Trash && mode == DeleteMode::MovedToTrash {
        let origin_key = make_trash_origin_key(
            info.message_id.as_deref(),
            &info.from_email,
            &info.subject,
            info.date_ts,
        );
        if let Err(err) = service.db.record_trashed_origin(
            &info.account_id,
            &origin_key,
            info.folder,
            Utc::now().timestamp(),
        ) {
            tracing::warn!("记录回收站原文件夹失败: {err}");
        }
    }
    service.db.delete_local_message(&message_id)?;
    service
        .sync_manager
        .emit_mail_updated(&info.account_id, info.folder, 0);
    Ok(DeleteMessageResult { message_id, mode })
}

pub async fn restore_message(
    service: &MailService,
    message_id: String,
) -> AppResult<RestoreMessageResult> {
    let lookup = || {
        service
            .db
            .get_message_delete_info(&message_id)?
            .ok_or_else(|| AppError::NotFound("邮件不存在".into()))
    };
    let initial = lookup()?;
    if initial.folder != FolderKind::Trash {
        return Err(AppError::Validation("仅支持放回回收站中的邮件".into()));
    }
    let account_id = initial.account_id;
    let _guard = service.sync_manager.lock_account(&account_id).await;
    let info = lookup()?;
    if info.folder != FolderKind::Trash {
        return Err(AppError::Validation("仅支持放回回收站中的邮件".into()));
    }
    let _permit = service.sync_manager.connection_permit().await?;
    let account = service.sync_manager.account(&info.account_id)?;
    let proxy = service.sync_manager.proxy(account.use_proxy)?;
    let auth = service
        .sync_manager
        .stored_secret(&account, proxy.as_ref())
        .await?
        .into();
    let origin_key = make_trash_origin_key(
        info.message_id.as_deref(),
        &info.from_email,
        &info.subject,
        info.date_ts,
    );
    let target_folder = service
        .db
        .take_trashed_origin(&info.account_id, &origin_key)?
        .unwrap_or(FolderKind::Inbox);
    let cached_trash_mailbox = service
        .db
        .get_account_folder_state(&info.account_id, FolderKind::Trash)?
        .and_then(|s| s.remote_mailbox);
    let cached_target_mailbox = if target_folder == FolderKind::Inbox {
        None
    } else {
        service
            .db
            .get_account_folder_state(&info.account_id, target_folder)?
            .and_then(|s| s.remote_mailbox)
    };
    let restored_folder = restore_imap_message(&ImapRestoreParams {
        target_folder,
        cached_trash_mailbox,
        cached_target_mailbox,
        uid_validity: info.uid_validity,
        uid: info.uid,
        provider: account.provider,
        email: account.email,
        host: account.imap_host,
        port: account.imap_port,
        use_tls: account.use_tls,
        auth,
        proxy,
    })
    .await?;
    service.db.delete_local_message(&message_id)?;
    let _ = service
        .db
        .delete_trashed_origin(&info.account_id, &origin_key);
    service
        .sync_manager
        .emit_mail_updated(&info.account_id, FolderKind::Trash, 0);
    drop(_permit);
    drop(_guard);
    let _ = service
        .sync_manager
        .sync_account_folder(&info.account_id, restored_folder, false)
        .await;
    Ok(RestoreMessageResult {
        message_id,
        restored_folder,
    })
}

pub async fn empty_trash(
    service: &MailService,
    account_id: Option<String>,
    providers: Option<Vec<ProviderKind>>,
) -> AppResult<EmptyTrashResult> {
    let single_account = account_id.is_some();
    let accounts: Vec<AccountRecord> = service
        .db
        .list_account_records()?
        .into_iter()
        .filter(|a| {
            a.enabled
                && account_id.as_deref().is_none_or(|id| a.id == id)
                && providers
                    .as_deref()
                    .is_none_or(|group| group.is_empty() || group.contains(&a.provider))
        })
        .collect();

    let mut result = EmptyTrashResult::default();
    for account in accounts {
        let _guard = service.sync_manager.lock_account(&account.id).await;
        let _permit = service.sync_manager.connection_permit().await?;
        let remote_res: AppResult<u32> = async {
            let proxy = service.sync_manager.proxy(account.use_proxy)?;
            let auth = service
                .sync_manager
                .stored_secret(&account, proxy.as_ref())
                .await?
                .into();
            let cached_trash_mailbox = service
                .db
                .get_account_folder_state(&account.id, FolderKind::Trash)?
                .and_then(|s| s.remote_mailbox);
            empty_imap_trash(&ImapEmptyTrashParams {
                cached_trash_mailbox,
                provider: account.provider,
                email: account.email.clone(),
                host: account.imap_host.clone(),
                port: account.imap_port,
                use_tls: account.use_tls,
                auth,
                proxy,
            })
            .await
        }
        .await;

        match remote_res {
            Ok(remote_deleted) => {
                let local_deleted = service.db.clear_account_trash_all(&account.id)?;
                service
                    .sync_manager
                    .emit_mail_updated(&account.id, FolderKind::Trash, 0);
                result.affected_accounts = result.affected_accounts.saturating_add(1);
                result.deleted_count = result
                    .deleted_count
                    .saturating_add(remote_deleted.max(local_deleted));
            }
            Err(err) => {
                if single_account {
                    return Err(err);
                }
                result
                    .failed_accounts
                    .push(format!("{}: {}", account.label, err));
            }
        }
    }
    Ok(result)
}

pub async fn test_connection(
    state: &MailService,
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
    let _guard = match input.existing_account_id.as_deref() {
        Some(id) => Some(state.sync_manager.lock_account(id).await),
        None => None,
    };
    let _permit = state.sync_manager.connection_permit().await?;
    let (host, port, use_tls, secret) = if let Some(secret) = supplied {
        let (host, port) = endpoint(input.provider, input.imap_host.as_deref(), input.imap_port)?;
        (host, port, input.use_tls.unwrap_or(true), secret)
    } else {
        let id = input
            .existing_account_id
            .as_deref()
            .ok_or_else(|| AppError::Validation("请提供密码或完成 OAuth 授权".into()))?;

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

pub fn get_message_detail(
    state: &MailService,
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
        attachments: state.db.list_message_attachments(&message_id)?,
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
