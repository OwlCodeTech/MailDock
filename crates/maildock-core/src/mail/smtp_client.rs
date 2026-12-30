use super::{
    imap_client::ImapAuth,
    proxy::{connect_tcp, upgrade_tls, validate_host},
};
use crate::{
    error::{AppError, AppResult},
    models::{OutgoingAttachment, ProviderKind, ProxyConfig, SendMailInput, SendMailResult},
};
use base64::{engine::general_purpose::STANDARD, Engine};
use chrono::Utc;
use std::{path::Path, time::Duration};
use tokio::{
    io::{AsyncBufReadExt, AsyncRead, AsyncWrite, AsyncWriteExt, BufReader},
    time::timeout,
};
use uuid::Uuid;

const CONNECT_TIMEOUT: Duration = Duration::from_secs(25);
const IO_TIMEOUT: Duration = Duration::from_secs(60);
const TOTAL_TIMEOUT: Duration = Duration::from_secs(180);
const MAX_RECIPIENTS: usize = 50;
const MAX_ATTACHMENTS: usize = 10;
const MAX_TOTAL_ATTACHMENT_BYTES: usize = 25 * 1024 * 1024;
const MAX_RESPONSE_LINES: usize = 128;
const MAX_RESPONSE_LINE_BYTES: usize = 8192;

pub struct SmtpSendParams {
    pub provider: ProviderKind,
    pub from_email: String,
    pub from_name: String,
    pub smtp_host: String,
    pub smtp_port: u16,
    pub implicit_tls: bool,
    pub auth: ImapAuth,
    pub proxy: Option<ProxyConfig>,
    pub input: SendMailInput,
}

#[derive(Debug, Clone)]
pub(crate) struct LoadedAttachment {
    pub filename: String,
    pub mime_type: String,
    pub bytes: Vec<u8>,
}

#[derive(Debug, Clone)]
struct ValidatedRecipients {
    from_email: String,
    to: Vec<String>,
    cc: Vec<String>,
}

#[derive(Debug, Default)]
struct EhloCapabilities {
    supports_starttls: bool,
    auth_mechanisms: Vec<String>,
}

impl EhloCapabilities {
    fn has_auth(&self, mech: &str) -> bool {
        self.auth_mechanisms
            .iter()
            .any(|m| m.eq_ignore_ascii_case(mech))
    }
}

fn reject_header_crlf(field: &str, value: &str) -> AppResult<()> {
    if value.contains(['\r', '\n', '\0']) {
        return Err(AppError::Validation(format!("{field}包含非法换行或控制字符")));
    }
    Ok(())
}

pub(crate) fn validate_email_addr(raw: &str) -> AppResult<String> {
    let email = raw.trim();
    if email.is_empty()
        || email.len() > 254
        || email.chars().any(|c| c.is_control() || c.is_whitespace())
        || !email.split_once('@').is_some_and(|(local, domain)| {
            !local.is_empty()
                && local.len() <= 64
                && !local.starts_with('.')
                && !local.ends_with('.')
                && !local.contains("..")
                && !local.contains(['<', '>', ',', ';', ':', '\\', '"'])
                && domain.contains('.')
                && domain.split('.').all(|part| {
                    !part.is_empty()
                        && !part.starts_with('-')
                        && !part.ends_with('-')
                        && part.chars().all(|c| c.is_ascii_alphanumeric() || c == '-')
                })
        })
    {
        return Err(AppError::Validation(format!("无效的邮箱地址：{raw}")));
    }
    Ok(email.to_owned())
}

fn validate_recipients(from_email: &str, to: &[String], cc: &[String]) -> AppResult<ValidatedRecipients> {
    let from = validate_email_addr(from_email)?;
    let mut valid_to = Vec::with_capacity(to.len());
    for addr in to {
        let trimmed = addr.trim();
        if trimmed.is_empty() {
            continue;
        }
        valid_to.push(validate_email_addr(trimmed)?);
    }
    if valid_to.is_empty() {
        return Err(AppError::Validation("请至少填写一个收件人地址".into()));
    }
    let mut valid_cc = Vec::with_capacity(cc.len());
    for addr in cc {
        let trimmed = addr.trim();
        if trimmed.is_empty() {
            continue;
        }
        valid_cc.push(validate_email_addr(trimmed)?);
    }
    if valid_to.len() + valid_cc.len() > MAX_RECIPIENTS {
        return Err(AppError::Validation(format!(
            "收件人总数不能超过 {MAX_RECIPIENTS} 个"
        )));
    }
    Ok(ValidatedRecipients {
        from_email: from,
        to: valid_to,
        cc: valid_cc,
    })
}

fn validate_mime_type(raw: &str) -> AppResult<String> {
    let trimmed = raw.trim();
    reject_header_crlf("附件 MIME 类型", trimmed)?;
    let Some((major, minor)) = trimmed.split_once('/') else {
        return Err(AppError::Validation("无效的附件 MIME 类型".into()));
    };
    let is_token = |s: &str| {
        !s.is_empty()
            && s.bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"-+._".contains(&b))
    };
    if !is_token(major) || !is_token(minor) {
        return Err(AppError::Validation("无效的附件 MIME 类型".into()));
    }
    Ok(trimmed.to_ascii_lowercase())
}

