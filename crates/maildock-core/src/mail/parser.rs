pub use super::otp::MailHeaderSignals;
use super::{
    otp::{classify_mail_with_headers, extract_action_links, extract_otp},
    sanitizer::html_to_plain_text,
};
use crate::{
    error::{AppError, AppResult},
    models::{classify_attachment_kind, AttachmentFileKind, MailCategory},
};
use base64::{engine::general_purpose::STANDARD, Engine};
use mail_parser::{HeaderValue, Message, MessageParser, MessagePart, MimeHeaders, PartType};
use regex::Regex;
use std::{
    collections::{HashMap, HashSet},
    sync::LazyLock,
};

pub const MAX_ATTACHMENT_BYTES: u64 = 50 * 1024 * 1024;

#[derive(Debug, Clone)]
pub struct ParsedAttachment {
    pub part_index: u32,
    pub filename: String,
    pub mime_type: String,
    pub file_kind: AttachmentFileKind,
    pub size_bytes: u64,
}

fn part_metadata(part: &MessagePart<'_>, part_index: u32) -> Option<ParsedAttachment> {
    let size_bytes = part.contents().len() as u64;
    if size_bytes == 0 {
        return None;
    }
    let mime_type = part
        .content_type()
        .and_then(|t| {
            t.subtype()
                .map(|s| format!("{}/{s}", t.ctype()).to_ascii_lowercase())
        })
        .unwrap_or_else(|| "application/octet-stream".into());
    let filename = part
        .attachment_name()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
        .unwrap_or_else(|| {
            let ext = mime_type
                .split_once('/')
                .map(|(_, s)| s)
                .filter(|s| {
                    !s.is_empty() && s.len() <= 12 && s.bytes().all(|b| b.is_ascii_alphanumeric())
                })
                .unwrap_or("bin");
            format!("attachment_{part_index}.{ext}")
        });
    Some(ParsedAttachment {
        part_index,
        file_kind: classify_attachment_kind(&mime_type, &filename),
        filename,
        mime_type,
        size_bytes,
    })
}

pub fn extract_attachment_bytes(
    raw: &[u8],
    part_index: u32,
) -> AppResult<(String, String, Vec<u8>)> {
    let mut msg = MessageParser::default()
        .parse(raw)
        .ok_or_else(|| AppError::Validation("邮件格式无效".into()))?;
    let meta = msg
        .attachment(part_index)
        .and_then(|part| part_metadata(part, part_index))
        .ok_or_else(|| AppError::NotFound("附件不存在或为空".into()))?;
    if meta.size_bytes > MAX_ATTACHMENT_BYTES {
        return Err(AppError::Validation("附件超过 50 MB".into()));
    }
    // Reuse the decoder's allocation for base64 and quoted-printable parts.
    let part = msg
        .parts
        .swap_remove(msg.attachments[part_index as usize] as usize);
    drop(msg);
    let bytes = match part.body {
        PartType::Binary(data) | PartType::InlineBinary(data) => data.into_owned(),
        PartType::Text(text) | PartType::Html(text) => text.into_owned().into_bytes(),
        _ => part.contents().to_vec(),
    };
    Ok((meta.filename, meta.mime_type, bytes))
}

#[derive(Debug, Clone)]
pub struct ParsedEmail {
    pub attachments: Vec<ParsedAttachment>,
    pub category: MailCategory,
    pub has_action_link: bool,
    pub message_id: Option<String>,
    pub subject: String,
    pub from_name: String,
    pub from_email: String,
    pub to_raw: String,
    pub date_ts: i64,
    pub snippet: String,
    pub text_body: Option<String>,
    pub html_body: Option<String>,
    pub otp_code: Option<String>,
    pub otp_confidence: u8,
}

fn embed_images(message: &Message<'_>, html: &str, mut remaining: usize) -> String {
    static CID: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"(?i)cid:([^"'\s<>()]+)"#).unwrap());
    let mut images = HashMap::new();
    for part in &message.parts {
        let (Some(id), Some(mime)) = (part.content_id(), part.content_type()) else {
            continue;
        };
        let Some(subtype) = mime.subtype() else {
            continue;
        };
        if !mime.ctype().eq_ignore_ascii_case("image")
            || !subtype
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"+.-".contains(&b))
        {
            continue;
        }
        let bytes = part.contents();
        if !bytes.is_empty() && bytes.len() <= 2 * 1024 * 1024 {
            images.insert(id, (subtype, bytes));
        }
    }
    // Count encoded data and the data URI prefix for each reference.
    let uri_size = |kind: &str, data: &[u8]| {
        data.len().div_ceil(3) * 4 + kind.len() + "data:image/;base64,".len()
    };
    CID.replace_all(html, |captures: &regex::Captures<'_>| {
        match images.get(&captures[1]) {
            Some((kind, data)) if uri_size(kind, data) <= remaining => {
                remaining -= uri_size(kind, data);
                format!("data:image/{kind};base64,{}", STANDARD.encode(data))
            }
            _ => captures[0].to_owned(),
        }
    })
    .into_owned()
}

