use super::sanitizer::html_to_plain_text;
use crate::models::{ActionLink, MailCategory};
use regex::Regex;
use std::sync::LazyLock;
use url::Url;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct MailHeaderSignals {
    pub has_list_unsubscribe: bool,
    pub has_list_id: bool,
    pub is_bulk_precedence: bool,
    pub is_auto_generated: bool,
    pub has_esp_campaign_header: bool,
}

fn is_promo_sender(from_email: &str) -> bool {
    static PROMO_LOCAL: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(
            r"(?i)^(?:promo(?:tion)?s?|marketing|newsletters?|deals?|offers?|campaigns?|digest|edm|ads|discounts?|weekly|bulletin|broadcast)(?:[._+-].*)?$",
        )
        .unwrap()
    });
    static PROMO_SUBDOMAIN: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"(?i)^(?:promo|marketing|newsletter|campaign|mkt|mktg|deals|offers|edm)\.")
            .unwrap()
    });
    let Some((local, host)) = from_email.trim().split_once('@') else {
        return false;
    };
    PROMO_LOCAL.is_match(local) || PROMO_SUBDOMAIN.is_match(host)
}

pub fn classify_mail(
    subject: &str,
    text_body: Option<&str>,
    html_body: Option<&str>,
    has_otp: bool,
) -> MailCategory {
    classify_mail_with_headers(
        subject,
        text_body,
        html_body,
        has_otp,
        "",
        &MailHeaderSignals::default(),
    )
}

pub fn classify_mail_with_headers(
    subject: &str,
    text_body: Option<&str>,
    html_body: Option<&str>,
    has_otp: bool,
    from_email: &str,
    signals: &MailHeaderSignals,
) -> MailCategory {
    static SECURITY: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(concat!(
            r"(?i)异地登录|新设备登录|安全提醒|安全警告|密码已修改|密码重置|两步验证|异常登录|账号安全",
            r"|security alert|new sign[ -]?in|new device|password (?:changed|reset)|suspicious login|two[ -]factor|unauthorized"
        ))
        .unwrap()
    });
    static BILLING: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(concat!(
            r"(?i)账单|发票|扣款|付款成功|支付成功|续费|收据|消费通知",
            r"|订阅续费|订阅扣费|订阅付款|自动续费|付费订阅|会员续费",
            r"|\b(?:invoice|receipt|payment|billing|charged|renewal)s?\b",
            r"|\bsubscription\s+(?:billed|charged|payment|receipt|renewal|invoice)\b"
        ))
        .unwrap()
    });
    static ORDER: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(
            r"(?i)订单|已发货|物流|快递|签收|包裹|order confirmed|shipped|tracking|delivery|shipment",
        )
        .unwrap()
    });
    static UNSUB_CUE: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(concat!(
            r"(?i)退订|取消订阅|不再接收|拒收此邮件|停止接收|管理订阅偏好|退订邮件",
            r"|\bunsubscribe\b|opt[ -]?out|email preferences|manage (?:your )?(?:email )?(?:preferences|subscriptions?)|view (?:this email )?in (?:your )?browser"
        ))
        .unwrap()
    });
    static PROMO_CONTENT: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(concat!(
            r"(?i)限时优惠|限时特惠|优惠|满减|立减|折扣|优惠券|代金券|促销|特卖|大促|双十一|双11|618|黑五|秒杀|狂欢|专属福利|立即抢购|新品首发|早鸟价|免费试用|会员专享|好礼|抽奖",
            r"|\b(?:limited[ -]time|flash sale|black friday|cyber monday|promo code|coupon|voucher|discount|special offer|exclusive offer|save up to|free trial|shop now|buy now|upgrade now|new arrivals?|weekly digest|newsletter)\b",
            r"|\b\d{1,2}%\s*off\b"
        ))
        .unwrap()
    });
    if has_otp {
        return MailCategory::Otp;
    }
    let html = html_body.map(html_to_plain_text);
    let fields = [Some(subject), text_body, html.as_deref()];
    for (pattern, category) in [
        (&*SECURITY, MailCategory::Security),
        (&*BILLING, MailCategory::Billing),
        (&*ORDER, MailCategory::Order),
    ] {
        if fields.into_iter().flatten().any(|s| pattern.is_match(s)) {
            return category;
        }
    }
    if signals.has_list_unsubscribe || signals.has_list_id || signals.is_bulk_precedence {
        return MailCategory::Promotion;
    }
    let promo_sender = is_promo_sender(from_email);
    let has_unsub_cue = fields.into_iter().flatten().any(|s| UNSUB_CUE.is_match(s));
    let has_promo_content = fields
        .into_iter()
        .flatten()
        .any(|s| PROMO_CONTENT.is_match(s));
    if ((signals.is_auto_generated || signals.has_esp_campaign_header)
        && (promo_sender || has_unsub_cue || has_promo_content))
        || (promo_sender && (has_unsub_cue || has_promo_content))
        || (has_unsub_cue && has_promo_content)
    {
        return MailCategory::Promotion;
    }
    MailCategory::General
}