fn infer_mime_type(filename: &str) -> &'static str {
    let ext = filename
        .rsplit_once('.')
        .map(|(_, e)| e.to_ascii_lowercase())
        .unwrap_or_default();
    match ext.as_str() {
        "pdf" => "application/pdf",
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "gif" => "image/gif",
        "webp" => "image/webp",
        "svg" => "image/svg+xml",
        "txt" | "log" | "md" => "text/plain",
        "csv" => "text/csv",
        "html" | "htm" => "text/html",
        "json" => "application/json",
        "xml" => "application/xml",
        "zip" => "application/zip",
        "gz" | "tgz" => "application/gzip",
        "tar" => "application/x-tar",
        "7z" => "application/x-7z-compressed",
        "doc" => "application/msword",
        "docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" => "application/vnd.ms-excel",
        "xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" => "application/vnd.ms-powerpoint",
        "pptx" => "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "mp3" => "audio/mpeg",
        "wav" => "audio/wav",
        "mp4" => "video/mp4",
        "mov" => "video/quicktime",
        _ => "application/octet-stream",
    }
}

async fn load_attachments(items: &[OutgoingAttachment]) -> AppResult<Vec<LoadedAttachment>> {
    if items.len() > MAX_ATTACHMENTS {
        return Err(AppError::Validation(format!(
            "单封邮件最多添加 {MAX_ATTACHMENTS} 个附件"
        )));
    }
    let mut loaded = Vec::with_capacity(items.len());
    let mut total_bytes: usize = 0;

    for item in items {
        reject_header_crlf("附件文件名", &item.filename)?;
        let filename = item.filename.trim();
        if filename.is_empty() {
            return Err(AppError::Validation("附件文件名不能为空".into()));
        }
        let mime_type = match item.mime_type.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            Some(m) => validate_mime_type(m)?,
            None => infer_mime_type(filename).to_owned(),
        };

        let bytes = if let Some(path_str) = item
            .file_path
            .as_deref()
            .map(str::trim)
            .filter(|p| !p.is_empty())
        {
            let path = Path::new(path_str);
            let meta = tokio::fs::metadata(path).await.map_err(|_| {
                AppError::NotFound(format!("找不到附件文件：{filename}"))
            })?;
            if !meta.is_file() {
                return Err(AppError::Validation(format!("附件路径不是有效文件：{filename}")));
            }
            let remaining = (MAX_TOTAL_ATTACHMENT_BYTES - total_bytes) as u64;
            if meta.len() > remaining {
                return Err(AppError::Validation("附件总大小不能超过 25 MB".into()));
            }
            let data = tokio::fs::read(path).await.map_err(|e| {
                AppError::Internal(format!("读取附件文件失败 ({filename}): {e}"))
            })?;
            if data.len() > MAX_TOTAL_ATTACHMENT_BYTES - total_bytes {
                return Err(AppError::Validation("附件总大小不能超过 25 MB".into()));
            }
            data
        } else if let Some(b64) = item.content_base64.as_deref() {
            let cleaned: String = b64.chars().filter(|c| !c.is_ascii_whitespace()).collect();
            let remaining = MAX_TOTAL_ATTACHMENT_BYTES - total_bytes;
            // Conservative pre-check before allocating decoded buffer.
            if (cleaned.len() / 4).saturating_mul(3) > remaining + 3 {
                return Err(AppError::Validation("附件总大小不能超过 25 MB".into()));
            }
            let data = STANDARD
                .decode(&cleaned)
                .map_err(|_| AppError::Validation(format!("附件 Base64 内容无效：{filename}")))?;
            if data.len() > remaining {
                return Err(AppError::Validation("附件总大小不能超过 25 MB".into()));
            }
            data
        } else {
            return Err(AppError::Validation(format!(
                "附件缺少文件内容或本地路径：{filename}"
            )));
        };

        total_bytes += bytes.len();
        loaded.push(LoadedAttachment {
            filename: filename.to_owned(),
            mime_type,
            bytes,
        });
    }

    Ok(loaded)
}

fn encode_rfc2047(text: &str) -> String {
    if text.is_ascii() && !text.bytes().any(|b| b < 0x20 || b == 0x7f) {
        return text.to_owned();
    }
    // Chunk UTF-8 safely so each encoded-word stays within the RFC 2047 75-char limit.
    let mut words = Vec::new();
    let mut chunk = String::new();
    for ch in text.chars() {
        if chunk.len() + ch.len_utf8() > 42 && !chunk.is_empty() {
            words.push(format!("=?UTF-8?B?{}?=", STANDARD.encode(chunk.as_bytes())));
            chunk.clear();
        }
        chunk.push(ch);
    }
    if !chunk.is_empty() {
        words.push(format!("=?UTF-8?B?{}?=", STANDARD.encode(chunk.as_bytes())));
    }
    words.join("\r\n ")
}

fn format_from_header(from_name: &str, from_email: &str) -> String {
    let trimmed = from_name.trim();
    if trimmed.is_empty() {
        return format!("<{from_email}>");
    }
    if trimmed.is_ascii() && !trimmed.bytes().any(|b| b < 0x20 || b == 0x7f) {
        let escaped = trimmed.replace('\\', "\\\\").replace('"', "\\\"");
        format!("\"{escaped}\" <{from_email}>")
    } else {
        format!("{} <{from_email}>", encode_rfc2047(trimmed))
    }
}

