use crate::{
    error::{AppError, AppResult},
    models::{ProxyConfig, ProxyProtocol},
};
use base64::{engine::general_purpose::STANDARD, Engine};
use rustls::{pki_types::ServerName, ClientConfig, RootCertStore};
use std::{net::Ipv6Addr, sync::Arc, time::Duration};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpStream,
    time,
};
use tokio_rustls::{client::TlsStream, TlsConnector};
use tokio_socks::tcp::Socks5Stream;

pub(crate) fn validate_host(host: &str, port: u16) -> AppResult<()> {
    if port == 0
        || host.is_empty()
        || host
            .chars()
            .any(|c| c.is_control() || c.is_whitespace() || "/\\?#@[]".contains(c))
        || (host.contains(':') && host.parse::<Ipv6Addr>().is_err())
    {
        return Err(AppError::Validation("服务器地址或端口无效".into()));
    }
    Ok(())
}

fn authority(host: &str, port: u16) -> String {
    if host.contains(':') {
        format!("[{host}]:{port}")
    } else {
        format!("{host}:{port}")
    }
}

fn validate_proxy(cfg: &ProxyConfig) -> AppResult<()> {
    validate_host(&cfg.host, cfg.port)?;
    if [&cfg.username, &cfg.password]
        .into_iter()
        .flatten()
        .any(|v| v.contains(['\r', '\n', '\0']))
    {
        return Err(AppError::Validation("代理凭据包含非法字符".into()));
    }
    Ok(())
}

async fn http_connect(host: &str, port: u16, cfg: &ProxyConfig) -> AppResult<TcpStream> {
    let target = authority(host, port);
    let mut stream = TcpStream::connect((cfg.host.as_str(), cfg.port)).await?;
    let mut request = format!("CONNECT {target} HTTP/1.1\r\nHost: {target}\r\n");
    if let Some(user) = &cfg.username {
        let auth = STANDARD.encode(format!(
            "{user}:{}",
            cfg.password.as_deref().unwrap_or_default()
        ));
        request.push_str(&format!("Proxy-Authorization: Basic {auth}\r\n"));
    }
    request.push_str("Proxy-Connection: Keep-Alive\r\n\r\n");
    stream.write_all(request.as_bytes()).await?;
    // Never consume bytes belonging to the tunneled protocol.
    let mut header = Vec::new();
    while header.len() < 8192 {
        header.push(stream.read_u8().await?);
        if header.ends_with(b"\r\n\r\n") {
            let mut status = header
                .split(|b| *b == b'\r')
                .next()
                .unwrap_or_default()
                .split(|b| *b == b' ');
            return match (status.next(), status.next()) {
                (Some(b"HTTP/1.1" | b"HTTP/1.0"), Some(b"200")) => Ok(stream),
                (_, Some(b"407")) => Err(AppError::Network(
                    "HTTP 代理认证失败 (407)，请检查用户名和密码".into(),
                )),
                _ => Err(AppError::Network(
                    "HTTP 代理拒绝 CONNECT 请求或响应无效".into(),
                )),
            };
        }
    }
    Err(AppError::Network("HTTP 代理响应头超过 8192 字节".into()))
}

pub async fn connect_tcp(
    host: &str,
    port: u16,
    proxy: Option<&ProxyConfig>,
    timeout: Duration,
) -> AppResult<TcpStream> {
    validate_host(host, port)?;
    let proxy = proxy.filter(|c| c.enabled);
    time::timeout(timeout, async {
        let Some(cfg) = proxy else {
            return TcpStream::connect((host, port)).await.map_err(|e| {
                AppError::Network(format!("无法连接邮件服务器，请检查地址、端口和网络 ({e})"))
            });
        };
        validate_proxy(cfg)?;
        match cfg.protocol {
            ProxyProtocol::Http => http_connect(host, port, cfg).await,
            ProxyProtocol::Socks5 => {
                let addr = (cfg.host.as_str(), cfg.port);
                let stream = match &cfg.username {
                    Some(user) => {
                        Socks5Stream::connect_with_password(
                            addr,
                            (host, port),
                            user,
                            cfg.password.as_deref().unwrap_or_default(),
                        )
                        .await
                    }
                    None => Socks5Stream::connect(addr, (host, port)).await,
                }
                .map_err(|e| {
                    AppError::Network(format!("SOCKS5 代理连接失败，请检查地址和认证信息 ({e})"))
                })?;
                Ok(stream.into_inner())
            }
        }
    })
    .await
    .map_err(|_| {
        AppError::Network(
            if proxy.is_some() {
                "代理连接超时，请检查代理设置"
            } else {
                "连接邮件服务器超时"
            }
            .into(),
        )
    })?
}

