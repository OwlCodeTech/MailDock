use super::{
    otp::{classify_mail, extract_action_links, extract_otp},
    sanitizer::html_to_plain_text,
};
use crate::models::MailCategory;
use base64::{engine::general_purpose::STANDARD, Engine};
use mail_parser::{Message, MessageParser, MimeHeaders, PartType};
use regex::Regex;
use std::{collections::HashMap, sync::LazyLock};

#[derive(Debug, Clone)]
pub struct ParsedEmail {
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
    ParsedEmail {
        category: classify_mail(&subject, text_body.as_deref(), alternative, otp.is_some()),
        has_action_link: !extract_action_links(&subject, text_body.as_deref(), html).is_empty(),
        message_id: msg.and_then(Message::message_id).map(str::to_owned),
        subject,
        from_name: from.and_then(|a| a.name()).unwrap_or_default().to_owned(),
        from_email: from
            .and_then(|a| a.address())
            .unwrap_or_default()
            .to_owned(),
        to_raw: msg
            .and_then(Message::to)
            .map(|to| {
                to.iter()
                    .filter_map(|a| a.address())
                    .collect::<Vec<_>>()
                    .join(", ")
            })
            .unwrap_or_default(),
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
}
