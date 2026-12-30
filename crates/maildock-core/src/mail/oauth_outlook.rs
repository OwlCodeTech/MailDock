use super::proxy::build_http_client;
use crate::{
    error::{AppError, AppResult},
    models::{AccountSecret, ProxyConfig},
};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use chrono::Utc;
use rand::{rngs::OsRng, RngCore};
use serde::Deserialize;
use sha2::{Digest, Sha256};
use std::{
    collections::HashMap,
    sync::{Mutex, MutexGuard},
    time::{Duration, Instant},
};
use tokio::{
    io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader},
    net::{TcpListener, TcpStream},
    time::timeout,
};
use url::Url;
use uuid::Uuid;

pub const DEFAULT_TENANT: &str = "consumers";
const SCOPE: &str = "offline_access openid email https://outlook.office.com/IMAP.AccessAsUser.All https://outlook.office.com/SMTP.Send";
const SESSION_TTL: Duration = Duration::from_secs(600);

#[derive(Default)]
pub struct PendingOAuthStore {
    entries: Mutex<HashMap<String, (Instant, AccountSecret)>>,
}

impl PendingOAuthStore {
    fn active(&self) -> MutexGuard<'_, HashMap<String, (Instant, AccountSecret)>> {
        let mut entries = self.entries.lock().unwrap_or_else(|e| e.into_inner());
        entries.retain(|_, (created, _)| created.elapsed() < SESSION_TTL);
        entries
    }

    pub fn insert(&self, secret: AccountSecret) -> String {
        let id = Uuid::new_v4().to_string();
        self.active().insert(id.clone(), (Instant::now(), secret));
        id
    }

    pub fn peek(&self, session_id: &str) -> AppResult<AccountSecret> {
        self.active()
            .get(session_id)
            .map(|(_, secret)| secret.clone())
            .ok_or_else(expired_session)
    }

    pub fn take(&self, session_id: &str) -> AppResult<AccountSecret> {
        self.active()
            .remove(session_id)
            .map(|(_, secret)| secret)
            .ok_or_else(expired_session)
    }

    pub fn remove(&self, session_id: &str) {
        self.active().remove(session_id);
    }
}

fn expired_session() -> AppError {
    AppError::OAuth("授权会话不存在或已过期，请重新授权".into())
}

fn challenge(verifier: &str) -> String {
    URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()))
}

pub fn generate_pkce_pair() -> (String, String) {
    let mut bytes = [0u8; 32];
    OsRng.fill_bytes(&mut bytes);
    let verifier = URL_SAFE_NO_PAD.encode(bytes);
    let digest = challenge(&verifier);
    (verifier, digest)
}

fn tenant_name(tenant: &str) -> AppResult<&str> {
    let tenant = tenant.trim();
    if tenant.is_empty() {
        return Ok(DEFAULT_TENANT);
    }
    if !tenant.split('.').all(|part| {
        !part.is_empty() && part.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
    }) {
        return Err(AppError::Validation("Microsoft 租户名称无效".into()));
    }
    Ok(tenant)
}

pub fn build_authorize_url(
    client_id: &str,
    tenant: &str,
    redirect_uri: &str,
    state: &str,
    code_challenge: &str,
) -> AppResult<String> {
    let tenant = tenant_name(tenant)?;
    if client_id.trim().is_empty()
        || client_id
            .chars()
            .any(|c| c.is_control() || c.is_whitespace())
        || state.trim().is_empty()
        || code_challenge.trim().is_empty()
    {
        return Err(AppError::Validation(
            "Microsoft 客户端 ID 或授权参数无效".into(),
        ));
    }
    let redirect =
        Url::parse(redirect_uri).map_err(|_| AppError::Validation("授权回调地址无效".into()))?;
    if redirect_uri != "maildock://oauth/callback"
        && (redirect.scheme() != "http"
            || !matches!(redirect.host_str(), Some("localhost" | "127.0.0.1"))
            || !redirect.username().is_empty()
            || redirect.password().is_some()
            || redirect.fragment().is_some()
            || redirect.query().is_some()
            || redirect.path() != "/")
    {
        return Err(AppError::Validation("授权回调地址无效".into()));
    }
    let mut url = Url::parse(&format!(
        "https://login.microsoftonline.com/{tenant}/oauth2/v2.0/authorize"
    ))
    .map_err(|_| AppError::Validation("Microsoft 授权地址无效".into()))?;
    url.query_pairs_mut().extend_pairs([
        ("client_id", client_id),
        ("response_type", "code"),
        ("redirect_uri", redirect_uri),
        ("response_mode", "query"),
        ("scope", SCOPE),
        ("state", state),
        ("code_challenge", code_challenge),
        ("code_challenge_method", "S256"),
        ("prompt", "select_account"),
    ]);
    Ok(url.into())
}

