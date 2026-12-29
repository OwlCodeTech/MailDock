use super::sanitizer::html_to_plain_text;
use regex::Regex;
use std::sync::LazyLock;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OtpMatch {
    pub code: String,
    pub confidence: u8,
}

static CUE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(
    r"(?i)验证码|校验码|动态(?:码|密码)|安全码|一次性(?:密码|口令)|登录码|确认码|认证码|驗證碼|\b(?:(?:verification|security|login|log[ -]in|sign[ -]?in|authentication|confirmation|access|reset|activation|auth|password reset|two[ -]factor|one[ -]time)[ -]+(?:code|pin|passcode|password)|passcode|otp|2fa|mfa)\b"
).unwrap()
});

static NOISE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        r"(?i)(?:https?://|www\.)[^\s<>]+|[\w.+-]+@[\w.-]+|#[a-f0-9]{3,8}\b",
        r"|[0-9]{4}[-/.][0-9]{1,2}[-/.][0-9]{1,2}|[0-9]{1,2}[-/.][0-9]{1,2}[-/.][0-9]{4}",
        r"|[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?|(?:[$¥￥€£]|USD|CNY|RMB|EUR)\s*[0-9][0-9,.]*",
        r"|[0-9][0-9,.]*\s*(?:元|美元|USD|CNY|EUR|RMB)|[0-9]+\.[0-9]{2}\b",
        r"|\+?[0-9](?:[- ()]*[0-9]){8,}|[0-9]{3}[-. ][0-9]{4}\b",
        r"|[0-9]{3}\.[0-9]{3}\.[0-9]{4}|(?:order|invoice|ticket|reference|phone|call|订单号|手机号)\s*(?:number|no\.?)?\s*[:#：]?\s*[0-9]{4,8}"
    ))
    .unwrap()
});

static TOKEN: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(
    r"(?-u:\b)(?:[0-9]{3}[- ][0-9]{3}|[0-9]{4}[- ][0-9]{4}|[0-9](?: [0-9]){3,7}|[0-9]{4,8}|[A-Z0-9]{6,8})(?-u:\b)"
).unwrap()
});

static BRIDGE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)^(?:[\s:：,，.。!！【】()（）\-–—*'是为您的]|is|your|code|otp|the|equals)*$")
        .unwrap()
});

fn scan(text: &str, subject_cued: bool) -> Option<OtpMatch> {
    let visible = NOISE.replace_all(text, " … ");
    let mut cues = CUE.find_iter(&visible).peekable();
    let mut previous = None;
    let mut best = None;
    for token in TOKEN.find_iter(&visible) {
        while cues.peek().is_some_and(|cue| cue.end() <= token.start()) {
            previous = cues.next();
        }
        let before = previous.map(|cue| &visible[cue.end()..token.start()]);
        let after = cues
            .peek()
            .and_then(|cue| visible.get(token.end()..cue.start()));
        let gaps = [before, after];
        let direct = gaps
            .iter()
            .flatten()
            .any(|gap| gap.len() <= 48 && BRIDGE.is_match(gap));
        let nearby = gaps
            .iter()
            .flatten()
            .any(|gap| gap.len() <= 72 && !gap.contains(['…', '。', '!', '?']));
        let code = token.as_str().replace([' ', '-'], "");
        if !code.bytes().any(|b| b.is_ascii_digit()) {
            continue;
        }
        let numeric = code.bytes().all(|b| b.is_ascii_digit());
        let isolated = subject_cued && visible.trim() == token.as_str();
        if !direct
            && ((!numeric && !isolated)
                || code
                    .parse::<u32>()
                    .is_ok_and(|v| (1990..=2039).contains(&v)))
        {
            continue;
        }
        let confidence = if direct {
            98
        } else if isolated {
            90
        } else if nearby {
            85
        } else if subject_cued {
            75
        } else {
            continue;
        };
        if best
            .as_ref()
            .is_none_or(|old: &OtpMatch| old.confidence < confidence)
        {
            best = Some(OtpMatch { code, confidence });
        }
    }
    best
}

pub fn extract_otp(
    subject: &str,
    text_body: Option<&str>,
    html_body: Option<&str>,
) -> Option<OtpMatch> {
    let cued = CUE.is_match(subject);
    let mut best = scan(subject, false);
    for body in [text_body, html_body.map(html_to_plain_text).as_deref()]
        .into_iter()
        .flatten()
    {
        if let Some(found) = scan(body, cued) {
            if best
                .as_ref()
                .is_none_or(|old| found.confidence > old.confidence)
            {
                best = Some(found);
            }
        }
    }
    best
}

#[cfg(test)]
mod tests {
    use super::*;
    macro_rules! example {
        ($name:ident,$subject:expr,$body:expr,$expected:expr) => {
            #[test]
            fn $name() {
                let found = extract_otp($subject, Some($body), None);
                assert!(found.as_ref().is_none_or(|m| m.confidence >= 70));
                assert_eq!(found.as_ref().map(|m| m.code.as_str()), $expected);
            }
        };
    }

    example!(
        chinese,
        "【邮箱】您的验证码为：012345，5分钟内有效",
        "",
        Some("012345")
    );
    example!(check, "", "校验码：1234", Some("1234"));
    example!(dynamic, "", "动态码 123-456", Some("123456"));
    example!(login, "登录码", "请使用 123 456 登录", Some("123456"));
    example!(password, "", "一次性密码为87654321", Some("87654321"));
    example!(confirm, "", "确认码：Z5X98Q", Some("Z5X98Q"));
    example!(
        english,
        "",
        "Your verification code is 005522.",
        Some("005522")
    );
    example!(reverse, "482931 is your security code", "", Some("482931"));
    example!(alpha, "Login code: AB12CD34", "", Some("AB12CD34"));
    example!(factor, "2FA", "123456", Some("123456"));
    example!(passcode, "", "Passcode: 7 8 9 0", Some("7890"));
    example!(explicit_year, "OTP: 2025", "", Some("2025"));
    example!(date, "OTP", "2025-05-06 14:30:10", None);
    example!(copyright, "Security code", "Copyright 2024", None);
    example!(amount, "验证码", "￥1234.56 或 12345元", None);
    example!(url, "OTP", "https://example.com/123456", None);
    example!(color, "OTP", "color: #123456", None);
    example!(email, "OTP", "123456@example.org", None);
    example!(phone, "OTP", "Call +1 (555) 123-4567", None);
    example!(mobile, "验证码", "请联系 138 1234 5678", None);
    example!(timestamp, "OTP", "1700000000", None);
    example!(order, "Order #", "Your order 123456 has shipped", None);
    example!(word, "OTP: SECRET", "", None);
    example!(lowercase, "OTP: abc123", "", None);

    #[test]
    fn separate_subject_and_body() {
        assert_eq!(
            extract_otp("Your login code", Some("A9D4ET"), None)
                .unwrap()
                .code,
            "A9D4ET"
        );
        assert_eq!(
            extract_otp(
                "OTP",
                Some("Order number 4628. Your OTP is 012345. 2025"),
                None
            )
            .unwrap()
            .code,
            "012345"
        );
        assert!(extract_otp("Security code", Some("Order number 4628"), None).is_none());
    }

    #[test]
    fn html() {
        let found = extract_otp(
            "",
            None,
            Some("<style>OTP 111111</style><script>OTP 222222</script>安全码：<b>789123</b>"),
        )
        .unwrap();
        assert_eq!(found.code, "789123");
    }
}
