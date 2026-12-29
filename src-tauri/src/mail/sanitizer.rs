use ammonia::{Builder, UrlRelative};
use regex::Regex;
use std::{
    borrow::Cow,
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc, LazyLock,
    },
};

#[derive(Debug, Clone)]
pub struct SanitizedHtml {
    pub html: String,
    pub has_remote_images: bool,
}

fn remote(value: &str) -> bool {
    let s = value.trim_start();
    s.starts_with("//")
        || s.get(..5).is_some_and(|p| p.eq_ignore_ascii_case("http:"))
        || s.get(..6).is_some_and(|p| p.eq_ignore_ascii_case("https:"))
}

fn image_allowed(value: &str, allow: bool) -> bool {
    let value = value.trim();
    (allow && remote(value))
        || value
            .get(..11)
            .is_some_and(|p| p.eq_ignore_ascii_case("data:image/"))
}

const DARK_READER: &str = "
    :root { color-scheme: dark; }
    body { background: #0f1115; color: #e4e4e7; }
    a { color: #60a5fa; }
    blockquote { border-left-color: #3f3f46; color: #a1a1aa; }
    hr, table, td, th { border-color: #27272a; }
    pre, code { background: #18181b; color: #e4e4e7; }";

const LIGHT_READER: &str = "
    :root { color-scheme: light; }
    body { background: #ffffff; color: #18181b; }
    a { color: #1d4ed8; }
    blockquote { border-left-color: #d4d4d8; color: #52525b; }
    hr, table, td, th { border-color: #e4e4e7; }
    pre, code { background: #f4f4f5; color: #18181b; }";

pub fn sanitize_email_html(
    raw_html: &str,
    allow_remote_images: bool,
    dark_mode: bool,
) -> SanitizedHtml {
    static CSS_REMOTE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"(?i)url\(\s*['"]?\s*(?:https?:|//)"#).unwrap());
    // Ammonia parses a fragment, so the HTML parser discards the outer body attributes.
    static BODY_REMOTE: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r#"(?i)<body\b[^>]*\s(?:background\s*=\s*['"]?\s*|style\s*=[^>]*url\(\s*['"]?\s*)(?:https?:|//)"#).unwrap()
    });
    static BACKGROUND: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r#"(?i)(?:^|;)\s*background(?:-image)?\s*:\s*url\(\s*['"]?((?:https?://|//)[^'"()\\\s<>]+)['"]?\s*\)"#).unwrap()
    });
    let detected = Arc::new(AtomicBool::new(BODY_REMOTE.is_match(raw_html)));
    let flag = Arc::clone(&detected);
    let fragment = Builder::default()
        .add_url_schemes(&["data"])
        .url_relative(UrlRelative::PassThrough)
        .add_generic_attributes(&["background", "style"])
        .add_tag_attributes("img", &["srcset"])
        .attribute_filter(move |tag, attr, value| {
            let external = match (tag, attr) {
                (_, "style") => CSS_REMOTE.is_match(value),
                ("img", "srcset") => value.split(',').any(remote),
                ("img", "src") | (_, "background") => remote(value),
                _ => false,
            };
            if external {
                flag.store(true, Ordering::Relaxed);
            }
            match (tag, attr) {
                // Rebuild only a single background image. Never forward arbitrary CSS.
                (_, "style") if allow_remote_images => BACKGROUND
                    .captures(value)
                    .map(|c| Cow::Owned(format!("background-image:url('{}')", &c[1]))),
                (_, "style") => None,
                ("img", "src") | (_, "background") if image_allowed(value, allow_remote_images) => {
                    Some(Cow::Borrowed(value))
                }
                ("img", "srcset") if allow_remote_images && value.split(',').all(remote) => {
                    Some(Cow::Borrowed(value))
                }
                (_, "src" | "srcset" | "background") => None,
                (_, "href") if !remote(value) && !value.starts_with("mailto:") => None,
                _ => Some(Cow::Borrowed(value)),
            }
        })
        .clean(raw_html)
        .to_string();
    let images = if allow_remote_images {
        "data: https: http:"
    } else {
        "data:"
    };
    let theme = if dark_mode { DARK_READER } else { LIGHT_READER };
    let html = format!(
        r#"<!doctype html><html><head><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src {images}; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; object-src 'none'"><meta name="viewport" content="width=device-width,initial-scale=1"><style>body{{overflow-wrap:anywhere;font:1rem/1.5 system-ui}}img,table{{max-width:100%}}img{{height:auto}}pre{{white-space:pre-wrap}}blockquote{{border-left:3px solid;padding-left:1em}}{theme}</style></head><body>{fragment}</body></html>"#
    );
    SanitizedHtml {
        html,
        has_remote_images: detected.load(Ordering::Relaxed),
    }
}

pub fn html_to_plain_text(raw_html: &str) -> String {
    let clean = ammonia::clean(raw_html);
    mail_parser::decoders::html::html_to_text(&clean)
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dark_reader_preserves_csp_and_image_blocking() {
        let raw = "<img src='https://tracker/pixel'><script>alert(1)</script>";
        let dark = sanitize_email_html(raw, false, true);
        assert!(
            dark.has_remote_images
                && !dark.html.contains("tracker")
                && !dark.html.contains("<script")
        );
        for style in [
            "color-scheme: dark",
            "#0f1115",
            "#60a5fa",
            "default-src 'none'; img-src data:;",
            "object-src 'none'",
        ] {
            assert!(dark.html.contains(style));
        }
        assert!(sanitize_email_html(raw, false, false)
            .html
            .contains("#ffffff"));
    }

    #[test]
    fn removes_active_content() {
        let out = sanitize_email_html(
            r#"<script>alert(1)</script><iframe></iframe><form><input></form><a href="javascript:bad()" onclick="bad()">ok</a><img onerror=bad()><a href="data:text/html,bad">x</a>"#,
            true,
            false,
        );
        for bad in [
            "<script",
            "alert(",
            "<iframe",
            "<form",
            "<input",
            "onclick",
            "onerror",
            "javascript:",
            "data:text",
        ] {
            assert!(!out.html.contains(bad), "{bad}");
        }
    }

    #[test]
    fn blocks_each_remote_source() {
        for raw in [
            r#"<img src="https://tracker/x">"#,
            r#"<img srcset="http://tracker/y 2x">"#,
            r#"<table background="//tracker/z"></table>"#,
            r#"<p style="background:url('HTTPS://tracker/p')">x</p>"#,
        ] {
            let out = sanitize_email_html(raw, false, false);
            assert!(out.has_remote_images, "{raw}");
            assert!(!out.html.contains("tracker"));
            assert!(out.html.contains("img-src data:;"));
        }
    }

    #[test]
    fn explicit_allow() {
        let out = sanitize_email_html("<img src='https://tracker/img'>", true, false);
        assert!(out.has_remote_images && out.html.contains("https://tracker/img"));
        assert!(out.html.contains("img-src data: https: http:"));
    }

    #[test]
    fn document_background_and_safe_css() {
        let blocked = sanitize_email_html(
            "<body background='https://tracker/bg'>text</body>",
            false,
            false,
        );
        assert!(blocked.has_remote_images && !blocked.html.contains("tracker"));
        let allowed = sanitize_email_html(
            "<p style=\"background:url('https://tracker/bg');position:fixed\">text</p>",
            true,
            false,
        );
        assert!(allowed.has_remote_images && allowed.html.contains("https://tracker/bg"));
        assert!(!allowed.html.contains("fixed"));
    }

    #[test]
    fn keeps_inline_images() {
        let out = sanitize_email_html("<img src='data:image/png;base64,AABB'>", false, false);
        assert!(!out.has_remote_images);
        assert!(out.html.contains("data:image/png;base64,AABB"));
    }

    #[test]
    fn visible_text_only() {
        assert_eq!(
            html_to_plain_text("<style>bad</style><p>A &amp; B</p><script>bad</script>"),
            "A & B"
        );
    }
}