fn push_valid_addresses(raw: &str, seen: &mut HashSet<String>, out: &mut Vec<String>) {
    for part in raw.split([',', ';']) {
        let trimmed = part.trim();
        if trimmed.is_empty() {
            continue;
        }
        let candidate = match (trimmed.rfind('<'), trimmed.rfind('>')) {
            (Some(lt), Some(gt)) if lt < gt => trimmed[lt + 1..gt].trim(),
            _ => trimmed
                .trim_matches(|c| c == '"' || c == '\'' || c == '<' || c == '>')
                .trim(),
        };
        let Some((local, host)) = candidate.split_once('@') else {
            continue;
        };
        if local.is_empty()
            || host.is_empty()
            || host.contains('@')
            || candidate
                .chars()
                .any(|c| c.is_whitespace() || matches!(c, '<' | '>' | ',' | ';'))
        {
            continue;
        }
        let key = candidate.to_ascii_lowercase();
        if seen.insert(key) {
            out.push(candidate.to_owned());
        }
    }
}

fn extract_header_addresses(msg: &Message<'_>, header_name: &str) -> Vec<String> {
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for header in msg.headers() {
        if !header.name.as_str().eq_ignore_ascii_case(header_name) {
            continue;
        }
        match &header.value {
            HeaderValue::Address(addr) => {
                for item in addr.iter() {
                    if let Some(email) = item.address() {
                        push_valid_addresses(email, &mut seen, &mut out);
                    }
                }
            }
            HeaderValue::Text(text) => push_valid_addresses(text, &mut seen, &mut out),
            HeaderValue::TextList(list) => {
                for text in list {
                    push_valid_addresses(text, &mut seen, &mut out);
                }
            }
            _ => {}
        }
    }
    out
}

fn extract_to_raw(msg: Option<&Message<'_>>) -> String {
    let Some(msg) = msg else {
        return String::new();
    };
    let to_addrs = msg
        .to()
        .map(|to| {
            let mut seen = HashSet::new();
            let mut out = Vec::new();
            for item in to.iter() {
                if let Some(email) = item.address() {
                    push_valid_addresses(email, &mut seen, &mut out);
                }
            }
            out
        })
        .unwrap_or_default();
    if !to_addrs.is_empty() {
        return to_addrs.join(", ");
    }
    for header_name in ["X-Original-To", "Delivered-To"] {
        let fallback = extract_header_addresses(msg, header_name);
        if !fallback.is_empty() {
            return fallback.join(", ");
        }
    }
    String::new()
}

fn header_value_is_non_empty(value: &HeaderValue<'_>) -> bool {
    match value {
        HeaderValue::Empty => false,
        HeaderValue::Text(text) => !text.trim().is_empty(),
        HeaderValue::TextList(list) => list.iter().any(|t| !t.trim().is_empty()),
        HeaderValue::Address(addr) => addr.iter().any(|item| {
            item.address().is_some_and(|s| !s.trim().is_empty())
                || item.name().is_some_and(|s| !s.trim().is_empty())
        }),
        _ => true,
    }
}

fn header_value_has_any_token(value: &HeaderValue<'_>, expected: &[&str]) -> bool {
    let mut texts = Vec::new();
    match value {
        HeaderValue::Text(text) => texts.push(text.as_ref()),
        HeaderValue::TextList(list) => {
            for text in list {
                texts.push(text.as_ref());
            }
        }
        _ => return false,
    }
    texts.into_iter().any(|text| {
        text.split(|c: char| c.is_whitespace() || matches!(c, ',' | ';' | '='))
            .map(|token| token.trim().to_ascii_lowercase())
            .any(|token| expected.iter().any(|e| token == *e))
    })
}