// Unverified claims are only a suggestion for the address field.
pub fn extract_email_from_id_token(id_token: &str) -> Option<String> {
    let mut parts = id_token.split('.');
    let _header = parts.next()?;
    let payload = parts.next()?;
    let _signature = parts.next()?;
    if parts.next().is_some() {
        return None;
    }
    let claims: serde_json::Value =
        serde_json::from_slice(&URL_SAFE_NO_PAD.decode(payload).ok()?).ok()?;
    ["email", "preferred_username", "upn"]
        .iter()
        .find_map(|key| {
            let value = claims.get(*key)?.as_str()?.trim();
            let (user, domain) = value.split_once('@')?;
            (!user.is_empty()
                && !domain.is_empty()
                && !domain.contains('@')
                && !value.chars().any(char::is_whitespace))
            .then(|| value.to_owned())
        })
}

pub fn is_token_expiring(expires_at: i64, now_ts: i64) -> bool {
    expires_at <= now_ts.saturating_add(300)
}

async fn reply(socket: &mut TcpStream, status: &str, text: &str) -> AppResult<()> {
    let page = format!(
        r#"<!doctype html><html lang="zh-CN"><meta charset="utf-8"><title>MailDock</title><style>body{{max-width:32rem;margin:15vh auto;font:18px/1.7 system-ui;color:#183453;padding:2rem}}</style><h1>MailDock</h1><p>{text}</p></html>"#
    );
    let response = format!(
        "HTTP/1.1 {status}\r\n\
         Content-Type: text/html; charset=utf-8\r\n\
         Content-Length: {}\r\n\
         Connection: close\r\n\
         Cache-Control: no-store\r\n\
         Referrer-Policy: no-referrer\r\n\
         Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'\r\n\r\n{page}",
        page.len()
    );
    socket.write_all(response.as_bytes()).await?;
    Ok(())
}

async fn request_target(socket: &mut TcpStream) -> Option<String> {
    let mut reader = BufReader::new(socket.take(16384));
    let mut line = String::new();
    reader.read_line(&mut line).await.ok()?;
    let mut fields = line.split_whitespace();
    if fields.next()? != "GET" {
        return None;
    }
    let target = fields.next()?.to_string();
    loop {
        line.clear();
        if reader.read_line(&mut line).await.ok()? == 0 {
            return None;
        }
        if line == "\r\n" {
            return Some(target);
        }
    }
}

async fn callback(listener: &TcpListener, state: &str) -> AppResult<String> {
    loop {
        let (mut socket, _) = listener.accept().await?;
        let Ok(Some(target)) = timeout(Duration::from_secs(3), request_target(&mut socket)).await
        else {
            continue;
        };
        let Some(query) = target.strip_prefix("/?") else {
            let _ = reply(&mut socket, "404 Not Found", "此地址仅用于邮箱授权。").await;
            continue;
        };
        let result = callback_code(query, state);
        let (status, text) = if result.is_ok() {
            (
                "200 OK",
                "已收到授权码，请关闭此页面并返回 MailDock 查看授权结果。",
            )
        } else {
            ("400 Bad Request", "授权失败，请返回 MailDock 重新授权。")
        };
        let _ = reply(&mut socket, status, text).await;
        return result;
    }
}

#[derive(Deserialize)]
struct TokenResponse {
    access_token: String,
    refresh_token: Option<String>,
    expires_in: i64,
    id_token: Option<String>,
}

impl TokenResponse {
    fn into_secret(
        self,
        client_id: &str,
        tenant: &str,
        previous: Option<&str>,
    ) -> AppResult<AccountSecret> {
        let refresh_token = self
            .refresh_token
            .filter(|s| !s.is_empty())
            .or_else(|| previous.map(str::to_owned))
            .filter(|s| !s.is_empty())
            .ok_or_else(|| AppError::OAuth("未获得刷新令牌，请重新授予离线访问权限".into()))?;
        if self.access_token.is_empty() || self.expires_in <= 0 {
            return Err(AppError::OAuth("Microsoft 返回了无效的访问令牌".into()));
        }
        Ok(AccountSecret::OAuth2 {
            client_id: client_id.into(),
            tenant: tenant.into(),
            access_token: self.access_token,
            refresh_token,
            expires_at: Utc::now().timestamp().saturating_add(self.expires_in),
        })
    }
}