// Reject ambiguous input before URL parsing can strip controls or normalize an empty authority.
pub fn parse_https_url(raw: &str) -> Option<Url> {
    let (scheme, rest) = raw.split_once("://")?;
    let authority = rest.split(['/', '?', '#']).next()?;
    if !scheme.eq_ignore_ascii_case("https")
        || authority.is_empty()
        || authority.contains('@')
        || raw.contains(['\\', '\u{fffd}', '<', '>', '"'])
        || raw.chars().any(|c| c.is_control() || c.is_whitespace())
    {
        return None;
    }
    let url = Url::parse(raw).ok()?;
    let host = url.domain()?;
    let domain = host.strip_suffix('.').unwrap_or(host);
    if url.scheme() != "https"
        || !url.username().is_empty()
        || url.password().is_some()
        || domain.len() > 253
        || domain.split('.').any(|part| {
            part.is_empty()
                || part.len() > 63
                || part.starts_with('-')
                || part.ends_with('-')
                || !part.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
        })
    {
        return None;
    }
    Some(url)
}

static ACTION: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        r"(?i)验证|确认|激活|立即登录|点击登录|重置密码|授权|完成注册",
        r"|(?:^|[^a-z])(?:verify|verification|confirm(?:ation)?|activat(?:e|ion)|(?:sign|log)[\s_-]?in",
        r"|magic[\s_-]?link|reset[\s_-]?password|password[\s_-]?reset|authenticate|approve)(?:[^a-z]|$)"
    )).unwrap()
});
static FOOTER: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        r"(?i)unsubscribe|privacy|terms|policy|help|support|twitter|facebook|linkedin|instagram",
        r"|退订|取消订阅|隐私|条款|帮助中心|\.(?:png|jpe?g|gif|svg|ico|webp)(?:$|[?#/])"
    ))
    .unwrap()
});

fn nearby_text<'a>(before: &'a str, after: &'a str) -> &'a str {
    let before = before.trim_end();
    let before = &before[before.char_indices().rev().nth(79).map_or(0, |(i, _)| i)..];
    if ACTION.is_match(before) || FOOTER.is_match(before) {
        return before;
    }
    // Also recognize "Click here to sign in", without looking into the next link or sentence.
    let after = &after[..after.char_indices().nth(60).map_or(after.len(), |(i, _)| i)];
    let phrase = after
        .split(['<', '\n', '.', '。', '!', '！'])
        .next()
        .unwrap_or_default()
        .trim();
    if phrase.to_ascii_lowercase().starts_with("to ")
        || ["完成", "进行", "即可"]
            .iter()
            .any(|prefix| phrase.starts_with(prefix))
    {
        return phrase;
    }
    before
}

fn add_action(links: &mut Vec<ActionLink>, raw: &str, label: &str, context: &str) {
    if FOOTER.is_match(raw) || FOOTER.is_match(label) || links.iter().any(|l| l.url == raw) {
        return;
    }
    let Some(url) = parse_https_url(raw) else {
        return;
    };
    let Some(domain) = url.host_str() else { return };
    let direct = ACTION.is_match(label);
    let contextual =
        !FOOTER.is_match(context) && (ACTION.is_match(url.path()) || ACTION.is_match(context));
    if FOOTER.is_match(domain) || !(direct || contextual) {
        return;
    }
    let label = if label.trim().is_empty() || label.contains("://") {
        "验证/登录链接".to_owned()
    } else {
        label.trim().chars().take(32).collect()
    };
    links.push(ActionLink {
        label,
        url: raw.to_owned(),
        domain: domain.to_owned(),
    });
}