fn extract_header_signals(msg: Option<&Message<'_>>) -> MailHeaderSignals {
    let Some(msg) = msg else {
        return MailHeaderSignals::default();
    };
    let mut signals = MailHeaderSignals::default();
    for header in msg.headers() {
        let name = header.name.as_str();
        if !header_value_is_non_empty(&header.value) {
            continue;
        }
        if name.eq_ignore_ascii_case("List-Unsubscribe")
            || name.eq_ignore_ascii_case("List-Unsubscribe-Post")
        {
            signals.has_list_unsubscribe = true;
        } else if name.eq_ignore_ascii_case("List-Id") {
            signals.has_list_id = true;
        } else if name.eq_ignore_ascii_case("Precedence") {
            if header_value_has_any_token(&header.value, &["bulk", "list", "junk"]) {
                signals.is_bulk_precedence = true;
            }
        } else if name.eq_ignore_ascii_case("Auto-Submitted") {
            if header_value_has_any_token(&header.value, &["auto-generated", "auto-replied"]) {
                signals.is_auto_generated = true;
            }
        } else if name.eq_ignore_ascii_case("X-Auto-Response-Suppress") {
            signals.is_auto_generated = true;
        } else if [
            "X-Campaign",
            "X-Campaign-Id",
            "X-CampaignID",
            "X-MC-Tags",
            "X-Mailgun-Campaign-Id",
            "X-Mailgun-Variables",
            "X-Sendgrid-EID",
            "X-SG-EID",
            "X-SES-Message-Tags",
            "Feedback-ID",
        ]
        .iter()
        .any(|h| name.eq_ignore_ascii_case(h))
        {
            signals.has_esp_campaign_header = true;
        }
    }
    signals
}

pub fn parse_raw_email(raw: &[u8], fallback_date_ts: i64) -> ParsedEmail {
    parse_with_cid_limit(
        raw,
        fallback_date_ts,
        crate::sync::SyncPolicy::desktop().max_cid_expand_bytes,
    )
}