#[cfg(test)]
tokio::task_local! { static TEST_TOKEN_ENDPOINT:String; }

async fn exchange(
    tenant: &str,
    proxy: Option<&ProxyConfig>,
    form: &[(&str, &str)],
) -> AppResult<TokenResponse> {
    let url = format!("https://login.microsoftonline.com/{tenant}/oauth2/v2.0/token");
    #[cfg(test)]
    let url = TEST_TOKEN_ENDPOINT.try_with(Clone::clone).unwrap_or(url);
    let response = build_http_client(proxy, Duration::from_secs(30))?
        .post(url)
        .form(form)
        .send()
        .await
        .map_err(|_| {
            AppError::Network("无法连接 Microsoft 授权服务，请检查网络或代理设置".into())
        })?;
    if !response.status().is_success() {
        return Err(AppError::OAuth(format!(
            "Microsoft 令牌请求失败 ({})，请检查客户端 ID、租户和权限后重新授权",
            response.status().as_u16()
        )));
    }
    response
        .json()
        .await
        .map_err(|_| AppError::OAuth("Microsoft 令牌响应格式无效".into()))
}

pub async fn run_outlook_pkce_flow<F>(
    client_id: &str,
    tenant: &str,
    proxy: Option<&ProxyConfig>,
    open_browser: F,
) -> AppResult<(AccountSecret, Option<String>)>
where
    F: FnOnce(&str) -> AppResult<()>,
{
    let tenant = tenant_name(tenant)?;
    let listener = TcpListener::bind("127.0.0.1:0").await?;
    let redirect_uri = format!("http://localhost:{}", listener.local_addr()?.port());
    let req = begin_outlook_pkce(client_id, tenant, &redirect_uri)?;
    open_browser(&req.authorize_url)?;
    let code = timeout(Duration::from_secs(180), callback(&listener, &req.state))
        .await
        .map_err(|_| AppError::OAuth("等待浏览器授权超时，请重新授权".into()))??;
    drop(listener);
    exchange_code(&req, &code, proxy).await
}

fn callback_code(query: &str, state: &str) -> AppResult<String> {
    let mut params = HashMap::new();
    let duplicate = url::form_urlencoded::parse(query.as_bytes())
        .any(|(key, value)| params.insert(key, value).is_some());
    if duplicate {
        Err(AppError::OAuth("授权回调参数重复".into()))
    } else if params.get("state").map(|v| v.as_ref()) != Some(state) {
        Err(AppError::OAuth("授权回调 state 不匹配，请重新授权".into()))
    } else if params.contains_key("error") {
        Err(AppError::OAuth("Microsoft 授权被取消或拒绝".into()))
    } else {
        params
            .remove("code")
            .filter(|c| !c.is_empty())
            .map(|c| c.into_owned())
            .ok_or_else(|| AppError::OAuth("未收到 Microsoft 授权码".into()))
    }
}

pub struct OutlookOAuthRequest {
    pub authorize_url: String,
    pub state: String,
    pub code_verifier: String,
    pub redirect_uri: String,
    pub client_id: String,
    pub tenant: String,
}

pub fn begin_outlook_pkce(
    client_id: &str,
    tenant: &str,
    redirect_uri: &str,
) -> AppResult<OutlookOAuthRequest> {
    let tenant = tenant_name(tenant)?;
    let state = Uuid::new_v4().to_string();
    let (code_verifier, challenge) = generate_pkce_pair();
    let authorize_url = build_authorize_url(client_id, tenant, redirect_uri, &state, &challenge)?;
    Ok(OutlookOAuthRequest {
        authorize_url,
        state,
        code_verifier,
        redirect_uri: redirect_uri.into(),
        client_id: client_id.into(),
        tenant: tenant.into(),
    })
}

fn mobile_callback_code(req: &OutlookOAuthRequest, callback_url: &str) -> AppResult<String> {
    let invalid = || AppError::OAuth("授权回调地址无效".into());
    let mut url = Url::parse(callback_url).map_err(|_| invalid())?;
    let query = url.query().ok_or_else(invalid)?.to_owned();
    url.set_query(None);
    if url != Url::parse(&req.redirect_uri).map_err(|_| invalid())? {
        return Err(invalid());
    }
    callback_code(&query, &req.state)
}

pub async fn complete_outlook_pkce(
    req: &OutlookOAuthRequest,
    callback_url: &str,
    proxy: Option<&ProxyConfig>,
) -> AppResult<(AccountSecret, Option<String>)> {
    let code = mobile_callback_code(req, callback_url)?;
    exchange_code(req, &code, proxy).await
}

