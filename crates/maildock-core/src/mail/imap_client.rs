use super::{
    parser::parse_with_cid_limit,
    proxy::{connect_tcp, upgrade_tls},
};
use crate::{
    error::{AppError, AppResult},
    models::{
        AccountSecret, DeleteMode, FolderKind, NewMessageRecord, ProviderKind, ProxyConfig,
        TestConnectionResult,
    },
};
use async_imap::{
    error::Error,
    imap_proto::{NameAttribute, Response, Status},
    types::{Fetch, Mailbox},
    Authenticator, Client, Session,
};
use chrono::Utc;
use futures::{Stream, TryStreamExt};
use std::{
    fmt::Debug,
    time::{Duration, Instant},
};
use tokio::{
    io::{AsyncRead, AsyncWrite},
    net::TcpStream,
    time::timeout,
};
use tokio_rustls::client::TlsStream;

const CONNECT_WAIT: Duration = Duration::from_secs(15);
const BODIES: &str = "(UID INTERNALDATE BODY.PEEK[])";

pub enum ImapAuth {
    Password(String),
    XOAuth2(String),
}

impl From<AccountSecret> for ImapAuth {
    fn from(secret: AccountSecret) -> Self {
        match secret {
            AccountSecret::Password { password } => Self::Password(password),
            AccountSecret::OAuth2 { access_token, .. } => Self::XOAuth2(access_token),
        }
    }
}

pub struct ImapFetchParams {
    pub folder: FolderKind,
    pub cached_remote_mailbox: Option<String>,
    pub account_id: String,
    pub provider: ProviderKind,
    pub email: String,
    pub host: String,
    pub port: u16,
    pub use_tls: bool,
    pub auth: ImapAuth,
    pub proxy: Option<ProxyConfig>,
    pub prev_uid_validity: Option<u32>,
    pub prev_last_uid: Option<u32>,
    pub max_messages: u32,
    pub max_cid_expand_bytes: usize,
}

#[derive(Default)]
pub struct ImapSyncResult {
    pub resolved_mailbox: Option<String>,
    pub uid_validity: u32,
    pub last_uid: Option<u32>,
    pub inbox_total: u32,
    pub uid_validity_changed: bool,
    pub messages: Vec<NewMessageRecord>,
}

struct XOAuth2Auth<'a> {
    user: &'a str,
    access_token: &'a str,
}

impl Authenticator for &XOAuth2Auth<'_> {
    type Response = String;
    fn process(&mut self, challenge: &[u8]) -> String {
        if !challenge.is_empty() {
            // A server error challenge is acknowledged with an empty response.
            return String::new();
        }
        format!(
            "user={}\x01auth=Bearer {}\x01\x01",
            self.user, self.access_token
        )
    }
}

// Server responses can echo credentials or message contents. Only expose local hints.
fn diagnostic(provider: ProviderKind, err: Error, login: bool) -> AppError {
    if matches!(err, Error::Io(_) | Error::ConnectionLost) {
        return AppError::Network("IMAP 连接中断，请检查网络、代理设置及服务器端口".into());
    }
    let unsafe_login = matches!(
        &err, Error::No(s) | Error::Bad(s) if s.to_ascii_lowercase().contains("unsafe login")
    );
    let hint = if unsafe_login || login || matches!(err, Error::No(_)) {
        match provider {
            ProviderKind::Netease163 | ProviderKind::Netease126 => {
                "网易邮箱拒绝登录 (Unsafe Login)，请开启 IMAP 服务、使用客户端授权码并检查安全限制"
            }
            ProviderKind::Gmail => {
                "Gmail 认证失败，请开启两步验证并使用应用专用密码 (App Password)"
            }
            ProviderKind::Qq => "QQ 邮箱认证失败，请开启 IMAP 服务并使用授权码",
            ProviderKind::Outlook => "Outlook 认证失败，请重新进行 OAuth 授权并确认已启用 IMAP",
            ProviderKind::Custom => "服务器拒绝请求，请检查邮箱、密码和 IMAP 权限",
        }
    } else {
        "服务器返回异常响应，请检查 IMAP 服务配置"
    };
    AppError::Imap(hint.into())
}

trait Transport: AsyncRead + AsyncWrite + Unpin + Debug + Send {}
impl<T: AsyncRead + AsyncWrite + Unpin + Debug + Send> Transport for T {}

async fn greeting<T: Transport>(client: &mut Client<T>) -> AppResult<()> {
    let response = client.read_response().await?;
    match response.as_ref().map(|r| r.parsed()) {
        Some(Response::Data {
            status: Status::Ok, ..
        }) => Ok(()),
        _ => Err(AppError::Imap(
            "未收到有效的 IMAP 欢迎消息，请检查服务器和 TLS 设置".into(),
        )),
    }
}

async fn connect(
    host: &str,
    port: u16,
    use_tls: bool,
    proxy: Option<&ProxyConfig>,
) -> AppResult<Client<TlsStream<TcpStream>>> {
    let tcp = connect_tcp(host, port, proxy, CONNECT_WAIT).await?;
    if use_tls {
        let mut client = Client::new(upgrade_tls(tcp, host, CONNECT_WAIT).await?);
        greeting(&mut client).await?;
        Ok(client)
    } else {
        let mut client = Client::new(tcp);
        greeting(&mut client).await?;
        client
            .run_command_and_check_ok("STARTTLS", None)
            .await
            .map_err(|_| AppError::Imap("服务器拒绝 STARTTLS，已停止登录".into()))?;
        Ok(Client::new(
            upgrade_tls(client.into_inner(), host, CONNECT_WAIT).await?,
        ))
    }
}

async fn login<T: Transport>(
    client: Client<T>,
    provider: ProviderKind,
    email: &str,
    auth: &ImapAuth,
) -> AppResult<Session<T>> {
    let mut session = match auth {
        ImapAuth::Password(password) => client.login(email, password).await,
        ImapAuth::XOAuth2(access_token) => {
            client
                .authenticate(
                    "XOAUTH2",
                    &XOAuth2Auth {
                        user: email,
                        access_token,
                    },
                )
                .await
        }
    }
    .map_err(|(err, _)| diagnostic(provider, err, true))?;
    if provider.requires_imap_id() {
        session
            .id([
                ("name", Some("MailDock")),
                ("version", Some("0.1.0")),
                ("vendor", Some("MailDock")),
                ("support-email", Some("support@maildock.local")),
            ])
            .await
            .map_err(|e| diagnostic(provider, e, false))?;
    }
    Ok(session)
}

fn matches_name(folder: FolderKind, name: &str) -> bool {
    let aliases: &[&str] = match folder {
        FolderKind::Inbox => &["inbox"],
        FolderKind::Junk => &[
            "junk",
            "spam",
            "junk e-mail",
            "junk email",
            "bulk mail",
            "[gmail]/spam",
            "&V4NXPpCuTvY-",
            "垃圾邮件",
        ],
        FolderKind::Sent => &[
            "sent",
            "sent messages",
            "sent items",
            "sent mail",
            "[gmail]/sent mail",
            "&XfJT0ZAB-",
            "已发送",
        ],
        FolderKind::Drafts => &["drafts", "draft", "[gmail]/drafts", "&g0l6P3ux-", "草稿箱"],
        FolderKind::Trash => &[
            "trash",
            "deleted",
            "deleted items",
            "deleted messages",
            "[gmail]/trash",
            "[gmail]/bin",
            "bin",
            "&XfJSIJZk-",
            "已删除",
            "已删除邮件",
            "回收站",
            "废纸篓",
        ],
    };
    aliases.iter().any(|alias| name.eq_ignore_ascii_case(alias))
}