fn sanitize_ascii_filename(filename: &str) -> String {
    let basename = filename.rsplit(['/', '\\']).next().unwrap_or(filename);
    let cleaned: String = basename
        .chars()
        .map(|c| {
            if c.is_ascii() && !c.is_control() && c != '"' && c != '\\' && c != ';' {
                c
            } else {
                '_'
            }
        })
        .collect();
    let trimmed = cleaned.trim_matches(|c| c == '.' || c == ' ');
    if trimmed.is_empty() {
        "attachment".to_owned()
    } else {
        trimmed.to_owned()
    }
}

fn encode_rfc2231_utf8(filename: &str) -> String {
    let basename = filename.rsplit(['/', '\\']).next().unwrap_or(filename);
    let mut out = String::with_capacity(basename.len() * 3);
    for &b in basename.as_bytes() {
        if b.is_ascii_alphanumeric() || b"-._~".contains(&b) {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{:02X}", b));
        }
    }
    out
}

fn normalize_crlf(text: &str) -> String {
    let mut out = String::with_capacity(text.len() + 32);
    let mut chars = text.chars().peekable();
    while let Some(c) = chars.next() {
        if c == '\r' {
            if chars.peek() == Some(&'\n') {
                chars.next();
            }
            out.push_str("\r\n");
        } else if c == '\n' {
            out.push_str("\r\n");
        } else {
            out.push(c);
        }
    }
    out
}

fn encode_base64_wrapped(data: &[u8]) -> String {
    let encoded = STANDARD.encode(data);
    if encoded.is_empty() {
        return String::new();
    }
    let mut out = String::with_capacity(encoded.len() + (encoded.len() / 76) * 2);
    for (idx, chunk) in encoded.as_bytes().chunks(76).enumerate() {
        if idx > 0 {
            out.push_str("\r\n");
        }
        // Base64 output is strictly ASCII.
        out.push_str(std::str::from_utf8(chunk).unwrap_or_default());
    }
    out
}

/// Build an RFC 5322 + MIME message. Returns `(message_id, raw_rfc5322_bytes)`.
pub(crate) fn build_mime_message(
    from_name: &str,
    from_email: &str,
    to: &[String],
    cc: &[String],
    subject: &str,
    text_body: &str,
    in_reply_to: Option<&str>,
    references: Option<&str>,
    attachments: &[LoadedAttachment],
) -> AppResult<(String, Vec<u8>)> {
    reject_header_crlf("发件人名称", from_name)?;
    reject_header_crlf("邮件主题", subject)?;
    if let Some(reply_to) = in_reply_to {
        reject_header_crlf("In-Reply-To", reply_to)?;
    }
    if let Some(refs) = references {
        reject_header_crlf("References", refs)?;
    }

    let from_domain = from_email
        .split_once('@')
        .map(|(_, d)| d)
        .filter(|d| !d.is_empty())
        .unwrap_or("maildock.local");
    let message_id = format!("<{}@{}>", Uuid::new_v4(), from_domain);
    let date = Utc::now().to_rfc2822();

    let mut msg = String::with_capacity(1024 + text_body.len() * 2);
    msg.push_str(&format!("From: {}\r\n", format_from_header(from_name, from_email)));
    msg.push_str(&format!("To: {}\r\n", to.join(", ")));
    if !cc.is_empty() {
        msg.push_str(&format!("Cc: {}\r\n", cc.join(", ")));
    }
    msg.push_str(&format!("Subject: {}\r\n", encode_rfc2047(subject)));
    msg.push_str(&format!("Date: {date}\r\n"));
    msg.push_str(&format!("Message-ID: {message_id}\r\n"));
    if let Some(reply_to) = in_reply_to.map(str::trim).filter(|s| !s.is_empty()) {
        msg.push_str(&format!("In-Reply-To: {reply_to}\r\n"));
    }
    if let Some(refs) = references.map(str::trim).filter(|s| !s.is_empty()) {
        msg.push_str(&format!("References: {refs}\r\n"));
    }
    msg.push_str("MIME-Version: 1.0\r\n");

    let body_crlf = normalize_crlf(text_body);
    let body_b64 = encode_base64_wrapped(body_crlf.as_bytes());

    if attachments.is_empty() {
        msg.push_str("Content-Type: text/plain; charset=\"utf-8\"\r\n");
        msg.push_str("Content-Transfer-Encoding: base64\r\n");
        msg.push_str("\r\n");
        msg.push_str(&body_b64);
        msg.push_str("\r\n");
    } else {
        let boundary = format!("----=_MailDock_{}", Uuid::new_v4().simple());
        msg.push_str(&format!(
            "Content-Type: multipart/mixed; boundary=\"{boundary}\"\r\n"
        ));
        msg.push_str("\r\n");

        // Text part
        msg.push_str(&format!("--{boundary}\r\n"));
        msg.push_str("Content-Type: text/plain; charset=\"utf-8\"\r\n");
        msg.push_str("Content-Transfer-Encoding: base64\r\n");
        msg.push_str("\r\n");
        msg.push_str(&body_b64);
        msg.push_str("\r\n");

        // Attachment parts
        for att in attachments {
            let basename = att.filename.rsplit(['/', '\\']).next().unwrap_or(&att.filename);
            let ascii_name = sanitize_ascii_filename(basename);
            let name_header = if basename.is_ascii()
                && !basename.bytes().any(|b| b < 0x20 || b == 0x7f || b == b'"' || b == b'\\')
            {
                basename.to_owned()
            } else {
                encode_rfc2047(basename)
            };
            msg.push_str(&format!("--{boundary}\r\n"));
            msg.push_str(&format!(
                "Content-Type: {}; name=\"{name_header}\"\r\n",
                att.mime_type
            ));
            if basename.is_ascii() && ascii_name == basename {
                msg.push_str(&format!(
                    "Content-Disposition: attachment; filename=\"{ascii_name}\"\r\n"
                ));
            } else {
                msg.push_str(&format!(
                    "Content-Disposition: attachment; filename=\"{ascii_name}\"; filename*=UTF-8''{}\r\n",
                    encode_rfc2231_utf8(basename)
                ));
            }
            msg.push_str("Content-Transfer-Encoding: base64\r\n");
            msg.push_str("\r\n");
            msg.push_str(&encode_base64_wrapped(&att.bytes));
            msg.push_str("\r\n");
        }

        msg.push_str(&format!("--{boundary}--\r\n"));
    }

    Ok((message_id, msg.into_bytes()))
}