async fn exchange_code(
    req: &OutlookOAuthRequest,
    code: &str,
    proxy: Option<&ProxyConfig>,
) -> AppResult<(AccountSecret, Option<String>)> {
    let tenant = tenant_name(&req.tenant)?;
    let client_id = req.client_id.as_str();
    let tokens = exchange(
        tenant,
        proxy,
        &[
            ("client_id", client_id),
            ("scope", SCOPE),
            ("grant_type", "authorization_code"),
            ("code", code),
            ("redirect_uri", &req.redirect_uri),
            ("code_verifier", &req.code_verifier),
        ],
    )
    .await?;
    let hint = tokens
        .id_token
        .as_deref()
        .and_then(extract_email_from_id_token);
    Ok((tokens.into_secret(client_id, tenant, None)?, hint))
}

pub async fn refresh_outlook_token(
    secret: &AccountSecret,
    proxy: Option<&ProxyConfig>,
) -> AppResult<AccountSecret> {
    let AccountSecret::OAuth2 {
        client_id,
        tenant,
        refresh_token,
        ..
    } = secret
    else {
        return Err(AppError::OAuth("此账户未使用 OAuth 授权".into()));
    };
    let tenant = tenant_name(tenant)?;
    exchange(
        tenant,
        proxy,
        &[
            ("client_id", client_id),
            ("scope", SCOPE),
            ("grant_type", "refresh_token"),
            ("refresh_token", refresh_token),
        ],
    )
    .await?
    .into_secret(client_id, tenant, Some(refresh_token))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rfc7636_vector() {
        assert_eq!(
            challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        );
        let (verifier, digest) = generate_pkce_pair();
        assert_eq!(verifier.len(), 43);
        assert_eq!(challenge(&verifier), digest);
        assert_ne!(generate_pkce_pair().0, verifier);
    }

    #[test]
    fn authorize_endpoint_and_validation() {
        let redirect = "http://localhost:1234";
        let link = build_authorize_url("client", "", redirect, "a&b", "pkce").unwrap();
        let url = Url::parse(&link).unwrap();
        assert_eq!(url.host_str(), Some("login.microsoftonline.com"));
        assert_eq!(url.path(), "/consumers/oauth2/v2.0/authorize");
        let params: HashMap<_, _> = url.query_pairs().collect();
        for (k, v) in [
            ("redirect_uri", redirect),
            ("scope", SCOPE),
            ("state", "a&b"),
            ("code_challenge", "pkce"),
            ("code_challenge_method", "S256"),
        ] {
            assert_eq!(params[k], v);
        }
        for (id, t, r) in [
            ("", "common", redirect),
            ("id", "../other", redirect),
            ("id", "org?x", redirect),
            ("id", "common", "http://localhost.evil/"),
        ] {
            assert!(build_authorize_url(id, t, r, "state", "pkce").is_err());
        }
    }

    #[test]
    fn email_hints() {
        for key in ["email", "preferred_username", "upn"] {
            let jwt = format!(
                "h.{}.s",
                URL_SAFE_NO_PAD.encode(serde_json::json!({key:"u@test.net"}).to_string())
            );
            assert_eq!(
                extract_email_from_id_token(&jwt).as_deref(),
                Some("u@test.net")
            );
        }
        assert!(extract_email_from_id_token("a.bad").is_none());
    }

    fn tokens() -> TokenResponse {
        TokenResponse {
            access_token: "access".into(),
            refresh_token: None,
            expires_in: 3600,
            id_token: None,
        }
    }

    #[test]
    fn refresh_preserves_token_and_expiry_margin() {
        let secret = tokens()
            .into_secret("client", "consumers", Some("previous"))
            .unwrap();
        assert!(
            matches!(secret,AccountSecret::OAuth2{refresh_token,..} if refresh_token=="previous")
        );
        assert!(tokens().into_secret("client", "consumers", None).is_err());
        assert!(is_token_expiring(400, 100));
        assert!(!is_token_expiring(401, 100));
    }

    #[test]
    fn one_use_pending_sessions_and_ttl() {
        let store = PendingOAuthStore::default();
        let secret = tokens()
            .into_secret("client", "consumers", Some("previous"))
            .unwrap();
        let id = store.insert(secret.clone());
        assert!(store.peek(&id).is_ok());
        assert!(store.take(&id).is_ok());
        assert!(store.take(&id).is_err());
        let expired = store.insert(secret.clone());
        store.entries.lock().unwrap().get_mut(&expired).unwrap().0 = Instant::now() - SESSION_TTL;
        assert!(store.peek(&expired).is_err());
        let id = store.insert(secret);
        store.remove(&id);
        assert!(store.take(&id).is_err());
    }

    #[tokio::test]
    async fn loopback_callback_state_and_favicon() {
        for valid in [false, true] {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let server = tokio::spawn(async move { callback(&listener, "right").await });
            let state = if valid { "right" } else { "wrong" };
            for (target, status) in [
                ("/favicon.ico".to_owned(), "404"),
                (
                    format!("/?state={state}&code=private%2Bcode"),
                    if valid { "200" } else { "400" },
                ),
            ] {
                let mut socket = TcpStream::connect(addr).await.unwrap();
                socket
                    .write_all(
                        format!("GET {target} HTTP/1.1\r\nHost: localhost\r\n\r\n").as_bytes(),
                    )
                    .await
                    .unwrap();
                let mut reply = String::new();
                socket.read_to_string(&mut reply).await.unwrap();
                assert!(reply.starts_with(&format!("HTTP/1.1 {status}")));
                assert!(!reply.contains("private"));
            }
            let result = server.await.unwrap();
            if valid {
                assert_eq!(result.unwrap(), "private+code");
            } else {
                assert!(result.unwrap_err().to_string().contains("state"));
            }
        }
    }

    #[tokio::test]
    async fn two_step_mobile_pkce() {
        let redirect = "maildock://oauth/callback";
        let req = begin_outlook_pkce("client", "", redirect).unwrap();
        let url = Url::parse(&req.authorize_url).unwrap();
        let params: HashMap<_, _> = url.query_pairs().collect();
        assert_eq!(params["redirect_uri"], redirect);
        assert_eq!(params["code_challenge"], challenge(&req.code_verifier));
        let callback = format!("{redirect}?state={}&code=x%2By", req.state);
        assert_eq!(mobile_callback_code(&req, &callback).unwrap(), "x+y");
        for invalid in [
            format!("{callback}&code=x"),
            format!("{callback}&state={}", req.state),
            format!("{callback}&error=denied"),
            callback.replace("callback", "other"),
            callback.replace(&req.state, "wrong"),
            format!("{redirect}?state={}", req.state),
        ] {
            assert!(matches!(
                complete_outlook_pkce(&req, &invalid, None).await,
                Err(AppError::OAuth(_))
            ));
        }
        assert!(begin_outlook_pkce("client", "", "maildock://oauth/callback/extra").is_err());
    }

    #[tokio::test]
    async fn mobile_code_exchange_uses_the_same_verifier_and_redirect() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let endpoint = format!("http://{}/token", listener.local_addr().unwrap());
        let request = begin_outlook_pkce("client", "common", "maildock://oauth/callback").unwrap();
        let callback = format!(
            "{}?state={}&code=private%2Bcode",
            request.redirect_uri, request.state
        );
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut reader = BufReader::new(socket);
            let mut headers = String::new();
            while !headers.ends_with("\r\n\r\n") {
                assert_ne!(reader.read_line(&mut headers).await.unwrap(), 0);
            }
            assert!(headers.starts_with("POST /token "));
            let len = headers
                .to_ascii_lowercase()
                .lines()
                .find_map(|s| s.strip_prefix("content-length: "))
                .unwrap()
                .parse::<usize>()
                .unwrap();
            let mut body = vec![0; len];
            reader.read_exact(&mut body).await.unwrap();
            let hint = URL_SAFE_NO_PAD.encode(r#"{"email":"a@example.net"}"#);
            let json=serde_json::json!({"access_token":"access","refresh_token":"refresh","expires_in":3600,"id_token":format!("h.{hint}.s")}).to_string();
            let reply=format!("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\n\r\n{json}",json.len());
            reader.get_mut().write_all(reply.as_bytes()).await.unwrap();
            body
        });
        let (secret, hint) = TEST_TOKEN_ENDPOINT
            .scope(endpoint, complete_outlook_pkce(&request, &callback, None))
            .await
            .unwrap();
        let body = server.await.unwrap();
        let form: HashMap<_, _> = url::form_urlencoded::parse(&body).collect();
        assert_eq!(form["code_verifier"], request.code_verifier);
        assert_eq!(form["redirect_uri"], request.redirect_uri);
        assert_eq!(form["code"], "private+code");
        assert_eq!(hint.as_deref(), Some("a@example.net"));
        assert!(
            matches!(secret,AccountSecret::OAuth2{refresh_token,..} if refresh_token=="refresh")
        );
    }
}