pub async fn upgrade_tls(
    stream: TcpStream,
    server_name: &str,
    timeout: Duration,
) -> AppResult<TlsStream<TcpStream>> {
    let name = ServerName::try_from(server_name.to_owned())
        .map_err(|_| AppError::Validation("TLS 服务器名称无效".into()))?;
    // MailDock explicitly uses ring. This rustls release deprecates its lack of PQ support.
    #[allow(deprecated)]
    let provider = rustls::crypto::ring::default_provider();
    let config = ClientConfig::builder_with_provider(Arc::new(provider))
        .with_safe_default_protocol_versions()
        .map_err(|e| AppError::Internal(e.to_string()))?
        .with_root_certificates(RootCertStore::from_iter(
            webpki_roots::TLS_SERVER_ROOTS.iter().cloned(),
        ))
        .with_no_client_auth();
    time::timeout(
        timeout,
        TlsConnector::from(Arc::new(config)).connect(name, stream),
    )
    .await
    .map_err(|_| AppError::Network("TLS 握手超时".into()))?
    .map_err(|e| AppError::Network(format!("TLS 握手失败，请检查服务器名称、证书和端口 ({e})")))
}

fn proxy_url(cfg: &ProxyConfig) -> AppResult<url::Url> {
    validate_proxy(cfg)?;
    let scheme = match cfg.protocol {
        ProxyProtocol::Http => "http",
        ProxyProtocol::Socks5 => "socks5h",
    };
    url::Url::parse(&format!("{scheme}://{}", authority(&cfg.host, cfg.port)))
        .map_err(|_| AppError::Validation("代理地址无效".into()))
}