/// Apply RFC 5321 transparency dot-stuffing and append the terminating `\r\n.\r\n`.
pub(crate) fn dot_stuff(raw: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(raw.len() + 64);
    let mut start_of_line = true;
    let mut i = 0;
    while i < raw.len() {
        let b = raw[i];
        if start_of_line && b == b'.' {
            out.push(b'.');
        }
        if b == b'\r' {
            if i + 1 < raw.len() && raw[i + 1] == b'\n' {
                out.extend_from_slice(b"\r\n");
                i += 2;
            } else {
                out.extend_from_slice(b"\r\n");
                i += 1;
            }
            start_of_line = true;
        } else if b == b'\n' {
            out.extend_from_slice(b"\r\n");
            i += 1;
            start_of_line = true;
        } else {
            out.push(b);
            i += 1;
            start_of_line = false;
        }
    }
    if !out.ends_with(b"\r\n") {
        out.extend_from_slice(b"\r\n");
    }
    out.extend_from_slice(b".\r\n");
    out
}

async fn read_smtp_response<R: AsyncBufReadExt + Unpin>(
    reader: &mut R,
) -> AppResult<(u16, Vec<String>)> {
    let mut lines = Vec::new();
    let mut final_code: Option<u16> = None;

    for _ in 0..MAX_RESPONSE_LINES {
        let mut buf = Vec::new();
        let n = timeout(IO_TIMEOUT, reader.read_until(b'\n', &mut buf))
            .await
            .map_err(|_| AppError::Network("等待 SMTP 服务器响应超时".into()))?
            .map_err(|e| AppError::Network(format!("SMTP 读取响应失败 ({e})")))?;
        if n == 0 {
            return Err(AppError::Network("SMTP 服务器意外断开连接".into()));
        }
        if buf.len() > MAX_RESPONSE_LINE_BYTES {
            return Err(AppError::Network("SMTP 响应行超过长度限制".into()));
        }
        let line = String::from_utf8_lossy(&buf)
            .trim_end_matches(['\r', '\n'])
            .to_owned();
        if line.len() < 3 || !line.as_bytes()[..3].iter().all(u8::is_ascii_digit) {
            return Err(AppError::Network("SMTP 响应格式无效".into()));
        }
        let code: u16 = line[..3]
            .parse()
            .map_err(|_| AppError::Network("SMTP 状态码无效".into()))?;
        let sep = line.as_bytes().get(3).copied();
        let text = if line.len() > 4 {
            line[4..].to_owned()
        } else {
            String::new()
        };
        lines.push(text);
        match sep {
            Some(b'-') => continue,
            Some(b' ') | None => {
                final_code = Some(code);
                break;
            }
            _ => return Err(AppError::Network("SMTP 响应分隔符无效".into())),
        }
    }

    let code = final_code.ok_or_else(|| AppError::Network("SMTP 响应行数过多".into()))?;
    Ok((code, lines))
}

async fn write_command<W: AsyncWrite + Unpin>(writer: &mut W, cmd: &str) -> AppResult<()> {
    timeout(IO_TIMEOUT, async {
        writer.write_all(cmd.as_bytes()).await?;
        writer.flush().await
    })
    .await
    .map_err(|_| AppError::Network("发送 SMTP 命令超时".into()))?
    .map_err(|e| AppError::Network(format!("SMTP 写入失败 ({e})")))
}

fn parse_ehlo_capabilities(lines: &[String]) -> EhloCapabilities {
    let mut caps = EhloCapabilities::default();
    for line in lines.iter().skip(1) {
        let trimmed = line.trim();
        if trimmed.eq_ignore_ascii_case("STARTTLS") {
            caps.supports_starttls = true;
        } else if trimmed.len() >= 5
            && trimmed[..4].eq_ignore_ascii_case("AUTH")
            && matches!(trimmed.as_bytes()[4], b' ' | b'=')
        {
            for mech in trimmed[5..].split_whitespace() {
                let upper = mech.to_ascii_uppercase();
                if !caps.auth_mechanisms.contains(&upper) {
                    caps.auth_mechanisms.push(upper);
                }
            }
        }
    }
    caps
}