fn matches_attribute(folder: FolderKind, attr: &NameAttribute<'_>) -> bool {
    match attr {
        NameAttribute::Junk => folder == FolderKind::Junk,
        NameAttribute::Sent => folder == FolderKind::Sent,
        NameAttribute::Drafts => folder == FolderKind::Drafts,
        NameAttribute::Trash => folder == FolderKind::Trash,
        NameAttribute::Extension(value) => {
            let norm = value.trim_start_matches('\\');
            norm.eq_ignore_ascii_case(folder.as_str())
                || (folder == FolderKind::Trash && norm.eq_ignore_ascii_case("deleted"))
        }
        _ => false,
    }
}

async fn resolve_mailbox<T: Transport>(
    session: &mut Session<T>,
    folder: FolderKind,
    cached_remote_mailbox: Option<&str>,
) -> Result<Option<(String, Mailbox)>, Error> {
    if folder == FolderKind::Inbox {
        return Ok(Some(("INBOX".into(), session.examine("INBOX").await?)));
    }
    if let Some(name) = cached_remote_mailbox {
        if let Ok(mailbox) = session.examine(name).await {
            return Ok(Some((name.to_owned(), mailbox)));
        }
    }
    let names = session
        .list(Some(""), Some("*"))
        .await?
        .try_collect::<Vec<_>>()
        .await?;
    let mut selectable = names
        .iter()
        .filter(|n| !n.attributes().contains(&NameAttribute::NoSelect));
    let candidate = selectable
        .clone()
        .find(|n| {
            n.attributes()
                .iter()
                .any(|attr| matches_attribute(folder, attr))
        })
        .or_else(|| selectable.find(|n| matches_name(folder, n.name())));
    let Some(name) = candidate.map(|n| n.name()) else {
        return Ok(None);
    };
    match session.examine(name).await {
        Ok(mailbox) => Ok(Some((name.to_owned(), mailbox))),
        // A folder may disappear between LIST and EXAMINE. Preserve genuine account errors.
        Err(Error::No(message)) => {
            let lower = message.to_ascii_lowercase();
            if [
                "nonexistent",
                "not found",
                "doesn't exist",
                "does not exist",
                "no such mailbox",
                "不存在",
            ]
            .iter()
            .any(|hint| lower.contains(hint))
            {
                Ok(None)
            } else {
                Err(Error::No(message))
            }
        }
        Err(err) => Err(err),
    }
}

pub async fn test_imap_connection(
    provider: ProviderKind,
    email: &str,
    host: &str,
    port: u16,
    use_tls: bool,
    auth: ImapAuth,
    proxy: Option<&ProxyConfig>,
) -> AppResult<TestConnectionResult> {
    let start = Instant::now();
    timeout(Duration::from_secs(45), async {
        let client = connect(host, port, use_tls, proxy).await?;
        let mut session = login(client, provider, email, &auth).await?;
        let mailbox = session
            .examine("INBOX")
            .await
            .map_err(|e| diagnostic(provider, e, false))?;
        session
            .logout()
            .await
            .map_err(|e| diagnostic(provider, e, false))?;
        Ok(TestConnectionResult {
            ok: true,
            message: "连接成功，收件箱已按只读模式打开".into(),
            inbox_total: Some(mailbox.exists),
            latency_ms: start.elapsed().as_millis() as u64,
        })
    })
    .await
    .map_err(|_| AppError::Network("测试连接超时，请检查网络和代理设置".into()))?
}

fn sequence_range(exists: u32, max_messages: u32) -> String {
    let start = exists.saturating_sub(max_messages.saturating_sub(1)).max(1);
    format!("{start}:{exists}")
}

fn newest_uids(mut uids: Vec<u32>, prev: u32, limit: u32) -> String {
    // A reversed n:* range can include the last UID even when there is no new mail.
    uids.retain(|&uid| uid > prev);
    uids.sort_unstable();
    uids.dedup();
    uids[uids.len().saturating_sub(limit as usize)..]
        .iter()
        .map(u32::to_string)
        .collect::<Vec<_>>()
        .join(",")
}

impl ImapSyncResult {
    async fn read_bodies(
        &mut self,
        params: &ImapFetchParams,
        stream: impl Stream<Item = Result<Fetch, Error>>,
    ) -> Result<(), Error> {
        futures::pin_mut!(stream);
        while let Some(fetch) = stream.try_next().await? {
            let (Some(uid), Some(raw)) = (fetch.uid, fetch.body()) else {
                continue;
            };
            let fallback_ts = fetch
                .internal_date()
                .map(|d| d.timestamp())
                .unwrap_or_else(|| Utc::now().timestamp());
            let mail = parse_with_cid_limit(raw, fallback_ts, params.max_cid_expand_bytes);
            self.messages.push(NewMessageRecord {
                attachments: mail.attachments,
                id: format!(
                    "{}:{}:{}:{}",
                    params.account_id,
                    params.folder.as_str(),
                    self.uid_validity,
                    uid
                ),
                account_id: params.account_id.clone(),
                folder: params.folder,
                category: mail.category,
                has_action_link: mail.has_action_link,
                uid,
                uid_validity: self.uid_validity,
                message_id: mail.message_id,
                subject: mail.subject,
                from_name: mail.from_name,
                from_email: mail.from_email,
                to_raw: mail.to_raw,
                date_ts: mail.date_ts,
                snippet: mail.snippet,
                text_body: mail.text_body,
                html_body: mail.html_body,
                otp_code: mail.otp_code,
                otp_confidence: mail.otp_confidence,
                fetched_at: Utc::now().timestamp(),
            });
            self.last_uid = self.last_uid.max(Some(uid));
        }
        Ok(())
    }
}

async fn fetch_folder<T: Transport>(
    session: &mut Session<T>,
    name: String,
    mbox: &Mailbox,
    p: &ImapFetchParams,
) -> Result<ImapSyncResult, Error> {
    let uid_validity = mbox.uid_validity.unwrap_or_default();
    // UIDs are scoped to a remote mailbox even when two mailboxes share UIDVALIDITY.
    let changed = p.prev_uid_validity.is_some_and(|old| old != uid_validity)
        || p.cached_remote_mailbox
            .as_ref()
            .is_some_and(|old| old != &name);
    let previous = p
        .prev_last_uid
        .filter(|_| !changed && uid_validity != 0 && p.prev_uid_validity == Some(uid_validity));
    let mut result = ImapSyncResult {
        resolved_mailbox: Some(name),
        uid_validity,
        last_uid: previous,
        inbox_total: mbox.exists,
        uid_validity_changed: changed,
        messages: Vec::new(),
    };
    if mbox.exists == 0 || p.max_messages == 0 {
        return Ok(result);
    }
    if let Some(prev) = previous {
        let first = prev.saturating_add(1);
        if mbox.uid_next.is_some_and(|next| next <= first) {
            return Ok(result);
        }
        let uids = {
            let mut stream = session.uid_fetch(format!("{first}:*"), "UID").await?;
            let mut candidates = Vec::new();
            while let Some(fetch) = stream.try_next().await? {
                if let Some(uid) = fetch.uid {
                    candidates.push(uid);
                }
            }
            newest_uids(candidates, prev, p.max_messages)
        };
        if !uids.is_empty() {
            result
                .read_bodies(p, session.uid_fetch(uids, BODIES).await?)
                .await?;
        }
    } else {
        let range = sequence_range(mbox.exists, p.max_messages);
        result
            .read_bodies(p, session.fetch(range, BODIES).await?)
            .await?;
    }
    Ok(result)
}