pub fn build_http_client(
    proxy: Option<&ProxyConfig>,
    timeout: Duration,
) -> AppResult<reqwest::Client> {
    let mut builder = reqwest::Client::builder()
        .no_proxy()
        .timeout(timeout)
        .redirect(reqwest::redirect::Policy::none());
    if let Some(cfg) = proxy.filter(|cfg| cfg.enabled) {
        let mut p = reqwest::Proxy::all(proxy_url(cfg)?)
            .map_err(|_| AppError::Validation("代理地址无效".into()))?;
        if let Some(user) = &cfg.username {
            p = p.basic_auth(user, cfg.password.as_deref().unwrap_or_default());
        }
        builder = builder.proxy(p);
    }
    builder
        .build()
        .map_err(|_| AppError::Network("无法初始化 HTTP 客户端，请检查代理配置".into()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::net::TcpListener;
    const WAIT: Duration = Duration::from_secs(5);
    fn config(port: u16) -> ProxyConfig {
        ProxyConfig {
            enabled: true,
            protocol: ProxyProtocol::Http,
            host: "127.0.0.1".into(),
            port,
            username: Some("user".into()),
            password: Some("pass".into()),
        }
    }

    async fn mock(response: Vec<u8>) -> ProxyConfig {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let cfg = config(listener.local_addr().unwrap().port());
        tokio::spawn(async move {
            let (mut socket, _) = listener.accept().await.unwrap();
            let mut data = Vec::new();
            while !data.ends_with(b"\r\n\r\n") {
                data.push(socket.read_u8().await.unwrap());
            }
            assert_eq!(
                data,
                b"CONNECT mail.test:993 HTTP/1.1\r\n\
                Host: mail.test:993\r\n\
                Proxy-Authorization: Basic dXNlcjpwYXNz\r\n\
                Proxy-Connection: Keep-Alive\r\n\r\n"
            );
            socket.write_all(&response).await.unwrap();
        });
        cfg
    }

    #[tokio::test]
    async fn connect_preserves_payload() {
        let cfg = mock(b"HTTP/1.1 200 OK\r\n\r\nhello".to_vec()).await;
        let mut tcp = connect_tcp("mail.test", 993, Some(&cfg), WAIT)
            .await
            .unwrap();
        let mut payload = [0; 5];
        tcp.read_exact(&mut payload).await.unwrap();
        assert_eq!(&payload, b"hello");
    }

    #[tokio::test]
    async fn socks5_auth_and_remote_dns() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let mut cfg = config(listener.local_addr().unwrap().port());
        cfg.protocol = ProxyProtocol::Socks5;
        let server = tokio::spawn(async move {
            let (mut socket, _) = listener.accept().await.unwrap();
            let mut bytes = [0; 16];
            socket.read_exact(&mut bytes[..4]).await.unwrap();
            assert_eq!(&bytes[..4], &[5, 2, 0, 2]);
            socket.write_all(&[5, 2]).await.unwrap();
            socket.read_exact(&mut bytes[..11]).await.unwrap();
            assert_eq!(&bytes[..11], b"\x01\x04user\x04pass");
            socket.write_all(&[1, 0]).await.unwrap();
            socket.read_exact(&mut bytes).await.unwrap();
            assert_eq!(&bytes, b"\x05\x01\x00\x03\x09mail.test\x03\xe1");
            socket
                .write_all(&[5, 0, 0, 1, 127, 0, 0, 1, 0, 1, 42])
                .await
                .unwrap();
        });
        let mut tunnel = connect_tcp("mail.test", 993, Some(&cfg), WAIT)
            .await
            .unwrap();
        assert_eq!(tunnel.read_u8().await.unwrap(), 42);
        server.await.unwrap();
    }

    #[tokio::test]
    async fn rejects_auth_failure_and_unbounded_headers() {
        for (data, hint) in [
            (b"HTTP/1.1 407 Auth\r\n\r\n".to_vec(), "407"),
            (vec![b'x'; 8193], "8192"),
        ] {
            let cfg = mock(data).await;
            let error = connect_tcp("mail.test", 993, Some(&cfg), WAIT)
                .await
                .unwrap_err();
            assert!(error.to_string().contains(hint));
        }
    }

    #[tokio::test]
    async fn rejects_injection_before_dialing() {
        for input in ["bad\rheader", "bad\nheader", "bad\0header"] {
            let mut cfg = config(8080);
            assert!(matches!(
                connect_tcp(input, 993, Some(&cfg), WAIT).await,
                Err(AppError::Validation(_))
            ));
            cfg.username = Some(input.into());
            assert!(validate_proxy(&cfg).is_err());
            cfg.username = None;
            cfg.password = Some(input.into());
            assert!(validate_proxy(&cfg).is_err());
        }
    }

    #[test]
    fn http_client_proxy_urls() {
        let mut cfg = config(7890);
        assert_eq!(proxy_url(&cfg).unwrap().as_str(), "http://127.0.0.1:7890/");
        build_http_client(Some(&cfg), WAIT).unwrap();
        cfg.protocol = ProxyProtocol::Socks5;
        cfg.host = "::1".into();
        assert_eq!(proxy_url(&cfg).unwrap().as_str(), "socks5h://[::1]:7890");
        build_http_client(Some(&cfg), WAIT).unwrap();
        cfg.host = "x@host".into();
        assert!(build_http_client(Some(&cfg), WAIT).is_err());
        cfg.enabled = false;
        build_http_client(Some(&cfg), WAIT).unwrap();
    }
}
