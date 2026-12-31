package com.maildock.android.ui.util

import uniffi.maildock_uniffi.FfiNotificationMode
import java.util.Locale

private const val MAX_RULE_EMAIL_LEN = 254
private const val MAX_EMAIL_LOCAL_LEN = 64
private const val MAX_DNS_DOMAIN_LEN = 253
private const val ALLOWED_LOCAL_SYMBOLS = "!#$%&'*+-/=?^_`{|}~."

data class SenderRuleMatch(
    val exact: Boolean,
    val domain: Boolean,
) {
    val matched: Boolean
        get() = exact || domain
}

enum class SenderNotificationState {
    VIP,
    MUTED,
    DEFAULT,
}

data class SenderRuleToggleResult(
    val email: String,
    val vipSenders: List<String>,
    val mutedSenders: List<String>,
    val enabled: Boolean,
)

private fun isValidDnsDomain(domain: String): Boolean {
    if (domain.isEmpty() || domain.length > MAX_DNS_DOMAIN_LEN || !domain.contains('.')) {
        return false
    }
    if (domain.startsWith('.') || domain.endsWith('.')) {
        return false
    }
    val labels = domain.split('.')
    if (labels.size < 2) return false
    for (label in labels) {
        if (label.isEmpty() || label.length > 63 || label.startsWith('-') || label.endsWith('-')) {
            return false
        }
        if (!label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }) {
            return false
        }
    }
    val tld = labels.last()
    val isAlphaTld = tld.length >= 2 && tld.all { it in 'a'..'z' }
    val isPunycodeTld = tld.startsWith("xn--") && tld.length > 4
    return isAlphaTld || isPunycodeTld
}

private fun isValidRuleEmail(email: String): Boolean {
    val atIndex = email.indexOf('@')
    if (atIndex <= 0 || atIndex >= email.length - 1) return false
    val local = email.substring(0, atIndex)
    val host = email.substring(atIndex + 1)
    if (local.isEmpty() ||
        local.length > MAX_EMAIL_LOCAL_LEN ||
        email.length > MAX_RULE_EMAIL_LEN ||
        '@' in host ||
        !isValidDnsDomain(host)
    ) {
        return false
    }
    if (local.startsWith('.') || local.endsWith('.') || local.contains("..")) {
        return false
    }
    return local.all { it in 'a'..'z' || it in '0'..'9' || it in ALLOWED_LOCAL_SYMBOLS }
}

/**
 * Extracts a normalized lowercase email address from raw sender text (including `"Name <a@b.com>"`).
 * Returns `null` if no syntactically usable `local@host` email is present.
 */
fun normalizeSenderEmail(fromEmail: String): String? {
    val trimmed = fromEmail.trim()
    if (trimmed.isEmpty()) return null
    val lt = trimmed.lastIndexOf('<')
    val gt = trimmed.lastIndexOf('>')
    val candidate = if (lt >= 0 && gt > lt) {
        trimmed.substring(lt + 1, gt).trim()
    } else {
        trimmed.trim('"', '\'', '<', '>').trim()
    }
    val atIndex = candidate.indexOf('@')
    if (atIndex <= 0 || atIndex >= candidate.length - 1) return null
    val local = candidate.substring(0, atIndex)
    val host = candidate.substring(atIndex + 1)
    if (local.isEmpty() || host.isEmpty() || '@' in host || candidate.any { it.isWhitespace() }) {
        return null
    }
    return candidate.lowercase(Locale.ROOT)
}

/**
 * Normalizes a single VIP/Mute sender rule input.
 * - Valid exact email (`user@domain.tld`) -> lowercased exact email.
 * - Valid domain (`@domain.tld` or bare `domain.tld`) -> lowercased `@domain.tld`.
 * - Invalid or blank input -> `""`.
 */
fun normalizeSenderRuleInput(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val lower = trimmed.lowercase(Locale.ROOT)
    return when {
        lower.startsWith('@') -> {
            val domain = lower.removePrefix("@")
            if (isValidDnsDomain(domain)) "@$domain" else ""
        }
        '@' in lower -> {
            if (isValidRuleEmail(lower)) lower else ""
        }
        isValidDnsDomain(lower) -> "@$lower"
        else -> ""
    }
}

/**
 * Normalizes and deduplicates a list of sender rules, dropping blank or invalid items.
 */
fun normalizeSenderRuleList(rules: List<String>): List<String> {
    val out = ArrayList<String>(rules.size)
    for (rule in rules) {
        val normalized = normalizeSenderRuleInput(rule)
        if (normalized.isNotEmpty() && normalized !in out) {
            out.add(normalized)
        }
    }
    return out
}

/**
 * Checks whether [fromEmail] matches any exact email or domain rule in [rules].
 * Domain matching safely checks `host == domain || host.endsWith(".$domain")` so
 * `evil-bank.com` or `evilbank.com` never matches `@bank.com`.
 */
fun senderMatchesRuleList(fromEmail: String, rules: List<String>): SenderRuleMatch {
    val sender = normalizeSenderEmail(fromEmail) ?: return SenderRuleMatch(exact = false, domain = false)
    val host = sender.substringAfter('@', missingDelimiterValue = "")
    var exact = false
    var domain = false

    for (rawRule in rules) {
        val rule = rawRule.trim()
        if (rule.isEmpty()) continue
        if (!rule.startsWith('@') && '@' in rule) {
            if (rule.equals(sender, ignoreCase = true)) {
                exact = true
            }
        } else {
            val ruleDomain = rule.removePrefix("@").trim().lowercase(Locale.ROOT)
            if (ruleDomain.isNotEmpty() && (host == ruleDomain || host.endsWith(".$ruleDomain"))) {
                domain = true
            }
        }
        if (exact && domain) break
    }
    return SenderRuleMatch(exact = exact, domain = domain)
}