async fn sync_folder<T: Transport>(
    client: Client<T>,
    p: &ImapFetchParams,
) -> AppResult<ImapSyncResult> {
    let mut session = login(client, p.provider, &p.email, &p.auth).await?;
    let result =
        match resolve_mailbox(&mut session, p.folder, p.cached_remote_mailbox.as_deref()).await {
            Ok(Some((name, mailbox))) => fetch_folder(&mut session, name, &mailbox, p).await,
            Ok(None) => Ok(ImapSyncResult::default()),
            Err(err) => Err(err),
        };
    let logout = session.logout().await;
    let result = result.map_err(|e| diagnostic(p.provider, e, false))?;
    logout.map_err(|e| diagnostic(p.provider, e, false))?;
    Ok(result)
}

pub async fn fetch_latest_messages(params: &ImapFetchParams) -> AppResult<ImapSyncResult> {
    timeout(Duration::from_secs(180), async {
        let client = connect(
            &params.host,
            params.port,
            params.use_tls,
            params.proxy.as_ref(),
        )
        .await?;
        sync_folder(client, params).await
    })
    .await
    .map_err(|_| AppError::Network("同步超时，请检查网络和代理设置".into()))?
}

pub struct ImapAttachmentFetchParams {
    pub folder: FolderKind,
    pub cached_remote_mailbox: Option<String>,
    pub uid_validity: u32,
    pub uid: u32,
    pub provider: ProviderKind,
    pub email: String,
    pub host: String,
    pub port: u16,
    pub use_tls: bool,
    pub auth: ImapAuth,
    pub proxy: Option<ProxyConfig>,
}

async fn fetch_attachment_message<T: Transport>(
    client: Client<T>,
    p: &ImapAttachmentFetchParams,
) -> AppResult<Vec<u8>> {
    let mut session = login(client, p.provider, &p.email, &p.auth).await?;
    let protocol_error = |e| diagnostic(p.provider, e, false);
    let result = async {
        let (_, mailbox) =
            resolve_mailbox(&mut session, p.folder, p.cached_remote_mailbox.as_deref())
                .await
                .map_err(protocol_error)?
                .ok_or_else(|| AppError::NotFound("邮件文件夹不存在".into()))?;
        if p.uid == 0 || (p.uid_validity != 0 && mailbox.uid_validity != Some(p.uid_validity)) {
            return Err(AppError::Imap("邮件 UID 或 UIDVALIDITY 已失效".into()));
        }
        let mut stream = session
            .uid_fetch(p.uid.to_string(), "(UID BODY.PEEK[])")
            .await
            .map_err(protocol_error)?;
        let mut body = None;
        while let Some(fetch) = stream.try_next().await.map_err(protocol_error)? {
            if fetch.uid == Some(p.uid) && body.is_none() {
                body = fetch.body().map(<[u8]>::to_vec);
            }
        }
        body.ok_or_else(|| AppError::NotFound("邮件不存在".into()))
    }
    .await;
    let logout = session.logout().await;
    let body = result?;
    logout.map_err(protocol_error)?;
    Ok(body)
}

pub async fn fetch_raw_message_by_uid(params: &ImapAttachmentFetchParams) -> AppResult<Vec<u8>> {
    timeout(Duration::from_secs(180), async {
        let client = connect(
            &params.host,
            params.port,
            params.use_tls,
            params.proxy.as_ref(),
        )
        .await?;
        fetch_attachment_message(client, params).await
    })
    .await
    .map_err(|_| AppError::Network("下载附件超时".into()))?
}

pub struct ImapDeleteParams {
    pub folder: FolderKind,
    pub cached_remote_mailbox: Option<String>,
    pub cached_trash_mailbox: Option<String>,
    pub uid_validity: u32,
    pub uid: u32,
    pub provider: ProviderKind,
    pub email: String,
    pub host: String,
    pub port: u16,
    pub use_tls: bool,
    pub auth: ImapAuth,
    pub proxy: Option<ProxyConfig>,
}

async fn discover_mailbox_name<T: Transport>(
    session: &mut Session<T>,
    folder: FolderKind,
) -> Result<Option<String>, Error> {
    if folder == FolderKind::Inbox {
        return Ok(Some("INBOX".into()));
    }
    let names = session
        .list(Some(""), Some("*"))
        .await?
        .try_collect::<Vec<_>>()
        .await?;
    let mut selectable = names
        .iter()
        .filter(|n| !n.attributes().contains(&NameAttribute::NoSelect));
    let candidate = selectable
        .clone()
        .find(|n| {
            n.attributes()
                .iter()
                .any(|attr| matches_attribute(folder, attr))
        })
        .or_else(|| selectable.find(|n| matches_name(folder, n.name())));
    Ok(candidate.map(|n| n.name().to_owned()))
}

/// Open a mailbox in read-write mode (SELECT). Used ONLY for explicit user delete actions.
async fn select_mailbox_rw<T: Transport>(
    session: &mut Session<T>,
    folder: FolderKind,
    cached_remote_mailbox: Option<&str>,
) -> Result<Option<(String, Mailbox)>, Error> {
    if folder == FolderKind::Inbox {
        return Ok(Some(("INBOX".into(), session.select("INBOX").await?)));
    }
    if let Some(name) = cached_remote_mailbox.filter(|s| !s.is_empty()) {
        if let Ok(mailbox) = session.select(name).await {
            return Ok(Some((name.to_owned(), mailbox)));
        }
    }
    let Some(name) = discover_mailbox_name(session, folder).await? else {
        return Ok(None);
    };
    match session.select(&name).await {
        Ok(mailbox) => Ok(Some((name, mailbox))),
        Err(Error::No(message)) => {
            let lower = message.to_ascii_lowercase();
            if [
                "nonexistent",
                "not found",
                "doesn't exist",
                "does not exist",
                "no such mailbox",
                "不存在",
            ]
            .iter()
            .any(|hint| lower.contains(hint))
            {
                Ok(None)
            } else {
                Err(Error::No(message))
            }
        }
        Err(err) => Err(err),
    }
}

async fn mark_deleted_and_expunge<T: Transport>(
    session: &mut Session<T>,
    uid_str: &str,
    has_uidplus: bool,
) -> Result<(), Error> {
    {
        let stream = session
            .uid_store(uid_str, "+FLAGS.SILENT (\\Deleted)")
            .await?;
        futures::pin_mut!(stream);
        while stream.try_next().await?.is_some() {}
    }
    if has_uidplus {
        let stream = session.uid_expunge(uid_str).await?;
        futures::pin_mut!(stream);
        while stream.try_next().await?.is_some() {}
    } else {
        let stream = session.expunge().await?;
        futures::pin_mut!(stream);
        while stream.try_next().await?.is_some() {}
    }
    Ok(())
}