fn smtp_auth_error(provider: ProviderKind, is_oauth: bool, code: u16) -> AppError {
    if is_oauth {
        if provider == ProviderKind::Outlook {
            return AppError::OAuth(format!(
                "Outlook SMTP 认证失败 ({code})，请重新授权 Outlook 账号以授予 SMTP.Send 发信权限"
            ));
        }
        return AppError::OAuth(format!(
            "SMTP OAuth 认证失败 ({code})，请重新授权邮箱账号"
        ));
    }
    let hint = match provider {
        ProviderKind::Gmail => {
            "Gmail SMTP 认证失败，请确认已开启两步验证并使用应用专用密码 (App Password)"
        }
        ProviderKind::Qq => "QQ 邮箱 SMTP 认证失败，请确认已开启 POP3/SMTP 服务并使用授权码",
        ProviderKind::Netease163 | ProviderKind::Netease126 => {
            "网易邮箱 SMTP 认证失败，请确认已开启 SMTP 服务并使用客户端授权码"
        }
        ProviderKind::Outlook => {
            "Outlook SMTP 认证失败，请重新授权 Outlook 账号并确认已启用 SMTP.Send 权限"
        }
        ProviderKind::Custom => "SMTP 认证失败，请检查发件邮箱、密码及 SMTP 服务器配置",
    };
    AppError::Network(format!("{hint} ({code})"))
}

async fn starttls_handshake<S: AsyncRead + AsyncWrite + Unpin>(stream: S) -> AppResult<S> {
    let mut reader = BufReader::new(stream);
    let (code, _) = read_smtp_response(&mut reader).await?;
    if code != 220 {
        return Err(AppError::Network(format!(
            "SMTP 服务器未返回就绪状态 ({code})"
        )));
    }
    write_command(reader.get_mut(), "EHLO maildock.local\r\n").await?;
    let (code, lines) = read_smtp_response(&mut reader).await?;
    if code != 250 {
        return Err(AppError::Network(format!("SMTP EHLO 握手失败 ({code})")));
    }
    let caps = parse_ehlo_capabilities(&lines);
    if !caps.supports_starttls {
        return Err(AppError::Network(
            "SMTP 服务器不支持 STARTTLS 加密，已停止发送".into(),
        ));
    }
    write_command(reader.get_mut(), "STARTTLS\r\n").await?;
    let (code, _) = read_smtp_response(&mut reader).await?;
    if code != 220 {
        return Err(AppError::Network(format!(
            "SMTP 服务器拒绝 STARTTLS 加密升级 ({code})"
        )));
    }
    if !reader.buffer().is_empty() {
        return Err(AppError::Network("STARTTLS 响应后存在非法缓冲数据".into()));
    }
    Ok(reader.into_inner())
}

async fn run_smtp_session<S: AsyncRead + AsyncWrite + Unpin>(
    stream: S,
    provider: ProviderKind,
    auth: &ImapAuth,
    recipients: &ValidatedRecipients,
    mime_bytes: &[u8],
    read_greeting: bool,
) -> AppResult<()> {
    let mut reader = BufReader::new(stream);
    if read_greeting {
        let (code, _) = read_smtp_response(&mut reader).await?;
        if code != 220 {
            return Err(AppError::Network(format!(
                "SMTP 服务器未返回就绪状态 ({code})"
            )));
        }
    }

    write_command(reader.get_mut(), "EHLO maildock.local\r\n").await?;
    let (code, ehlo_lines) = read_smtp_response(&mut reader).await?;
    if code != 250 {
        return Err(AppError::Network(format!("SMTP EHLO 握手失败 ({code})")));
    }
    let caps = parse_ehlo_capabilities(&ehlo_lines);

    match auth {
        ImapAuth::XOAuth2(access_token) => {
            let sasl = STANDARD.encode(format!(
                "user={}\x01auth=Bearer {}\x01\x01",
                recipients.from_email, access_token
            ));
            write_command(reader.get_mut(), &format!("AUTH XOAUTH2 {sasl}\r\n")).await?;
            let (code, _) = read_smtp_response(&mut reader).await?;
            if code == 334 {
                // Acknowledge server error JSON challenge with empty line per RFC 7628 / XOAUTH2.
                write_command(reader.get_mut(), "\r\n").await?;
                let (final_code, _) = read_smtp_response(&mut reader).await?;
                return Err(smtp_auth_error(provider, true, final_code));
            }
            if code != 235 {
                return Err(smtp_auth_error(provider, true, code));
            }
        }
        ImapAuth::Password(password) => {
            if caps.has_auth("PLAIN") {
                let sasl = STANDARD.encode(format!("\0{}\0{}", recipients.from_email, password));
                write_command(reader.get_mut(), &format!("AUTH PLAIN {sasl}\r\n")).await?;
                let (code, _) = read_smtp_response(&mut reader).await?;
                if code != 235 {
                    return Err(smtp_auth_error(provider, false, code));
                }
            } else {
                write_command(reader.get_mut(), "AUTH LOGIN\r\n").await?;
                let (code, _) = read_smtp_response(&mut reader).await?;
                if code != 334 {
                    return Err(smtp_auth_error(provider, false, code));
                }
                write_command(
                    reader.get_mut(),
                    &format!("{}\r\n", STANDARD.encode(&recipients.from_email)),
                )
                .await?;
                let (code, _) = read_smtp_response(&mut reader).await?;
                if code != 334 {
                    return Err(smtp_auth_error(provider, false, code));
                }
                write_command(
                    reader.get_mut(),
                    &format!("{}\r\n", STANDARD.encode(password)),
                )
                .await?;
                let (code, _) = read_smtp_response(&mut reader).await?;
                if code != 235 {
                    return Err(smtp_auth_error(provider, false, code));
                }
            }
        }
    }

    write_command(
        reader.get_mut(),
        &format!("MAIL FROM:<{}>\r\n", recipients.from_email),
    )
    .await?;
    let (code, _) = read_smtp_response(&mut reader).await?;
    if code != 250 {
        return Err(AppError::Network(format!(
            "SMTP 拒绝发件人地址 ({code})，请确认发件邮箱与登录账号一致"
        )));
    }

    for rcpt in recipients.to.iter().chain(recipients.cc.iter()) {
        write_command(reader.get_mut(), &format!("RCPT TO:<{rcpt}>\r\n")).await?;
        let (code, _) = read_smtp_response(&mut reader).await?;
        if code != 250 && code != 251 {
            return Err(AppError::Network(format!(
                "SMTP 拒绝收件人 {rcpt} ({code})"
            )));
        }
    }

    write_command(reader.get_mut(), "DATA\r\n").await?;
    let (code, _) = read_smtp_response(&mut reader).await?;
    if code != 354 {
        return Err(AppError::Network(format!("SMTP 拒绝邮件正文传输 ({code})")));
    }

    let payload = dot_stuff(mime_bytes);
    timeout(IO_TIMEOUT, async {
        reader.get_mut().write_all(&payload).await?;
        reader.get_mut().flush().await
    })
    .await
    .map_err(|_| AppError::Network("发送邮件内容超时".into()))?
    .map_err(|e| AppError::Network(format!("发送邮件内容失败 ({e})")))?;

    let (code, _) = read_smtp_response(&mut reader).await?;
    if code != 250 {
        return Err(AppError::Network(format!(
            "SMTP 服务器未接受邮件 ({code})，请检查收件人、附件大小或发信频率限制"
        )));
    }

    let _ = write_command(reader.get_mut(), "QUIT\r\n").await;
    Ok(())
}