/**
 * Resolves the effective notification override for [fromEmail], following exact-email-over-domain
 * precedence (and mute-over-VIP within the same specificity to match the Rust core engine).
 */
fun resolveSenderNotificationState(
    fromEmail: String,
    vipSenders: List<String>,
    mutedSenders: List<String>,
): SenderNotificationState {
    val vipMatch = senderMatchesRuleList(fromEmail, vipSenders)
    val mutedMatch = senderMatchesRuleList(fromEmail, mutedSenders)
    return when {
        mutedMatch.exact -> SenderNotificationState.MUTED
        vipMatch.exact -> SenderNotificationState.VIP
        mutedMatch.domain -> SenderNotificationState.MUTED
        vipMatch.domain -> SenderNotificationState.VIP
        else -> SenderNotificationState.DEFAULT
    }
}

/**
 * Toggles exact-email VIP membership for [fromEmail] mutually exclusively with [mutedSenders].
 * Returns `null` if [fromEmail] cannot be normalized into a valid exact email rule.
 */
fun toggleVipSenderLists(
    fromEmail: String,
    vipSenders: List<String>,
    mutedSenders: List<String>,
): SenderRuleToggleResult? {
    val extracted = normalizeSenderEmail(fromEmail) ?: return null
    val email = normalizeSenderRuleInput(extracted).takeIf { it.isNotEmpty() && !it.startsWith('@') }
        ?: return null
    val cleanVips = normalizeSenderRuleList(vipSenders)
    val cleanMuted = normalizeSenderRuleList(mutedSenders)

    return if (email in cleanVips) {
        SenderRuleToggleResult(
            email = email,
            vipSenders = cleanVips.filterNot { it == email },
            mutedSenders = cleanMuted,
            enabled = false,
        )
    } else {
        SenderRuleToggleResult(
            email = email,
            vipSenders = cleanVips + email,
            mutedSenders = cleanMuted.filterNot { it == email },
            enabled = true,
        )
    }
}

/**
 * Toggles exact-email Mute membership for [fromEmail] mutually exclusively with [vipSenders].
 * Returns `null` if [fromEmail] cannot be normalized into a valid exact email rule.
 */
fun toggleMutedSenderLists(
    fromEmail: String,
    vipSenders: List<String>,
    mutedSenders: List<String>,
): SenderRuleToggleResult? {
    val extracted = normalizeSenderEmail(fromEmail) ?: return null
    val email = normalizeSenderRuleInput(extracted).takeIf { it.isNotEmpty() && !it.startsWith('@') }
        ?: return null
    val cleanVips = normalizeSenderRuleList(vipSenders)
    val cleanMuted = normalizeSenderRuleList(mutedSenders)

    return if (email in cleanMuted) {
        SenderRuleToggleResult(
            email = email,
            vipSenders = cleanVips,
            mutedSenders = cleanMuted.filterNot { it == email },
            enabled = false,
        )
    } else {
        SenderRuleToggleResult(
            email = email,
            vipSenders = cleanVips.filterNot { it == email },
            mutedSenders = cleanMuted + email,
            enabled = true,
        )
    }
}

/**
 * Idempotently ensures [fromEmail] is in [mutedSenders] and absent from [vipSenders].
 * Safe if a notification mute button is tapped repeatedly or across multiple alerts from the same sender.
 */
fun ensureSenderMutedLists(
    fromEmail: String,
    vipSenders: List<String>,
    mutedSenders: List<String>,
): SenderRuleToggleResult? {
    val extracted = normalizeSenderEmail(fromEmail) ?: return null
    val email = normalizeSenderRuleInput(extracted).takeIf { it.isNotEmpty() && !it.startsWith('@') }
        ?: return null
    val cleanVips = normalizeSenderRuleList(vipSenders)
    val cleanMuted = normalizeSenderRuleList(mutedSenders)
    return if (email in cleanMuted) {
        SenderRuleToggleResult(
            email = email,
            vipSenders = cleanVips.filterNot { it == email },
            mutedSenders = cleanMuted,
            enabled = true,
        )
    } else {
        toggleMutedSenderLists(email, cleanVips, cleanMuted)
    }
}

fun notificationModeLabel(mode: FfiNotificationMode): String = when (mode) {
    FfiNotificationMode.OTP_ONLY -> "仅验证码"
    FfiNotificationMode.SMART_IMPORTANT -> "智能重要"
    FfiNotificationMode.ALL -> "全部新邮件"
}

fun notificationModeSummary(mode: FfiNotificationMode): String = when (mode) {
    FfiNotificationMode.OTP_ONLY -> "仅验证码邮件弹出提醒，其余新邮件静默收取（VIP 发件人仍可放行）"
    FfiNotificationMode.SMART_IMPORTANT -> "验证码、安全提醒、账单/订单及 VIP 发件人弹窗提醒，自动静默推广营销邮件"
    FfiNotificationMode.ALL -> "除已静音发件人外，所有收件箱新邮件均弹出提醒"
}
