package com.maildock.android.ui.util

import uniffi.maildock_uniffi.FfiVaultEntryKind
import java.security.SecureRandom
import java.util.Locale

private const val PASSWORD_UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
private const val PASSWORD_LOWER = "abcdefghijklmnopqrstuvwxyz"
private const val PASSWORD_DIGITS = "0123456789"
private const val PASSWORD_SYMBOLS = "!@#$%^&*-_=+"
private const val PASSWORD_ALL = PASSWORD_UPPER + PASSWORD_LOWER + PASSWORD_DIGITS + PASSWORD_SYMBOLS
private const val ALIAS_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
private val ALIAS_SLUG_SEPARATOR_REGEX = Regex("[^a-z0-9]+")

private val secureRandom = SecureRandom()

fun generateStrongPassword(length: Int = 16): String {
    val targetLength = length.coerceAtLeast(4)
    val chars = CharArray(targetLength)
    chars[0] = PASSWORD_UPPER[secureRandom.nextInt(PASSWORD_UPPER.length)]
    chars[1] = PASSWORD_LOWER[secureRandom.nextInt(PASSWORD_LOWER.length)]
    chars[2] = PASSWORD_DIGITS[secureRandom.nextInt(PASSWORD_DIGITS.length)]
    chars[3] = PASSWORD_SYMBOLS[secureRandom.nextInt(PASSWORD_SYMBOLS.length)]
    for (i in 4 until targetLength) {
        chars[i] = PASSWORD_ALL[secureRandom.nextInt(PASSWORD_ALL.length)]
    }
    // Fisher-Yates shuffle with SecureRandom
    for (i in targetLength - 1 downTo 1) {
        val j = secureRandom.nextInt(i + 1)
        val tmp = chars[i]
        chars[i] = chars[j]
        chars[j] = tmp
    }
    return String(chars)
}

fun vaultEntryKindLabel(kind: FfiVaultEntryKind): String = when (kind) {
    FfiVaultEntryKind.CREDENTIAL -> "注册服务"
    FfiVaultEntryKind.NOTE -> "备忘笔记"
}

fun normalizeAliasDomainInput(raw: String): String =
    raw.trim().removePrefix("@").trim().lowercase(Locale.ROOT)

private fun parseRecipientAddresses(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val out = ArrayList<String>()
    for (part in raw.split(',', ';')) {
        val trimmed = part.trim()
        if (trimmed.isEmpty()) continue
        val lt = trimmed.lastIndexOf('<')
        val gt = trimmed.lastIndexOf('>')
        val candidate = if (lt >= 0 && gt > lt) {
            trimmed.substring(lt + 1, gt).trim()
        } else {
            trimmed.trim('"', '\'', '<', '>').trim()
        }
        val atIndex = candidate.indexOf('@')
        if (atIndex <= 0) continue
        val local = candidate.substring(0, atIndex)
        val host = candidate.substring(atIndex + 1)
        if (local.isEmpty() || host.isEmpty() || '@' in host || candidate.any { it.isWhitespace() }) {
            continue
        }
        val normalized = candidate.lowercase(Locale.ROOT)
        if (normalized !in out) {
            out.add(normalized)
        }
    }
    return out
}

fun extractRecipientAlias(
    toRaw: String,
    accountEmail: String,
    aliasDomains: List<String>,
): String? {
    val recipients = parseRecipientAddresses(toRaw)
    if (recipients.isEmpty()) return null
    val accountLower = accountEmail.trim().lowercase(Locale.ROOT)

    val normalizedDomains = aliasDomains
        .map(::normalizeAliasDomainInput)
        .filter { it.isNotEmpty() }

    // Priority 1: configured custom alias domain match (differing from accountEmail).
    if (normalizedDomains.isNotEmpty()) {
        for (addr in recipients) {
            if (addr == accountLower) continue
            val host = addr.substringAfter('@', missingDelimiterValue = "")
            if (normalizedDomains.any { it == host }) {
                return addr
            }
        }
    }

    // Priority 2: same-host +tag subaddress (e.g., Gmail/Outlook alice+github@gmail.com).
    val accountAt = accountLower.indexOf('@')
    if (accountAt > 0 && accountAt < accountLower.length - 1) {
        val acctLocal = accountLower.substring(0, accountAt)
        val acctHost = accountLower.substring(accountAt + 1)
        val prefix = "$acctLocal+"
        for (addr in recipients) {
            val atIndex = addr.indexOf('@')
            if (atIndex <= 0) continue
            val local = addr.substring(0, atIndex)
            val host = addr.substring(atIndex + 1)
            if (host == acctHost && local.startsWith(prefix) && local.length > prefix.length) {
                return addr
            }
        }
    }

    // Priority 3: single-recipient catch-all fallback when recipient != accountEmail.
    if (recipients.size == 1 && recipients[0] != accountLower) {
        return recipients[0]
    }

    return null
}

private fun randomAliasToken(length: Int, random: SecureRandom): String {
    val chars = CharArray(length) {
        ALIAS_ALPHABET[random.nextInt(ALIAS_ALPHABET.length)]
    }
    return String(chars)
}

fun generateDomainAlias(
    domain: String,
    serviceTitle: String = "",
    random: SecureRandom = secureRandom,
): String {
    val cleanDomain = normalizeAliasDomainInput(domain)
    val slug = serviceTitle
        .lowercase(Locale.ROOT)
        .replace(ALIAS_SLUG_SEPARATOR_REGEX, "-")
        .trim('-')
        .take(16)
        .trimEnd('-')
    return if (slug.length >= 2) {
        "$slug-${randomAliasToken(4, random)}@$cleanDomain"
    } else {
        "${randomAliasToken(8, random)}@$cleanDomain"
    }
}