async fn delete_or_trash_on_client<T: Transport>(
    client: Client<T>,
    p: &ImapDeleteParams,
) -> AppResult<DeleteMode> {
    let mut session = login(client, p.provider, &p.email, &p.auth).await?;
    let protocol_error = |e| diagnostic(p.provider, e, false);
    let result = async {
        let (source_mailbox, mailbox) =
            select_mailbox_rw(&mut session, p.folder, p.cached_remote_mailbox.as_deref())
                .await
                .map_err(protocol_error)?
                .ok_or_else(|| AppError::NotFound("邮件文件夹不存在".into()))?;
        if p.uid == 0 || (p.uid_validity != 0 && mailbox.uid_validity != Some(p.uid_validity)) {
            return Err(AppError::Imap("邮件 UID 已变化，请刷新后再删除".into()));
        }

        let caps = session.capabilities().await.map_err(protocol_error)?;
        let has_move = caps.has_str("MOVE");
        let has_uidplus = caps.has_str("UIDPLUS");
        let uid_str = p.uid.to_string();

        if p.folder == FolderKind::Trash {
            mark_deleted_and_expunge(&mut session, &uid_str, has_uidplus)
                .await
                .map_err(protocol_error)?;
            return Ok(DeleteMode::DeletedPermanently);
        }

        // Resolve Trash mailbox name using LIST (never EXAMINE/SELECT, which would deselect source).
        let mut used_cache = false;
        let trash_mailbox = if let Some(cached) =
            p.cached_trash_mailbox.as_deref().filter(|s| !s.is_empty())
        {
            used_cache = true;
            Some(cached.to_owned())
        } else {
            discover_mailbox_name(&mut session, FolderKind::Trash)
                .await
                .map_err(protocol_error)?
        };

        let mut target_trash = trash_mailbox.filter(|name| name != &source_mailbox);
        if let Some(trash_name) = target_trash.clone() {
            if has_move {
                match session.uid_mv(&uid_str, &trash_name).await {
                    Ok(()) => return Ok(DeleteMode::MovedToTrash),
                    Err(Error::No(_)) if used_cache => {
                        // Cached Trash mailbox may be stale; rediscover once via LIST.
                        target_trash = discover_mailbox_name(&mut session, FolderKind::Trash)
                            .await
                            .map_err(protocol_error)?
                            .filter(|name| name != &source_mailbox);
                        if let Some(fresh_trash) = target_trash {
                            session
                                .uid_mv(&uid_str, &fresh_trash)
                                .await
                                .map_err(protocol_error)?;
                            return Ok(DeleteMode::MovedToTrash);
                        }
                    }
                    Err(err) => return Err(protocol_error(err)),
                }
            } else {
                match session.uid_copy(&uid_str, &trash_name).await {
                    Ok(()) => {
                        mark_deleted_and_expunge(&mut session, &uid_str, has_uidplus)
                            .await
                            .map_err(protocol_error)?;
                        return Ok(DeleteMode::MovedToTrash);
                    }
                    Err(Error::No(_)) if used_cache => {
                        target_trash = discover_mailbox_name(&mut session, FolderKind::Trash)
                            .await
                            .map_err(protocol_error)?
                            .filter(|name| name != &source_mailbox);
                        if let Some(fresh_trash) = target_trash {
                            session
                                .uid_copy(&uid_str, &fresh_trash)
                                .await
                                .map_err(protocol_error)?;
                            mark_deleted_and_expunge(&mut session, &uid_str, has_uidplus)
                                .await
                                .map_err(protocol_error)?;
                            return Ok(DeleteMode::MovedToTrash);
                        }
                    }
                    Err(err) => return Err(protocol_error(err)),
                }
            }
        }

        // Rare server with no Trash mailbox: mark \Deleted + EXPUNGE cleanly.
        mark_deleted_and_expunge(&mut session, &uid_str, has_uidplus)
            .await
            .map_err(protocol_error)?;
        Ok(DeleteMode::DeletedPermanently)
    }
    .await;
    let logout = session.logout().await;
    let mode = result?;
    let _ = logout;
    Ok(mode)
}

/// Explicitly move a message to Trash (or permanently delete if already in Trash).
pub async fn delete_or_trash_imap_message(params: &ImapDeleteParams) -> AppResult<DeleteMode> {
    timeout(Duration::from_secs(90), async {
        let client = connect(
            &params.host,
            params.port,
            params.use_tls,
            params.proxy.as_ref(),
        )
        .await?;
        delete_or_trash_on_client(client, params).await
    })
    .await
    .map_err(|_| AppError::Network("删除邮件超时，请检查网络和代理设置".into()))?
}

pub struct ImapRestoreParams {
    pub target_folder: FolderKind,
    pub cached_trash_mailbox: Option<String>,
    pub cached_target_mailbox: Option<String>,
    pub uid_validity: u32,
    pub uid: u32,
    pub provider: ProviderKind,
    pub email: String,
    pub host: String,
    pub port: u16,
    pub use_tls: bool,
    pub auth: ImapAuth,
    pub proxy: Option<ProxyConfig>,
}

async fn restore_on_client<T: Transport>(
    client: Client<T>,
    p: &ImapRestoreParams,
) -> AppResult<FolderKind> {
    let mut session = login(client, p.provider, &p.email, &p.auth).await?;
    let protocol_error = |e| diagnostic(p.provider, e, false);
    let result = async {
        let (trash_mailbox, mailbox) = select_mailbox_rw(
            &mut session,
            FolderKind::Trash,
            p.cached_trash_mailbox.as_deref(),
        )
        .await
        .map_err(protocol_error)?
        .ok_or_else(|| AppError::NotFound("回收站文件夹不存在".into()))?;
        if p.uid == 0 || (p.uid_validity != 0 && mailbox.uid_validity != Some(p.uid_validity)) {
            return Err(AppError::Imap("邮件 UID 已变化，请刷新后再放回原处".into()));
        }

        let caps = session.capabilities().await.map_err(protocol_error)?;
        let has_move = caps.has_str("MOVE");
        let has_uidplus = caps.has_str("UIDPLUS");
        let uid_str = p.uid.to_string();

        let desired_folder = if p.target_folder == FolderKind::Trash {
            FolderKind::Inbox
        } else {
            p.target_folder
        };

        let mut used_cache = false;
        let (restored_folder, target_name) = if desired_folder == FolderKind::Inbox {
            (FolderKind::Inbox, "INBOX".to_owned())
        } else if let Some(cached) = p
            .cached_target_mailbox
            .as_deref()
            .filter(|s| !s.is_empty() && *s != trash_mailbox.as_str())
        {
            used_cache = true;
            (desired_folder, cached.to_owned())
        } else if let Some(discovered) = discover_mailbox_name(&mut session, desired_folder)
            .await
            .map_err(protocol_error)?
            .filter(|name| name != &trash_mailbox)
        {
            (desired_folder, discovered)
        } else {
            (FolderKind::Inbox, "INBOX".to_owned())
        };

        if has_move {
            match session.uid_mv(&uid_str, &target_name).await {
                Ok(()) => return Ok(restored_folder),
                Err(Error::No(_)) if used_cache => {
                    let (fallback_folder, fallback_name) =
                        match discover_mailbox_name(&mut session, desired_folder)
                            .await
                            .map_err(protocol_error)?
                            .filter(|name| name != &trash_mailbox)
                        {
                            Some(fresh) => (desired_folder, fresh),
                            None => (FolderKind::Inbox, "INBOX".to_owned()),
                        };
                    session
                        .uid_mv(&uid_str, &fallback_name)
                        .await
                        .map_err(protocol_error)?;
                    return Ok(fallback_folder);
                }
                Err(err) => return Err(protocol_error(err)),
            }
        } else {
            match session.uid_copy(&uid_str, &target_name).await {
                Ok(()) => {
                    mark_deleted_and_expunge(&mut session, &uid_str, has_uidplus)
                        .await
                        .map_err(protocol_error)?;
                    return Ok(restored_folder);
                }
                Err(Error::No(_)) if used_cache => {
                    let (fallback_folder, fallback_name) =
                        match discover_mailbox_name(&mut session, desired_folder)
                            .await
                            .map_err(protocol_error)?
                            .filter(|name| name != &trash_mailbox)
                        {
                            Some(fresh) => (desired_folder, fresh),
                            None => (FolderKind::Inbox, "INBOX".to_owned()),
                        };
                    session
                        .uid_copy(&uid_str, &fallback_name)
                        .await
                        .map_err(protocol_error)?;
                    mark_deleted_and_expunge(&mut session, &uid_str, has_uidplus)
                        .await
                        .map_err(protocol_error)?;
                    return Ok(fallback_folder);
                }
                Err(err) => return Err(protocol_error(err)),
            }
        }
    }
    .await;
    let logout = session.logout().await;
    let restored = result?;
    let _ = logout;
    Ok(restored)
}

