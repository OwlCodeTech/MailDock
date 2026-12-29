use super::{
    parser::parse_raw_email,
    proxy::{connect_tcp, upgrade_tls},
};
use crate::{
    error::{AppError, AppResult},
    models::{AccountSecret, NewMessageRecord, ProviderKind, ProxyConfig, TestConnectionResult},
};
use async_imap::{
    error::Error,
    imap_proto::{Response, Status},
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
}

pub struct ImapSyncResult {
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

async fn open_inbox<T: Transport>(
    client: Client<T>,
    provider: ProviderKind,
    email: &str,
    auth: &ImapAuth,
) -> AppResult<(Session<T>, Mailbox)> {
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
    let mailbox = session
        .examine("INBOX")
        .await
        .map_err(|e| diagnostic(provider, e, false))?;
    Ok((session, mailbox))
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
        let (mut session, mailbox) = open_inbox(client, provider, email, &auth).await?;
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
        account_id: &str,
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
            let mail = parse_raw_email(raw, fallback_ts);
            self.messages.push(NewMessageRecord {
                id: format!("{}:{}:{}", account_id, self.uid_validity, uid),
                account_id: account_id.to_owned(),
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

async fn fetch_inbox<T: Transport>(
    session: &mut Session<T>,
    mbox: &Mailbox,
    p: &ImapFetchParams,
) -> Result<ImapSyncResult, Error> {
    let uid_validity = mbox.uid_validity.unwrap_or_default();
    let previous = p
        .prev_last_uid
        .filter(|_| uid_validity != 0 && p.prev_uid_validity == Some(uid_validity));
    let mut result = ImapSyncResult {
        uid_validity,
        last_uid: previous,
        inbox_total: mbox.exists,
        uid_validity_changed: p.prev_uid_validity.is_some_and(|old| old != uid_validity),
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
                .read_bodies(&p.account_id, session.uid_fetch(uids, BODIES).await?)
                .await?;
        }
    } else {
        let range = sequence_range(mbox.exists, p.max_messages);
        result
            .read_bodies(&p.account_id, session.fetch(range, BODIES).await?)
            .await?;
    }
    Ok(result)
}

async fn sync_inbox<T: Transport>(
    client: Client<T>,
    p: &ImapFetchParams,
) -> AppResult<ImapSyncResult> {
    let (mut session, mailbox) = open_inbox(client, p.provider, &p.email, &p.auth).await?;
    let result = fetch_inbox(&mut session, &mailbox, p)
        .await
        .map_err(|e| diagnostic(p.provider, e, false))?;
    session
        .logout()
        .await
        .map_err(|e| diagnostic(p.provider, e, false))?;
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
        sync_inbox(client, params).await
    })
    .await
    .map_err(|_| AppError::Network("同步超时，请检查网络和代理设置".into()))?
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
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let mut socket = BufReader::new(listener.accept().await.unwrap().0);
            socket.write_all(b"* OK ready\r\n").await.unwrap();
            let mut commands = vec![
                ("LOGIN \"u@test\" \"test\"", String::new()),
                (concat!("ID (\"name\" \"MailDock\" \"version\" \"0.1.0\" ",
                    "\"vendor\" \"MailDock\" \"support-email\" \"support@maildock.local\")"),
                    "* ID (\"name\" \"test\")\r\n".into()),
                ("EXAMINE \"INBOX\"", format!(
                    "* {exists} EXISTS\r\n* OK [UIDVALIDITY 9] valid\r\n* OK [UIDNEXT {next}] next\r\n"
                )),
            ];
            commands.extend(fetches);
            commands.push(("LOGOUT", "* BYE logout\r\n".into()));
            for (expected, data) in commands {
                let mut line = String::new();
                socket.read_line(&mut line).await.unwrap();
                let (tag, command) = line.trim_end().split_once(' ').unwrap();
                assert_eq!(command, expected);
                socket
                    .write_all(format!("{data}{tag} OK done\r\n").as_bytes())
                    .await
                    .unwrap();
            }
        });
        let params = ImapFetchParams {
            account_id: "acct".into(),
            provider: ProviderKind::Netease163,
            email: "u@test".into(),
            host: addr.ip().to_string(),
            port: addr.port(),
            use_tls: true,
            auth: ImapAuth::Password("test".into()),
            proxy: None,
            prev_uid_validity: previous.map(|p| p.0),
            prev_last_uid: previous.map(|p| p.1),
            max_messages: 2,
        };
        let mut client = Client::new(TcpStream::connect(addr).await.unwrap());
        greeting(&mut client).await.unwrap();
        let res = timeout(Duration::from_secs(5), sync_inbox(client, &params))
            .await
            .unwrap();
        server.await.unwrap();
        res.unwrap()
    }

    fn body(uid: u32) -> String {
        let raw = "Subject: Example\r\n\r\nYour OTP is 123456.";
        format!("* 2 FETCH (UID {uid} INTERNALDATE \"01-Jan-2020 00:00:00 +0000\" BODY[] {{{}}}\r\n{raw})\r\n",raw.len())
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
        assert_eq!(res.messages[0].id, "acct:9:42");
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
}