pub fn extract_action_links(
    subject: &str,
    text_body: Option<&str>,
    html_body: Option<&str>,
) -> Vec<ActionLink> {
    static ANCHOR: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"<a href="([^"]*)">([^<]*)</a>"#).unwrap());
    static PLAIN: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"(?i)https://[^\s<>"'，。！？、]+"#).unwrap());
    let mut links = Vec::new();
    if let Some(html) = html_body {
        // Parse HTML first. Only match normalized anchors, never scripts, comments or image sources.
        let clean = ammonia::Builder::default()
            .tags(["a"].into())
            .generic_attributes(Default::default())
            .tag_attributes([("a", ["href"].into())].into())
            .link_rel(None)
            .clean(html)
            .to_string();
        for capture in ANCHOR.captures_iter(&clean) {
            let href = capture[1]
                .replace("&quot;", "\"")
                .replace("&nbsp;", "\u{a0}")
                .replace("&amp;", "&");
            let label = mail_parser::decoders::html::html_to_text(&capture[2]);
            let anchor = capture.get(0).unwrap();
            let before = &clean[..anchor.start()];
            let nearby = before.rsplit('>').next().unwrap_or_default();
            add_action(
                &mut links,
                &href,
                &label,
                nearby_text(nearby, &clean[anchor.end()..]),
            );
            if links.len() == 3 {
                return links;
            }
        }
    }
    if let Some(text) = text_body {
        let text = text.trim();
        let mut previous = 0;
        for found in PLAIN.find_iter(text) {
            let before = &text[previous..found.start()];
            previous = found.end();
            let nearby = nearby_text(before, &text[found.end()..]);
            // A colon may introduce an action ("Verify:...") or embed HTTPS in another scheme.
            if before.chars().last().is_some_and(|ch| match ch {
                ':' => !ACTION.is_match(before.split_whitespace().next_back().unwrap_or_default()),
                _ => !ch.is_whitespace() && !"(<[【：".contains(ch),
            }) {
                continue;
            }
            let raw = found
                .as_str()
                .trim_end_matches(['.', ',', ';', ')', ']', '】', '）']);
            let context = if text == raw { subject } else { nearby };
            add_action(&mut links, raw, "", context);
            if links.len() == 3 {
                break;
            }
        }
    }
    links
}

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

    #[test]
    fn categories_in_both_languages() {
        for (cn, en, category) in [
            ("验证码", "Login code", MailCategory::Otp),
            ("新设备登录", "Security alert", MailCategory::Security),
            ("发票", "Your receipt", MailCategory::Billing),
            ("已发货", "Order confirmed", MailCategory::Order),
            ("周会安排", "Meeting notes", MailCategory::General),
        ] {
            let otp = category == MailCategory::Otp;
            assert_eq!(classify_mail(cn, None, None, otp), category);
            assert_eq!(classify_mail("", Some(en), None, otp), category);
            assert_eq!(
                classify_mail("", None, Some(&format!("<p>{en}</p>")), otp),
                category
            );
        }
        assert_eq!(
            classify_mail("Security alert", Some("Invoice"), None, true),
            MailCategory::Otp
        );
    }

    #[test]
    fn promotion_classification_and_priority_rules() {
        let list_unsub = MailHeaderSignals {
            has_list_unsubscribe: true,
            ..Default::default()
        };
        let esp_header = MailHeaderSignals {
            has_esp_campaign_header: true,
            ..Default::default()
        };

        // List-Unsubscribe newsletter is Promotion even with Chinese/English unsubscribe footer wording.
        assert_eq!(
            classify_mail_with_headers(
                "Weekly Product Updates",
                Some("点击此处取消订阅。Manage your email subscription preferences."),
                None,
                false,
                "updates@service.com",
                &list_unsub,
            ),
            MailCategory::Promotion
        );

        // High-priority categories still beat List-Unsubscribe.
        assert_eq!(
            classify_mail_with_headers(
                "Your verification code is 123456",
                Some("Unsubscribe anytime"),
                None,
                true,
                "noreply@service.com",
                &list_unsub,
            ),
            MailCategory::Otp
        );
        assert_eq!(
            classify_mail_with_headers(
                "Security alert: new sign-in detected",
                Some("Manage your subscription"),
                None,
                false,
                "security@service.com",
                &list_unsub,
            ),
            MailCategory::Security
        );
        assert_eq!(
            classify_mail_with_headers(
                "Your monthly invoice",
                Some("Subscription renewal receipt. Unsubscribe"),
                None,
                false,
                "billing@service.com",
                &list_unsub,
            ),
            MailCategory::Billing
        );
        assert_eq!(
            classify_mail_with_headers(
                "订阅扣费通知",
                Some("您的付费订阅已自动续费"),
                None,
                false,
                "billing@service.com",
                &list_unsub,
            ),
            MailCategory::Billing
        );
        assert_eq!(
            classify_mail_with_headers(
                "Your order has shipped",
                Some("Track your delivery. Unsubscribe"),
                None,
                false,
                "orders@shop.com",
                &list_unsub,
            ),
            MailCategory::Order
        );

        // Human direct mail stays General.
        assert_eq!(
            classify_mail_with_headers(
                "Hello, MailDock",
                Some("Let's review the meeting notes tomorrow."),
                None,
                false,
                "alice@company.com",
                &MailHeaderSignals::default(),
            ),
            MailCategory::General
        );

        // Unstructured ads without list headers.
        assert_eq!(
            classify_mail_with_headers(
                "春季特卖",
                Some("全场优惠活动进行中"),
                None,
                false,
                "promo@shop.com",
                &MailHeaderSignals::default(),
            ),
            MailCategory::Promotion
        );
        assert_eq!(
            classify_mail_with_headers(
                "会员活动",
                Some("如不希望继续接收请退订"),
                None,
                false,
                "promo@shop.com",
                &MailHeaderSignals::default(),
            ),
            MailCategory::Promotion
        );
        assert_eq!(
            classify_mail_with_headers(
                "限时优惠 50% off",
                Some("点击这里退订此邮件"),
                None,
                false,
                "info@random.com",
                &MailHeaderSignals::default(),
            ),
            MailCategory::Promotion
        );
        // ESP campaign header + promo content -> Promotion, but ESP header alone without promo cues stays General.
        assert_eq!(
            classify_mail_with_headers(
                "Special offer inside",
                Some("Check it out"),
                None,
                false,
                "team@brand.com",
                &esp_header,
            ),
            MailCategory::Promotion
        );
        assert_eq!(
            classify_mail_with_headers(
                "Project handoff",
                Some("Please review the attached draft."),
                None,
                false,
                "team@brand.com",
                &esp_header,
            ),
            MailCategory::General
        );
    }

    #[test]
    fn magic_links_and_entities() {
        let html = r#"<a CLASS='cta' HREF='https://EXAMPLE.org/t?a=1&amp;b=2'> <strong>Sign in</strong> </a>
            <a href="https://EXAMPLE.org/t?a=1&amp;b=2">Magic link</a>
            请确认邮箱 <a href="https://mail.test/t">点击这里</a>"#;
        let links = extract_action_links(
            "",
            Some("Verify: https://mail.test/verify?x=1.\nhttps://mail.test/activate"),
            Some(html),
        );
        assert_eq!(links.len(), 3);
        assert_eq!(
            links[0],
            ActionLink {
                label: "Sign in".into(),
                url: "https://EXAMPLE.org/t?a=1&b=2".into(),
                domain: "example.org".into()
            }
        );
        assert_eq!(links[1].label, "点击这里");
        assert_eq!(links[2].url, "https://mail.test/verify?x=1");
        assert_eq!(
            extract_action_links("", Some("重置密码：https://id.test/a"), None).len(),
            1
        );
        assert_eq!(
            extract_action_links("", Some("https://id.test/reset-password"), None).len(),
            1
        );
    }

    #[test]
    fn surrounding_action_and_bounded_label() {
        let html = format!(
            "<a href='https://example.org/c'>{}</a> to verify your email.",
            "点击这里".repeat(10)
        );
        let links = extract_action_links("", None, Some(&html));
        assert_eq!(links.len(), 1);
        assert_eq!(links[0].label.chars().count(), 32);
        assert_eq!(
            extract_action_links("", Some("https://example.org/token 即可完成注册"), None).len(),
            1
        );
    }

    #[test]
    fn rejects_unsafe_and_footer_links() {
        for bad in [
            "http://example.org/verify",
            "javascript:alert(1)",
            "data:text/html,verify",
            "https://127.0.0.1/verify",
            "https://[::1]/verify",
            "https://0x7f000001/verify",
            "https://user@example.org/verify",
            "https://bad..example.org/verify",
            "https://@example.org",
            "https:///verify",
            "https://example.org/a b",
            "https://example.org/a&#10;b",
            "https://example.org/a&#9;b",
            "https://example.org/unsubscribe",
            "https://example.org/privacy",
            "https://example.org/PIXEL.GIF?id=2",
            "https://support.example.org/",
        ] {
            assert!(
                extract_action_links("Verify", None, Some(&format!("<a href='{bad}'>Verify</a>")))
                    .is_empty(),
                "{bad}"
            );
        }
        let html = r#"<a href="https://example.org/verify">取消订阅</a>
            <img src='https://example.org/verify.png'><script><a href='https://x.org'>Verify</a></script>
            <a href="https://example.org">Home</a>"#;
        assert!(extract_action_links("Verify", None, Some(html)).is_empty());
        for text in [
            "http://id.test/verify",
            "javascript:https://id.test/verify",
            "data:https://id.test/verify",
            "https://id.test/verify.svg",
            "Unsubscribe: https://id.test/verify",
        ] {
            assert!(
                extract_action_links("Verify", Some(text), None).is_empty(),
                "{text}"
            );
        }
    }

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