/// Restore a message from Trash back to its target folder (falling back to INBOX if unavailable).
pub async fn restore_imap_message(params: &ImapRestoreParams) -> AppResult<FolderKind> {
    timeout(Duration::from_secs(90), async {
        let client = connect(
            &params.host,
            params.port,
            params.use_tls,
            params.proxy.as_ref(),
        )
        .await?;
        restore_on_client(client, params).await
    })
    .await
    .map_err(|_| AppError::Network("放回原处超时，请检查网络和代理设置".into()))?
}

pub struct ImapEmptyTrashParams {
    pub cached_trash_mailbox: Option<String>,
    pub provider: ProviderKind,
    pub email: String,
    pub host: String,
    pub port: u16,
    pub use_tls: bool,
    pub auth: ImapAuth,
    pub proxy: Option<ProxyConfig>,
}

async fn empty_trash_on_client<T: Transport>(
    client: Client<T>,
    p: &ImapEmptyTrashParams,
) -> AppResult<u32> {
    let mut session = login(client, p.provider, &p.email, &p.auth).await?;
    let protocol_error = |e| diagnostic(p.provider, e, false);
    let result: AppResult<u32> = async {
        let Some((_trash_mailbox, mailbox)) = select_mailbox_rw(
            &mut session,
            FolderKind::Trash,
            p.cached_trash_mailbox.as_deref(),
        )
        .await
        .map_err(protocol_error)?
        else {
            return Ok(0);
        };
        if mailbox.exists == 0 {
            return Ok(0);
        }
        {
            let stream = session
                .store("1:*", "+FLAGS.SILENT (\\Deleted)")
                .await
                .map_err(protocol_error)?;
            futures::pin_mut!(stream);
            while stream.try_next().await.map_err(protocol_error)?.is_some() {}
        }
        {
            let stream = session.expunge().await.map_err(protocol_error)?;
            futures::pin_mut!(stream);
            while stream.try_next().await.map_err(protocol_error)?.is_some() {}
        }
        Ok(mailbox.exists)
    }
    .await;
    let logout = session.logout().await;
    let count = result?;
    let _ = logout;
    Ok(count)
}