pub async fn send_smtp_mail(params: &SmtpSendParams) -> AppResult<SendMailResult> {
    validate_host(&params.smtp_host, params.smtp_port)?;
    let recipients = validate_recipients(&params.from_email, &params.input.to, &params.input.cc)?;
    let attachments = load_attachments(&params.input.attachments).await?;
    let (message_id, mime_bytes) = build_mime_message(
        &params.from_name,
        &recipients.from_email,
        &recipients.to,
        &recipients.cc,
        &params.input.subject,
        &params.input.text_body,
        params.input.in_reply_to.as_deref(),
        params.input.references.as_deref(),
        &attachments,
    )?;

    timeout(TOTAL_TIMEOUT, async {
        let tcp = connect_tcp(
            &params.smtp_host,
            params.smtp_port,
            params.proxy.as_ref(),
            CONNECT_TIMEOUT,
        )
        .await?;
        if params.implicit_tls {
            let tls = upgrade_tls(tcp, &params.smtp_host, CONNECT_TIMEOUT).await?;
            run_smtp_session(tls, params.provider, &params.auth, &recipients, &mime_bytes, true)
                .await
        } else {
            let tcp = starttls_handshake(tcp).await?;
            let tls = upgrade_tls(tcp, &params.smtp_host, CONNECT_TIMEOUT).await?;
            run_smtp_session(
                tls,
                params.provider,
                &params.auth,
                &recipients,
                &mime_bytes,
                false,
            )
            .await
        }
    })
    .await
    .map_err(|_| AppError::Network("发送邮件超时，请检查网络和 SMTP 设置".into()))??;

    Ok(SendMailResult {
        message_id,
        sent_at: Utc::now().timestamp(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::net::{TcpListener, TcpStream};

    #[test]
    fn mime_builder_utf8_cc_headers_and_attachments() {
        let att = LoadedAttachment {
            filename: "财务报表 2026.pdf".into(),
            mime_type: "application/pdf".into(),
            bytes: b"%PDF-1.7\n.dotline\n".to_vec(),
        };
        let (msg_id, raw) = build_mime_message(
            "张三",
            "sender@example.com",
            &["alice@example.org".into()],
            &["bob@example.net".into()],
            "测试主题：回复邮件",
            "你好！\n.单独点号行\n第二行",
            Some("<orig-1@example.org>"),
            Some("<orig-0@example.org> <orig-1@example.org>"),
            &[att],
        )
        .unwrap();

        assert!(msg_id.starts_with('<') && msg_id.ends_with("@example.com>"));
        let text = String::from_utf8(raw.clone()).unwrap();
        assert!(text.contains("From: =?UTF-8?B?"));
        assert!(text.contains("<sender@example.com>"));
        assert!(text.contains("To: alice@example.org\r\n"));
        assert!(text.contains("Cc: bob@example.net\r\n"));
        assert!(text.contains("Subject: =?UTF-8?B?"));
        assert!(text.contains("In-Reply-To: <orig-1@example.org>\r\n"));
        assert!(text.contains("References: <orig-0@example.org> <orig-1@example.org>\r\n"));
        assert!(text.contains("Content-Type: multipart/mixed; boundary=\"----=_MailDock_"));
        assert!(text.contains("filename*=UTF-8''%E8%B4%A2%E5%8A%A1%E6%8A%A5%E8%A1%A8%202026.pdf"));

        // Verify round-trip parsing with mail_parser!
        let parsed = mail_parser::MessageParser::default().parse(&raw).unwrap();
        assert_eq!(parsed.subject(), Some("测试主题：回复邮件"));
        assert_eq!(
            parsed.body_text(0).unwrap().replace("\r\n", "\n"),
            "你好！\n.单独点号行\n第二行"
        );
        assert_eq!(parsed.attachment_count(), 1);
        let first_att = parsed.attachment(0).unwrap();
        assert_eq!(first_att.contents(), b"%PDF-1.7\n.dotline\n");
    }

    #[test]
    fn dot_stuffing_escapes_leading_dots_and_terminates() {
        let stuffed = dot_stuff(b".first\r\nnormal\n.second\r\n.");
        assert_eq!(stuffed, b"..first\r\nnormal\r\n..second\r\n..\r\n.\r\n");
    }

    #[tokio::test]
    async fn validation_rejects_header_injection_invalid_rcpts_and_oversized_attachments() {
        // Header injection in recipients
        assert!(validate_recipients("a@example.com", &["b@example.com\r\nBcc:evil@x.com".into()], &[]).is_err());
        assert!(validate_recipients("a@example.com", &[], &[]).is_err());
        assert!(validate_recipients("a@example.com", &["not-an-email".into()], &[]).is_err());
        // >50 recipients
        let many: Vec<String> = (0..51).map(|i| format!("u{i}@example.com")).collect();
        assert!(validate_recipients("a@example.com", &many, &[]).is_err());

        // Header injection in subject / in_reply_to / references
        assert!(build_mime_message(
            "Me",
            "a@example.com",
            &["b@example.com".into()],
            &[],
            "Hi\r\nBcc: evil@example.com",
            "body",
            None,
            None,
            &[],
        )
        .is_err());
        assert!(build_mime_message(
            "Me",
            "a@example.com",
            &["b@example.com".into()],
            &[],
            "Ok",
            "body",
            Some("<id>\nX-Bad: 1"),
            None,
            &[],
        )
        .is_err());

        // Filename CRLF rejection
        let bad_att = OutgoingAttachment {
            filename: "a.txt\r\nX-Injected: 1".into(),
            mime_type: None,
            file_path: None,
            content_base64: Some(STANDARD.encode(b"hi")),
        };
        assert!(load_attachments(&[bad_att]).await.is_err());

        // >25 MB cap via base64
        let oversized = OutgoingAttachment {
            filename: "big.bin".into(),
            mime_type: None,
            file_path: None,
            content_base64: Some("A".repeat(35 * 1024 * 1024)),
        };
        assert!(load_attachments(&[oversized]).await.is_err());

        // >10 attachments cap
        let eleven: Vec<OutgoingAttachment> = (0..11)
            .map(|i| OutgoingAttachment {
                filename: format!("f{i}.txt"),
                mime_type: None,
                file_path: None,
                content_base64: Some(STANDARD.encode(b"x")),
            })
            .collect();
        assert!(load_attachments(&eleven).await.is_err());

        // File path attachment works cleanly
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("hello.txt");
        std::fs::write(&file, b"hello attachment").unwrap();
        let loaded = load_attachments(&[OutgoingAttachment {
            filename: "hello.txt".into(),
            mime_type: None,
            file_path: Some(file.to_str().unwrap().into()),
            content_base64: None,
        }])
        .await
        .unwrap();
        assert_eq!(loaded.len(), 1);
        assert_eq!(loaded[0].mime_type, "text/plain");
        assert_eq!(loaded[0].bytes, b"hello attachment");
    }

    async fn read_line_trimmed(reader: &mut BufReader<TcpStream>) -> String {
        let mut line = String::new();
        reader.read_line(&mut line).await.unwrap();
        line.trim_end_matches(['\r', '\n']).to_owned()
    }

    async fn read_data_body(reader: &mut BufReader<TcpStream>) -> String {
        let mut body = String::new();
        loop {
            let mut line = String::new();
            let n = reader.read_line(&mut line).await.unwrap();
            assert!(n > 0);
            if line == ".\r\n" {
                break;
            }
            body.push_str(&line);
        }
        body
    }

    #[tokio::test]
    async fn smtp_session_auth_plain_login_and_xoauth2() {
        // 1. AUTH PLAIN
        {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let server = tokio::spawn(async move {
                let (sock, _) = listener.accept().await.unwrap();
                let mut r = BufReader::new(sock);
                r.get_mut().write_all(b"220 mock.smtp ESMTP\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "EHLO maildock.local");
                r.get_mut()
                    .write_all(b"250-mock.smtp\r\n250 AUTH PLAIN LOGIN\r\n")
                    .await
                    .unwrap();
                let expected_plain = format!(
                    "AUTH PLAIN {}",
                    STANDARD.encode("\0sender@example.com\0secret123")
                );
                assert_eq!(read_line_trimmed(&mut r).await, expected_plain);
                r.get_mut().write_all(b"235 Auth ok\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "MAIL FROM:<sender@example.com>");
                r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "RCPT TO:<to@example.org>");
                r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "RCPT TO:<cc@example.org>");
                r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "DATA");
                r.get_mut().write_all(b"354 End with CRLF.CRLF\r\n").await.unwrap();
                let data = read_data_body(&mut r).await;
                assert!(data.contains("..dotline"));
                r.get_mut().write_all(b"250 Queued\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "QUIT");
            });
            let stream = TcpStream::connect(addr).await.unwrap();
            let rcpts = validate_recipients(
                "sender@example.com",
                &["to@example.org".into()],
                &["cc@example.org".into()],
            )
            .unwrap();
            run_smtp_session(
                stream,
                ProviderKind::Gmail,
                &ImapAuth::Password("secret123".into()),
                &rcpts,
                b"Subject: Hi\r\n\r\n.dotline\r\n",
                true,
            )
            .await
            .unwrap();
            server.await.unwrap();
        }

        // 2. AUTH LOGIN (when PLAIN is not advertised, e.g. QQ/163)
        {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let server = tokio::spawn(async move {
                let (sock, _) = listener.accept().await.unwrap();
                let mut r = BufReader::new(sock);
                r.get_mut().write_all(b"220 smtp.163.com\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "EHLO maildock.local");
                r.get_mut()
                    .write_all(b"250-smtp.163.com\r\n250 AUTH LOGIN\r\n")
                    .await
                    .unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "AUTH LOGIN");
                r.get_mut().write_all(b"334 VXNlcm5hbWU6\r\n").await.unwrap();
                assert_eq!(
                    read_line_trimmed(&mut r).await,
                    STANDARD.encode("sender@163.com")
                );
                r.get_mut().write_all(b"334 UGFzc3dvcmQ6\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, STANDARD.encode("authcode"));
                r.get_mut().write_all(b"235 Authentication successful\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "MAIL FROM:<sender@163.com>");
                r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "RCPT TO:<to@example.org>");
                r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "DATA");
                r.get_mut().write_all(b"354 Go ahead\r\n").await.unwrap();
                let _ = read_data_body(&mut r).await;
                r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "QUIT");
            });
            let stream = TcpStream::connect(addr).await.unwrap();
            let rcpts =
                validate_recipients("sender@163.com", &["to@example.org".into()], &[]).unwrap();
            run_smtp_session(
                stream,
                ProviderKind::Netease163,
                &ImapAuth::Password("authcode".into()),
                &rcpts,
                b"Subject: Test\r\n\r\nBody\r\n",
                true,
            )
            .await
            .unwrap();
            server.await.unwrap();
        }

        // 3. AUTH XOAUTH2 (success + 334 challenge failure with Outlook SMTP.Send hint)
        for succeed in [true, false] {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let server = tokio::spawn(async move {
                let (sock, _) = listener.accept().await.unwrap();
                let mut r = BufReader::new(sock);
                assert_eq!(read_line_trimmed(&mut r).await, "EHLO maildock.local");
                r.get_mut()
                    .write_all(b"250-smtp.office365.com\r\n250 AUTH XOAUTH2\r\n")
                    .await
                    .unwrap();
                let expected = format!(
                    "AUTH XOAUTH2 {}",
                    STANDARD.encode("user=me@outlook.com\x01auth=Bearer tok123\x01\x01")
                );
                assert_eq!(read_line_trimmed(&mut r).await, expected);
                if succeed {
                    r.get_mut().write_all(b"235 Auth ok\r\n").await.unwrap();
                    assert_eq!(read_line_trimmed(&mut r).await, "MAIL FROM:<me@outlook.com>");
                    r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                    assert_eq!(read_line_trimmed(&mut r).await, "RCPT TO:<to@example.org>");
                    r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                    assert_eq!(read_line_trimmed(&mut r).await, "DATA");
                    r.get_mut().write_all(b"354 Send\r\n").await.unwrap();
                    let _ = read_data_body(&mut r).await;
                    r.get_mut().write_all(b"250 OK\r\n").await.unwrap();
                    assert_eq!(read_line_trimmed(&mut r).await, "QUIT");
                } else {
                    r.get_mut().write_all(b"334 eyJzdGF0dXMiOiI0MDAifQ==\r\n").await.unwrap();
                    assert_eq!(read_line_trimmed(&mut r).await, "");
                    r.get_mut().write_all(b"535 5.7.3 Authentication unsuccessful\r\n").await.unwrap();
                }
            });
            let stream = TcpStream::connect(addr).await.unwrap();
            let rcpts =
                validate_recipients("me@outlook.com", &["to@example.org".into()], &[]).unwrap();
            let res = run_smtp_session(
                stream,
                ProviderKind::Outlook,
                &ImapAuth::XOAuth2("tok123".into()),
                &rcpts,
                b"Subject: OAuth\r\n\r\nBody\r\n",
                false,
            )
            .await;
            server.await.unwrap();
            if succeed {
                assert!(res.is_ok());
            } else {
                let err = res.unwrap_err().to_string();
                assert!(err.contains("SMTP.Send"), "expected SMTP.Send hint, got {err}");
            }
        }
    }

    #[tokio::test]
    async fn starttls_handshake_negotiates_and_rejects_downgrade() {
        for advertised in [true, false] {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let server = tokio::spawn(async move {
                let (sock, _) = listener.accept().await.unwrap();
                let mut r = BufReader::new(sock);
                r.get_mut().write_all(b"220 smtp.test ESMTP\r\n").await.unwrap();
                assert_eq!(read_line_trimmed(&mut r).await, "EHLO maildock.local");
                if advertised {
                    r.get_mut()
                        .write_all(b"250-smtp.test\r\n250-STARTTLS\r\n250 AUTH PLAIN\r\n")
                        .await
                        .unwrap();
                    assert_eq!(read_line_trimmed(&mut r).await, "STARTTLS");
                    r.get_mut().write_all(b"220 Ready to start TLS\r\n").await.unwrap();
                } else {
                    r.get_mut()
                        .write_all(b"250-smtp.test\r\n250 AUTH PLAIN\r\n")
                        .await
                        .unwrap();
                }
            });
            let stream = TcpStream::connect(addr).await.unwrap();
            let res = starttls_handshake(stream).await;
            server.await.unwrap();
            if advertised {
                assert!(res.is_ok());
            } else {
                assert!(res.unwrap_err().to_string().contains("STARTTLS"));
            }
        }
    }
}