pub fn parse_with_cid_limit(
    raw: &[u8],
    fallback_date_ts: i64,
    max_cid_expand_bytes: usize,
) -> ParsedEmail {
    let message = MessageParser::default().parse(raw);
    let msg = message.as_ref();
    let from = msg.and_then(Message::from).and_then(|a| a.first());
    let subject = msg
        .and_then(Message::subject)
        .unwrap_or_default()
        .to_owned();
    let mut text_body = msg.and_then(|m| {
        m.text_bodies().find_map(|part| match &part.body {
            PartType::Text(text) if !text.trim().is_empty() => Some(text.trim().to_owned()),
            _ => None,
        })
    });
    let html = msg.and_then(|m| {
        m.html_bodies().find_map(|part| match &part.body {
            PartType::Html(html) => Some(html.as_ref()),
            _ => None,
        })
    });
    let alternative = if text_body.is_none() {
        text_body = html.map(html_to_plain_text);
        None
    } else {
        html
    };
    let otp = extract_otp(&subject, text_body.as_deref(), alternative);
    let snippet = text_body
        .as_deref()
        .unwrap_or_default()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .chars()
        .take(160)
        .collect();
    let from_email = from
        .and_then(|a| a.address())
        .unwrap_or_default()
        .to_owned();
    let signals = extract_header_signals(msg);
    ParsedEmail {
        attachments: msg
            .into_iter()
            .flat_map(|m| m.attachments().enumerate())
            .filter_map(|(i, part)| part_metadata(part, i as u32))
            .collect(),
        category: classify_mail_with_headers(
            &subject,
            text_body.as_deref(),
            alternative,
            otp.is_some(),
            &from_email,
            &signals,
        ),
        has_action_link: !extract_action_links(&subject, text_body.as_deref(), html).is_empty(),
        message_id: msg.and_then(Message::message_id).map(str::to_owned),
        subject,
        from_name: from.and_then(|a| a.name()).unwrap_or_default().to_owned(),
        from_email,
        to_raw: extract_to_raw(msg),
        date_ts: msg
            .and_then(Message::date)
            .map(|d| d.to_timestamp())
            .unwrap_or(fallback_date_ts),
        snippet,
        text_body,
        html_body: msg
            .zip(html)
            .map(|(m, h)| embed_images(m, h, max_cid_expand_bytes)),
        otp_code: otp.as_ref().map(|o| o.code.clone()),
        otp_confidence: otp.map_or(0, |o| o.confidence),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_oversized_binary_attachment() {
        let mut raw=b"Content-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=huge\r\nContent-Transfer-Encoding: binary\r\n\r\n".to_vec();
        raw.resize(raw.len() + MAX_ATTACHMENT_BYTES as usize + 1, 0);
        assert!(matches!(
            extract_attachment_bytes(&raw, 0),
            Err(AppError::Validation(_))
        ));
    }

    #[test]
    fn attachment_metadata_and_extraction() -> AppResult<()> {
        use AttachmentFileKind::*;
        let parts = [
            ("image/png", "photo.png", Image),
            ("video/mp4", "clip.mp4", Video),
            ("application/pdf", "invoice.pdf", Document),
            ("application/zip", "files.zip", Archive),
        ];
        let mut raw=String::from("Content-Type: multipart/mixed; boundary=b\r\n\r\n--b\r\nContent-Type: text/plain\r\n\r\nhello\r\n--b\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=empty\r\n\r\n\r\n");
        for (mime, name, _) in parts {
            raw.push_str(&format!("--b\r\nContent-Type: {mime}\r\nContent-Disposition: attachment; filename=\"{name}\"\r\nContent-Transfer-Encoding: base64\r\n\r\nAAEC/w==\r\n"));
        }
        raw.push_str("--b--\r\n");
        let parsed = parse_raw_email(raw.as_bytes(), 0);
        assert_eq!(parsed.attachments.len(), 4);
        for (index, (meta, (mime, name, kind))) in parsed.attachments.iter().zip(parts).enumerate()
        {
            assert_eq!(meta.part_index, index as u32 + 1);
            assert_eq!(meta.file_kind, kind);
            assert_eq!(meta.size_bytes, 4);
            assert_eq!(
                extract_attachment_bytes(raw.as_bytes(), meta.part_index)?,
                (name.into(), mime.into(), vec![0, 1, 2, 255])
            );
        }
        assert!(extract_attachment_bytes(raw.as_bytes(), 0).is_err());
        assert!(extract_attachment_bytes(raw.as_bytes(), 5).is_err());
        for (mime, name, kind) in [
            ("application/octet-stream", "SONG.OpUs", Audio),
            ("application/vnd.ms-excel", "x", Document),
            ("application/x-7z-compressed", "x", Archive),
            ("text/csv", "x", Document),
            ("application/octet-stream", "x", Other),
        ] {
            assert_eq!(classify_attachment_kind(mime, name), kind);
        }
        Ok(())
    }

    #[test]
    fn html_magic_link_and_category() {
        let mail = parse_raw_email(b"Subject: Security alert\r\nContent-Type: text/html\r\n\r\n<a href='https://example.com/t/1'>Confirm</a>",0);
        assert!(mail.has_action_link);
        assert_eq!(mail.category, MailCategory::Security);
    }

    #[test]
    fn english() {
        let mail = parse_raw_email(b"From: Mail Dock <sender@example.com>\r\nTo: me@local\r\nSubject: =?UTF-8?Q?Login_code?=\r\nMessage-ID: <one@test>\r\nDate: Thu, 01 Jan 1970 00:01:00 +0000\r\n\r\nYour OTP is 012345.",0);
        assert_eq!(mail.subject, "Login code");
        assert_eq!(mail.message_id.as_deref(), Some("one@test"));
        assert_eq!(mail.from_email, "sender@example.com");
        assert_eq!(mail.from_name, "Mail Dock");
        assert_eq!(mail.to_raw, "me@local");
        assert_eq!(mail.date_ts, 60);
        assert_eq!(mail.otp_code.as_deref(), Some("012345"));
        assert!(mail.html_body.is_none());
    }

    #[test]
    fn chinese_charsets() {
        for charset in ["GBK", "GB18030"] {
            let mut raw =
                format!("Content-Type: text/plain; charset={charset}\r\n\r\n").into_bytes();
            raw.extend_from_slice(b"\xd1\xe9\xd6\xa4\xc2\xeb: 543210");
            let mail = parse_raw_email(&raw, 123);
            assert_eq!(mail.snippet, "验证码: 543210");
            assert_eq!(mail.otp_code.as_deref(), Some("543210"));
            assert_eq!(mail.date_ts, 123);
        }
    }

    #[test]
    fn alternative() {
        let mail = parse_raw_email(b"Content-Type: multipart/alternative; boundary=b\r\n\r\n--b\r\nContent-Type: text/plain\r\n\r\nPlain    text\r\n--b\r\nContent-Type: text/html\r\n\r\n<b>OTP: 123456</b>\r\n--b--\r\n",0);
        assert_eq!(mail.snippet, "Plain text");
        assert!(mail.html_body.unwrap().contains("<b>"));
        assert_eq!(mail.otp_code.as_deref(), Some("123456"));
    }

    #[test]
    fn related_image() {
        let mail = parse_raw_email(b"Content-Type: multipart/related; boundary=b\r\n\r\n--b\r\nContent-Type: text/html\r\n\r\n<p>Hi</p><img src=\"cid:logo\">\r\n--b\r\nContent-Type: image/png\r\nContent-ID: <logo>\r\nContent-Transfer-Encoding: base64\r\n\r\nYWJj\r\n--b--\r\n",0);
        assert!(mail
            .html_body
            .unwrap()
            .contains("data:image/png;base64,YWJj"));
        assert_eq!(mail.snippet, "Hi");
        assert_eq!(mail.attachments[0].filename, "attachment_0.png");
    }

    #[test]
    fn oversized_image_stays_unresolved() {
        let raw = format!("Content-Type: multipart/related; boundary=b\r\n\r\n--b\r\nContent-Type: text/html\r\n\r\n<img src=\"cid:large\">\r\n--b\r\nContent-Type: image/png\r\nContent-ID: <large>\r\nContent-Transfer-Encoding: binary\r\n\r\n{}\r\n--b--\r\n", "a".repeat(2 * 1024 * 1024 + 1));
        let parsed = parse_raw_email(raw.as_bytes(), 0);
        assert!(parsed.html_body.unwrap().contains("cid:large"));
    }

    #[test]
    fn unicode_snippet_and_empty() {
        assert_eq!(parse_raw_email(&[], 42).date_ts, 42);
        let raw = format!("Subject: test\r\n\r\n{}", "好".repeat(200));
        assert_eq!(
            parse_raw_email(raw.as_bytes(), 0).snippet.chars().count(),
            160
        );
    }

    #[test]
    fn preserves_to_header_and_falls_back_to_original_or_delivered_to() {
        let normal = parse_raw_email(
            b"From: GitHub <noreply@github.com>\r\nTo: github@mydomain.com\r\nX-Original-To: other@mydomain.com\r\nSubject: Verify\r\n\r\nHello",
            0,
        );
        assert_eq!(normal.to_raw, "github@mydomain.com");

        let x_original_to = parse_raw_email(
            b"From: Sender <noreply@service.com>\r\nX-Original-To: <hidden@mydomain.com>\r\nX-Original-To: HIDDEN@mydomain.com\r\nDelivered-To: main@gmail.com\r\nSubject: BCC forward\r\n\r\nHello",
            0,
        );
        assert_eq!(x_original_to.to_raw, "hidden@mydomain.com");

        let delivered_to = parse_raw_email(
            b"From: Sender <noreply@service.com>\r\nTo: undisclosed-recipients:;\r\nDelivered-To: hidden@mydomain.com\r\nDelivered-To: Second <second@mydomain.com>\r\nDelivered-To: HIDDEN@mydomain.com\r\nSubject: Delivered fallback\r\n\r\nHello",
            0,
        );
        assert_eq!(
            delivered_to.to_raw,
            "hidden@mydomain.com, second@mydomain.com"
        );
    }

    #[test]
    fn header_signals_classify_promotions_without_overriding_important_mail() {
        let newsletter = parse_raw_email(
            "From: Digest <updates@news.example.com>\r\nList-Unsubscribe: <https://example.com/unsub>\r\nSubject: Weekly roundup\r\n\r\nManage your email subscription or 取消订阅."
                .as_bytes(),
            0,
        );
        assert_eq!(newsletter.category, MailCategory::Promotion);

        let bulk_list = parse_raw_email(
            b"From: Announcements <info@brand.com>\r\nPrecedence: bulk\r\nSubject: Product news\r\n\r\nHello world.",
            0,
        );
        assert_eq!(bulk_list.category, MailCategory::Promotion);

        let otp_with_unsub = parse_raw_email(
            b"From: Auth <noreply@service.com>\r\nList-Unsubscribe: <mailto:unsub@service.com>\r\nSubject: Login code\r\n\r\nYour verification code is 654321.",
            0,
        );
        assert_eq!(otp_with_unsub.category, MailCategory::Otp);

        let billing_with_unsub = parse_raw_email(
            b"From: Billing <billing@service.com>\r\nList-Id: <billing.service.com>\r\nSubject: Invoice #42\r\n\r\nYour receipt is attached.",
            0,
        );
        assert_eq!(billing_with_unsub.category, MailCategory::Billing);

        let human = parse_raw_email(
            b"From: Alice <alice@company.com>\r\nTo: me@company.com\r\nSubject: Hello, MailDock\r\n\r\nLet's meet at 3pm.",
            0,
        );
        assert_eq!(human.category, MailCategory::General);
    }
}