/// Permanently empty all messages in the remote Trash mailbox.
pub async fn empty_imap_trash(params: &ImapEmptyTrashParams) -> AppResult<u32> {
    timeout(Duration::from_secs(90), async {
        let client = connect(
            &params.host,
            params.port,
            params.use_tls,
            params.proxy.as_ref(),
        )
        .await?;
        empty_trash_on_client(client, params).await
    })
    .await
    .map_err(|_| AppError::Network("清空回收站超时，请检查网络和代理设置".into()))?
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::{
        io::{AsyncBufReadExt, AsyncWriteExt, BufReader},
        net::TcpListener,
    };

    #[test]
    fn sasl_xoauth2() {
        let mut auth = &XOAuth2Auth {
            user: "u@test",
            access_token: "token",
        };
        assert_eq!(
            auth.process(b""),
            "user=u@test\x01auth=Bearer token\x01\x01"
        );
        assert_eq!(auth.process(b"error"), "");
    }

    #[test]
    fn capped_sequences_and_uids() {
        assert_eq!(sequence_range(80, 30), "51:80");
        assert_eq!(sequence_range(3, 30), "1:3");
        assert_eq!(sequence_range(5, 1), "5:5");
        assert_eq!(newest_uids(vec![9, 5, 5, 7, 13, 9, 4], 5, 2), "9,13");
        assert_eq!(newest_uids(vec![2, 3], 3, 12), "");
    }

    #[test]
    fn provider_hints_without_server_echo() {
        for (provider, hint) in [
            (ProviderKind::Netease163, "Unsafe Login"),
            (ProviderKind::Netease126, "网易"),
            (ProviderKind::Qq, "授权码"),
            (ProviderKind::Gmail, "应用专用密码"),
            (ProviderKind::Outlook, "OAuth"),
        ] {
            let error = diagnostic(provider, Error::No("sensitive".into()), false).to_string();
            assert!(error.contains(hint) && !error.contains("sensitive"));
        }
        assert!(
            diagnostic(ProviderKind::Custom, Error::ConnectionLost, false)
                .to_string()
                .contains("代理")
        );
    }

    #[tokio::test]
    async fn starttls_refusal_stops_before_login() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = tokio::spawn(async move {
            let mut socket = BufReader::new(listener.accept().await.unwrap().0);
            socket.write_all(b"* OK ready\r\n").await.unwrap();
            let mut line = String::new();
            socket.read_line(&mut line).await.unwrap();
            let (tag, command) = line.trim_end().split_once(' ').unwrap();
            assert_eq!(command, "STARTTLS");
            socket
                .write_all(format!("{tag} NO TLS unavailable\r\n").as_bytes())
                .await
                .unwrap();
            line.clear();
            assert_eq!(socket.read_line(&mut line).await.unwrap(), 0);
        });
        let result = test_imap_connection(
            ProviderKind::Custom,
            "u@test",
            "127.0.0.1",
            port,
            false,
            ImapAuth::Password("test".into()),
            None,
        )
        .await;
        assert!(result.unwrap_err().to_string().contains("STARTTLS"));
        server.await.unwrap();
    }

    async fn mock_sync(
        previous: Option<(u32, u32)>,
        exists: u32,
        next: u32,
        fetches: Vec<(&'static str, String)>,
    ) -> ImapSyncResult {
        let mut commands = vec![(
            "EXAMINE \"INBOX\"",
            format!(
                "* {exists} EXISTS\r\n* OK [UIDVALIDITY 9] valid\r\n* OK [UIDNEXT {next}] next\r\n"
            ),
        )];
        commands.extend(fetches);
        mock_folder(FolderKind::Inbox, None, previous, commands).await
    }

    async fn mock_server(
        fetches: Vec<(&'static str, String)>,
    ) -> (Client<TcpStream>, tokio::task::JoinHandle<()>) {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let mut socket = BufReader::new(listener.accept().await.unwrap().0);
            socket.write_all(b"* OK ready\r\n").await.unwrap();
            let mut commands = vec![
                ("LOGIN \"u@test\" \"test\"", String::new()),
                (
                    concat!(
                        "ID (\"name\" \"MailDock\" \"version\" \"0.1.0\" ",
                        "\"vendor\" \"MailDock\" \"support-email\" \"support@maildock.local\")"
                    ),
                    "* ID (\"name\" \"test\")\r\n".into(),
                ),
            ];
            commands.extend(fetches);
            commands.push(("LOGOUT", "* BYE logout\r\n".into()));
            for (expected, data) in commands {
                let mut line = String::new();
                socket.read_line(&mut line).await.unwrap();
                let (tag, command) = line.trim_end().split_once(' ').unwrap();
                assert_eq!(command, expected);
                let response = if data.starts_with("NO ") {
                    format!("{tag} {data}\r\n")
                } else {
                    format!("{data}{tag} OK done\r\n")
                };
                socket.write_all(response.as_bytes()).await.unwrap();
            }
        });
        let mut client = Client::new(TcpStream::connect(addr).await.unwrap());
        greeting(&mut client).await.unwrap();
        (client, server)
    }

    async fn mock_folder(
        folder: FolderKind,
        cached: Option<&str>,
        previous: Option<(u32, u32)>,
        fetches: Vec<(&'static str, String)>,
    ) -> ImapSyncResult {
        let (client, server) = mock_server(fetches).await;
        let params = ImapFetchParams {
            folder,
            cached_remote_mailbox: cached.map(str::to_owned),
            account_id: "acct".into(),
            provider: ProviderKind::Netease163,
            email: "u@test".into(),
            host: "localhost".into(),
            port: 993,
            use_tls: true,
            auth: ImapAuth::Password("test".into()),
            proxy: None,
            prev_uid_validity: previous.map(|p| p.0),
            prev_last_uid: previous.map(|p| p.1),
            max_messages: 2,
            max_cid_expand_bytes: 1024,
        };
        let res = timeout(Duration::from_secs(5), sync_folder(client, &params))
            .await
            .unwrap();
        server.await.unwrap();
        res.unwrap()
    }

    #[tokio::test]
    async fn attachment_fetch_is_read_only_and_checks_uid_validity() {
        let raw="Subject: download\r\nContent-Type: application/pdf\r\nContent-Disposition: attachment; filename=one.pdf\r\n\r\nexample";
        for valid in [false, true] {
            let mut commands = vec![(
                "EXAMINE \"Sent Items\"",
                "* 1 EXISTS\r\n* OK [UIDVALIDITY 9] valid\r\n".into(),
            )];
            if valid {
                commands.push((
                    "UID FETCH 42 (UID BODY.PEEK[])",
                    format!("* 1 FETCH (UID 42 BODY[] {{{}}}\r\n{raw})\r\n", raw.len()),
                ));
            }
            let (client, server) = mock_server(commands).await;
            let params = ImapAttachmentFetchParams {
                folder: FolderKind::Sent,
                cached_remote_mailbox: Some("Sent Items".into()),
                uid_validity: if valid { 9 } else { 8 },
                uid: 42,
                provider: ProviderKind::Netease163,
                email: "u@test".into(),
                host: "localhost".into(),
                port: 993,
                use_tls: true,
                auth: ImapAuth::Password("test".into()),
                proxy: None,
            };
            let result = timeout(
                Duration::from_secs(5),
                fetch_attachment_message(client, &params),
            )
            .await
            .unwrap();
            server.await.unwrap();
            if valid {
                assert_eq!(result.unwrap(), raw.as_bytes());
            } else {
                assert!(matches!(result, Err(AppError::Imap(_))));
            }
        }
    }

    fn body(uid: u32) -> String {
        let raw = "Subject: Example\r\n\r\nYour OTP is 123456.";
        format!("* 2 FETCH (UID {uid} INTERNALDATE \"01-Jan-2020 00:00:00 +0000\" BODY[] {{{}}}\r\n{raw})\r\n",raw.len())
    }

    #[tokio::test]
    async fn special_use_precedes_name_and_stale_cache() {
        for (folder, attr, alias) in [
            (FolderKind::Junk, "\\Junk", "[Gmail]/Spam"),
            (FolderKind::Sent, "\\Sent", "Sent Items"),
            (FolderKind::Drafts, "\\Drafts", "Draft"),
            (FolderKind::Trash, "\\Trash", "[Gmail]/Trash"),
        ] {
            let list =
                format!("* LIST () \"/\" \"{alias}\"\r\n* LIST ({attr}) \"/\" \"Localized\"\r\n");
            let result = mock_folder(
                folder,
                Some("Old"),
                Some((9, 123)),
                vec![
                    ("EXAMINE \"Old\"", "NO Mailbox not found".into()),
                    ("LIST \"\" *", list),
                    (
                        "EXAMINE \"Localized\"",
                        "* 1 EXISTS\r\n* OK [UIDVALIDITY 9] valid\r\n".into(),
                    ),
                    ("FETCH 1:1 (UID INTERNALDATE BODY.PEEK[])", body(5)),
                ],
            )
            .await;
            assert_eq!(result.resolved_mailbox.as_deref(), Some("Localized"));
            assert!(result.uid_validity_changed);
            assert_eq!(result.messages[0].folder, folder);
        }
    }

    #[test]
    fn localized_names() {
        for (folder, names) in [
            (
                FolderKind::Junk,
                ["[Gmail]/Spam", "&V4NXPpCuTvY-", "垃圾邮件"].as_slice(),
            ),
            (
                FolderKind::Sent,
                ["[Gmail]/Sent Mail", "&XfJT0ZAB-", "已发送"].as_slice(),
            ),
            (
                FolderKind::Drafts,
                ["[Gmail]/Drafts", "&g0l6P3ux-", "草稿箱"].as_slice(),
            ),
            (
                FolderKind::Trash,
                [
                    "Trash",
                    "Deleted",
                    "Deleted Items",
                    "Deleted Messages",
                    "[Gmail]/Trash",
                    "[Gmail]/Bin",
                    "Bin",
                    "&XfJSIJZk-",
                    "已删除",
                    "已删除邮件",
                    "回收站",
                    "废纸篓",
                ]
                .as_slice(),
            ),
        ] {
            for name in names {
                assert!(matches_name(folder, name), "{folder:?} should match {name}");
            }
            assert!(!matches_name(folder, "INBOX"));
        }
        assert!(!matches_name(FolderKind::Trash, "回收站/child"));
        assert!(!matches_name(FolderKind::Trash, "&XfJSIJZk-/child"));
    }

    #[tokio::test]
    async fn trash_discovery_aliases_and_missing_silent_empty() {
        for (list_line, expected_mailbox) in [
            ("* LIST (\\Trash) \"/\" \"ServerBin\"\r\n", "ServerBin"),
            ("* LIST () \"/\" \"&XfJSIJZk-\"\r\n", "&XfJSIJZk-"),
            ("* LIST () \"/\" \"[Gmail]/Trash\"\r\n", "[Gmail]/Trash"),
            ("* LIST () \"/\" \"已删除邮件\"\r\n", "已删除邮件"),
        ] {
            let examine_cmd: &'static str =
                Box::leak(format!("EXAMINE \"{expected_mailbox}\"").into_boxed_str());
            let result = mock_folder(
                FolderKind::Trash,
                None,
                None,
                vec![
                    ("LIST \"\" *", list_line.into()),
                    (
                        examine_cmd,
                        "* 1 EXISTS\r\n* OK [UIDVALIDITY 7] valid\r\n".into(),
                    ),
                    ("FETCH 1:1 (UID INTERNALDATE BODY.PEEK[])", body(11)),
                ],
            )
            .await;
            assert_eq!(result.resolved_mailbox.as_deref(), Some(expected_mailbox));
            assert_eq!(result.messages.len(), 1);
            assert_eq!(result.messages[0].folder, FolderKind::Trash);
            assert_eq!(result.messages[0].id, "acct:trash:7:11");
        }

        // Missing Trash folder on server returns silent empty result with no error.
        let missing = mock_folder(
            FolderKind::Trash,
            None,
            None,
            vec![(
                "LIST \"\" *",
                "* LIST (\\Noselect \\Trash) \"/\" \"Trash\"\r\n* LIST () \"/\" \"INBOX\"\r\n"
                    .into(),
            )],
        )
        .await;
        assert!(missing.resolved_mailbox.is_none());
        assert!(missing.messages.is_empty());
    }

    #[tokio::test]
    async fn cached_and_missing_mailboxes() {
        let cached = mock_folder(
            FolderKind::Junk,
            Some("Spam"),
            None,
            vec![("EXAMINE \"Spam\"", "* 0 EXISTS\r\n".into())],
        )
        .await;
        assert_eq!(cached.resolved_mailbox.as_deref(), Some("Spam"));
        let missing = mock_folder(
            FolderKind::Junk,
            None,
            None,
            vec![(
                "LIST \"\" *",
                "* LIST (\\Noselect) \"/\" \"Spam\"\r\n* LIST () \"/\" \"INBOX\"\r\n".into(),
            )],
        )
        .await;
        assert!(missing.resolved_mailbox.is_none() && missing.messages.is_empty());
        let gone = mock_folder(
            FolderKind::Junk,
            None,
            None,
            vec![
                ("LIST \"\" *", "* LIST () \"/\" \"Spam\"\r\n".into()),
                ("EXAMINE \"Spam\"", "NO Mailbox not found".into()),
            ],
        )
        .await;
        assert!(gone.resolved_mailbox.is_none() && gone.messages.is_empty());
    }

    #[tokio::test]
    async fn read_only_with_id_and_uid_reset() {
        let res = mock_sync(
            Some((8, 100)),
            3,
            43,
            vec![("FETCH 2:3 (UID INTERNALDATE BODY.PEEK[])", body(42))],
        )
        .await;
        assert!(res.uid_validity_changed);
        assert_eq!(res.last_uid, Some(42));
        assert_eq!(res.messages[0].id, "acct:inbox:9:42");
        assert_eq!(res.messages[0].date_ts, 1577836800);
        assert_eq!(res.messages[0].otp_code.as_deref(), Some("123456"));
    }

    #[tokio::test]
    async fn incremental_and_fast_paths() {
        let previous = Some((9, 41));
        for exists in [0, 5] {
            let res = mock_sync(previous, exists, 42, vec![]).await;
            assert!(res.messages.is_empty());
            assert_eq!(res.last_uid, Some(41));
        }
        let res = mock_sync(
            previous,
            5,
            46,
            vec![
                (
                    "UID FETCH 42:* UID",
                    "* 1 FETCH (UID 42)\r\n* 2 FETCH (UID 44)\r\n* 3 FETCH (UID 45)\r\n".into(),
                ),
                (
                    "UID FETCH 44,45 (UID INTERNALDATE BODY.PEEK[])",
                    body(45) + &body(44),
                ),
            ],
        )
        .await;
        assert_eq!(res.last_uid, Some(45));
        assert_eq!(res.messages.len(), 2);
    }

    fn delete_params(
        folder: FolderKind,
        cached_remote_mailbox: Option<&str>,
        cached_trash_mailbox: Option<&str>,
        uid_validity: u32,
        uid: u32,
    ) -> ImapDeleteParams {
        ImapDeleteParams {
            folder,
            cached_remote_mailbox: cached_remote_mailbox.map(str::to_owned),
            cached_trash_mailbox: cached_trash_mailbox.map(str::to_owned),
            uid_validity,
            uid,
            provider: ProviderKind::Netease163,
            email: "u@test".into(),
            host: "localhost".into(),
            port: 993,
            use_tls: true,
            auth: ImapAuth::Password("test".into()),
            proxy: None,
        }
    }

    #[tokio::test]
    async fn delete_moves_to_trash_via_uid_move_when_supported() {
        let commands = vec![
            (
                "SELECT \"INBOX\"",
                "* 3 EXISTS\r\n* OK [UIDVALIDITY 9] valid\r\n".into(),
            ),
            (
                "CAPABILITY",
                "* CAPABILITY IMAP4rev1 MOVE UIDPLUS\r\n".into(),
            ),
            ("LIST \"\" *", "* LIST (\\Trash) \"/\" \"Deleted Messages\"\r\n".into()),
            ("UID MOVE 42 \"Deleted Messages\"", String::new()),
        ];
        let (client, server) = mock_server(commands).await;
        let mode = timeout(
            Duration::from_secs(5),
            delete_or_trash_on_client(client, &delete_params(FolderKind::Inbox, None, None, 9, 42)),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(mode, DeleteMode::MovedToTrash);
    }

    #[tokio::test]
    async fn delete_moves_to_trash_via_copy_store_expunge_fallback() {
        let commands = vec![
            (
                "SELECT \"INBOX\"",
                "* 3 EXISTS\r\n* OK [UIDVALIDITY 9] valid\r\n".into(),
            ),
            ("CAPABILITY", "* CAPABILITY IMAP4rev1 UIDPLUS\r\n".into()),
            ("UID COPY 42 \"Trash\"", String::new()),
            ("UID STORE 42 +FLAGS.SILENT (\\Deleted)", String::new()),
            ("UID EXPUNGE 42", "* 1 EXPUNGE\r\n".into()),
        ];
        let (client, server) = mock_server(commands).await;
        let mode = timeout(
            Duration::from_secs(5),
            delete_or_trash_on_client(
                client,
                &delete_params(FolderKind::Inbox, None, Some("Trash"), 9, 42),
            ),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(mode, DeleteMode::MovedToTrash);
    }

    #[tokio::test]
    async fn delete_in_trash_permanently_expunges() {
        let commands = vec![
            (
                "SELECT \"Deleted Items\"",
                "* 1 EXISTS\r\n* OK [UIDVALIDITY 12] valid\r\n".into(),
            ),
            ("CAPABILITY", "* CAPABILITY IMAP4rev1 UIDPLUS\r\n".into()),
            ("UID STORE 99 +FLAGS.SILENT (\\Deleted)", String::new()),
            ("UID EXPUNGE 99", "* 1 EXPUNGE\r\n".into()),
        ];
        let (client, server) = mock_server(commands).await;
        let mode = timeout(
            Duration::from_secs(5),
            delete_or_trash_on_client(
                client,
                &delete_params(FolderKind::Trash, Some("Deleted Items"), None, 12, 99),
            ),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(mode, DeleteMode::DeletedPermanently);
    }

    #[tokio::test]
    async fn delete_refuses_on_uidvalidity_mismatch() {
        let commands = vec![(
            "SELECT \"INBOX\"",
            "* 3 EXISTS\r\n* OK [UIDVALIDITY 10] valid\r\n".into(),
        )];
        let (client, server) = mock_server(commands).await;
        let err = timeout(
            Duration::from_secs(5),
            delete_or_trash_on_client(client, &delete_params(FolderKind::Inbox, None, None, 9, 42)),
        )
        .await
        .unwrap()
        .unwrap_err();
        server.await.unwrap();
        assert!(matches!(err, AppError::Imap(_)));
        assert!(err.to_string().contains("UID"));
    }

    fn restore_params(
        target_folder: FolderKind,
        cached_trash_mailbox: Option<&str>,
        cached_target_mailbox: Option<&str>,
        uid_validity: u32,
        uid: u32,
    ) -> ImapRestoreParams {
        ImapRestoreParams {
            target_folder,
            cached_trash_mailbox: cached_trash_mailbox.map(str::to_owned),
            cached_target_mailbox: cached_target_mailbox.map(str::to_owned),
            uid_validity,
            uid,
            provider: ProviderKind::Netease163,
            email: "u@test".into(),
            host: "localhost".into(),
            port: 993,
            use_tls: true,
            auth: ImapAuth::Password("test".into()),
            proxy: None,
        }
    }

    fn empty_trash_params(cached_trash_mailbox: Option<&str>) -> ImapEmptyTrashParams {
        ImapEmptyTrashParams {
            cached_trash_mailbox: cached_trash_mailbox.map(str::to_owned),
            provider: ProviderKind::Netease163,
            email: "u@test".into(),
            host: "localhost".into(),
            port: 993,
            use_tls: true,
            auth: ImapAuth::Password("test".into()),
            proxy: None,
        }
    }

    #[tokio::test]
    async fn restore_moves_from_trash_via_uid_move() {
        let commands = vec![
            (
                "SELECT \"Deleted Messages\"",
                "* 2 EXISTS\r\n* OK [UIDVALIDITY 15] valid\r\n".into(),
            ),
            (
                "CAPABILITY",
                "* CAPABILITY IMAP4rev1 MOVE UIDPLUS\r\n".into(),
            ),
            ("LIST \"\" *", "* LIST (\\Junk) \"/\" \"Spam\"\r\n".into()),
            ("UID MOVE 77 \"Spam\"", String::new()),
        ];
        let (client, server) = mock_server(commands).await;
        let restored = timeout(
            Duration::from_secs(5),
            restore_on_client(
                client,
                &restore_params(FolderKind::Junk, Some("Deleted Messages"), None, 15, 77),
            ),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(restored, FolderKind::Junk);
    }

    #[tokio::test]
    async fn restore_falls_back_to_inbox_when_target_unavailable() {
        let commands = vec![
            (
                "SELECT \"Trash\"",
                "* 1 EXISTS\r\n* OK [UIDVALIDITY 15] valid\r\n".into(),
            ),
            (
                "CAPABILITY",
                "* CAPABILITY IMAP4rev1 MOVE UIDPLUS\r\n".into(),
            ),
            ("LIST \"\" *", "* LIST (\\Trash) \"/\" \"Trash\"\r\n".into()),
            ("UID MOVE 77 \"INBOX\"", String::new()),
        ];
        let (client, server) = mock_server(commands).await;
        let restored = timeout(
            Duration::from_secs(5),
            restore_on_client(
                client,
                &restore_params(FolderKind::Junk, Some("Trash"), None, 15, 77),
            ),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(restored, FolderKind::Inbox);
    }

    #[tokio::test]
    async fn restore_uses_copy_store_expunge_when_move_unsupported() {
        let commands = vec![
            (
                "SELECT \"Trash\"",
                "* 2 EXISTS\r\n* OK [UIDVALIDITY 15] valid\r\n".into(),
            ),
            ("CAPABILITY", "* CAPABILITY IMAP4rev1 UIDPLUS\r\n".into()),
            ("UID COPY 77 \"INBOX\"", String::new()),
            ("UID STORE 77 +FLAGS.SILENT (\\Deleted)", String::new()),
            ("UID EXPUNGE 77", "* 1 EXPUNGE\r\n".into()),
        ];
        let (client, server) = mock_server(commands).await;
        let restored = timeout(
            Duration::from_secs(5),
            restore_on_client(
                client,
                &restore_params(FolderKind::Inbox, Some("Trash"), None, 15, 77),
            ),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(restored, FolderKind::Inbox);
    }

    #[tokio::test]
    async fn restore_refuses_on_uidvalidity_mismatch() {
        let commands = vec![(
            "SELECT \"Trash\"",
            "* 2 EXISTS\r\n* OK [UIDVALIDITY 20] valid\r\n".into(),
        )];
        let (client, server) = mock_server(commands).await;
        let err = timeout(
            Duration::from_secs(5),
            restore_on_client(
                client,
                &restore_params(FolderKind::Inbox, Some("Trash"), None, 15, 77),
            ),
        )
        .await
        .unwrap()
        .unwrap_err();
        server.await.unwrap();
        assert!(matches!(err, AppError::Imap(_)));
        assert!(err.to_string().contains("放回原处"));
    }

    #[tokio::test]
    async fn empty_trash_marks_deleted_and_expunges() {
        let commands = vec![
            (
                "SELECT \"Deleted Items\"",
                "* 5 EXISTS\r\n* OK [UIDVALIDITY 12] valid\r\n".into(),
            ),
            ("STORE 1:* +FLAGS.SILENT (\\Deleted)", String::new()),
            ("EXPUNGE", "* 1 EXPUNGE\r\n".into()),
        ];
        let (client, server) = mock_server(commands).await;
        let deleted = timeout(
            Duration::from_secs(5),
            empty_trash_on_client(client, &empty_trash_params(Some("Deleted Items"))),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(deleted, 5);
    }

    #[tokio::test]
    async fn empty_trash_returns_zero_when_empty_or_missing() {
        let empty_commands = vec![(
            "SELECT \"Trash\"",
            "* 0 EXISTS\r\n* OK [UIDVALIDITY 12] valid\r\n".into(),
        )];
        let (client, server) = mock_server(empty_commands).await;
        let deleted = timeout(
            Duration::from_secs(5),
            empty_trash_on_client(client, &empty_trash_params(Some("Trash"))),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(deleted, 0);

        let missing_commands = vec![("LIST \"\" *", "* LIST () \"/\" \"INBOX\"\r\n".into())];
        let (client, server) = mock_server(missing_commands).await;
        let deleted = timeout(
            Duration::from_secs(5),
            empty_trash_on_client(client, &empty_trash_params(None)),
        )
        .await
        .unwrap()
        .unwrap();
        server.await.unwrap();
        assert_eq!(deleted, 0);
    }
}
