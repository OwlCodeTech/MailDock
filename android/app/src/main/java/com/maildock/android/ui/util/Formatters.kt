package com.maildock.android.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import uniffi.maildock_uniffi.FfiAuthType
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiProviderKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

const val OTP_FRESH_WINDOW_SEC: Long = 15L * 60L

data class ProviderPreset(
    val kind: FfiProviderKind,
    val displayName: String,
    val shortName: String,
    val defaultColorHex: String,
    val defaultHost: String,
    val defaultPort: Int,
    val defaultTls: Boolean,
    val defaultAuthType: FfiAuthType,
    val setupHint: String,
)

val AccountColorSwatches = listOf(
    "#059669",
    "#2563EB",
    "#EA4335",
    "#D97706",
    "#7C3AED",
    "#0891B2",
    "#DB2777",
    "#475569",
)

fun providerPreset(kind: FfiProviderKind): ProviderPreset = when (kind) {
    FfiProviderKind.GMAIL -> ProviderPreset(
        kind = kind,
        displayName = "Gmail",
        shortName = "Gmail",
        defaultColorHex = "#EA4335",
        defaultHost = "imap.gmail.com",
        defaultPort = 993,
        defaultTls = true,
        defaultAuthType = FfiAuthType.PASSWORD,
        setupHint = "请使用 Google 账号「应用专用密码」（16 位，可带空格，保存时会自动去除空格）。国内网络建议开启全局代理。",
    )
    FfiProviderKind.QQ -> ProviderPreset(
        kind = kind,
        displayName = "QQ 邮箱",
        shortName = "QQ",
        defaultColorHex = "#2563EB",
        defaultHost = "imap.qq.com",
        defaultPort = 993,
        defaultTls = true,
        defaultAuthType = FfiAuthType.PASSWORD,
        setupHint = "请在 QQ 邮箱网页端「设置 → 账号 → POP3/IMAP」开启 IMAP 服务，并填入 16 位授权码（非 QQ 登录密码）。",
    )
    FfiProviderKind.NETEASE163 -> ProviderPreset(
        kind = kind,
        displayName = "网易 163",
        shortName = "163",
        defaultColorHex = "#DC2626",
        defaultHost = "imap.163.com",
        defaultPort = 993,
        defaultTls = true,
        defaultAuthType = FfiAuthType.PASSWORD,
        setupHint = "请在 163 邮箱开启 IMAP 并填入客户端授权密码。MailDock 已内置自动发送 RFC 2971 IMAP ID 避免 Unsafe Login 拦截。",
    )
    FfiProviderKind.NETEASE126 -> ProviderPreset(
        kind = kind,
        displayName = "网易 126",
        shortName = "126",
        defaultColorHex = "#059669",
        defaultHost = "imap.126.com",
        defaultPort = 993,
        defaultTls = true,
        defaultAuthType = FfiAuthType.PASSWORD,
        setupHint = "请在 126 邮箱开启 IMAP 并填入客户端授权密码。MailDock 已内置自动发送 RFC 2971 IMAP ID 避免 Unsafe Login 拦截。",
    )
    FfiProviderKind.OUTLOOK -> ProviderPreset(
        kind = kind,
        displayName = "Outlook / Microsoft",
        shortName = "Outlook",
        defaultColorHex = "#0284C7",
        defaultHost = "outlook.office365.com",
        defaultPort = 993,
        defaultTls = true,
        defaultAuthType = FfiAuthType.O_AUTH2,
        setupHint = "Microsoft 个人/工作邮箱需使用 OAuth2 PKCE 授权登录。填入 Azure 应用 Client ID 后点击下方按钮完成浏览器授权。",
    )
    FfiProviderKind.CUSTOM -> ProviderPreset(
        kind = kind,
        displayName = "自定义 IMAP",
        shortName = "自定义",
        defaultColorHex = "#7C3AED",
        defaultHost = "",
        defaultPort = 993,
        defaultTls = true,
        defaultAuthType = FfiAuthType.PASSWORD,
        setupHint = "适用于企业邮、Fastmail、iCloud、自建邮局等标准 IMAP 服务器，推荐使用 993 端口 TLS 加密。",
    )
}

fun providerLabel(kind: FfiProviderKind): String = providerPreset(kind).displayName

fun folderLabel(folder: FfiFolderKind): String = when (folder) {
    FfiFolderKind.INBOX -> "收件箱"
    FfiFolderKind.JUNK -> "垃圾邮件"
    FfiFolderKind.SENT -> "已发送"
    FfiFolderKind.DRAFTS -> "草稿箱"
    FfiFolderKind.TRASH -> "已删除邮件"
}

fun categoryLabel(category: FfiMailCategory?): String = when (category) {
    null -> "全部"
    FfiMailCategory.OTP -> "验证码"
    FfiMailCategory.SECURITY -> "安全提醒"
    FfiMailCategory.BILLING -> "账单"
    FfiMailCategory.ORDER -> "订单/物流"
    FfiMailCategory.PROMOTION -> "推广"
    FfiMailCategory.GENERAL -> "普通"
}

@Suppress("ProduceStateDoesNotAssignValue")
@Composable
fun rememberNowSecTicker(intervalMs: Long = 30_000L): Long {
    val nowSec by produceState(
        initialValue = System.currentTimeMillis() / 1000L,
        key1 = intervalMs,
    ) {
        while (true) {
            delay(intervalMs)
            value = System.currentTimeMillis() / 1000L
        }
    }
    return nowSec
}

fun formatOtpCode(code: String): String {
    val clean = code.trim()
    return when (clean.length) {
        6, 8 -> clean.chunked(clean.length / 2).joinToString(" ")
        else -> clean
    }
}

/**
 * Returns true if the OTP email timestamp is within [windowSec] (default 15 minutes) of [nowSec].
 * Allows up to 60 seconds of minor clock skew for freshly arrived messages.
 */
fun isOtpFresh(
    dateTsSec: Long,
    nowSec: Long = System.currentTimeMillis() / 1000L,
    windowSec: Long = OTP_FRESH_WINDOW_SEC,
): Boolean {
    if (dateTsSec <= 0L) return false
    val ageSec = nowSec - dateTsSec
    return ageSec in -60L..windowSec
}

private val TIME_HM = DateTimeFormatter.ofPattern("HH:mm")
private val DATE_MD = DateTimeFormatter.ofPattern("MM/dd")
private val DATE_YMD = DateTimeFormatter.ofPattern("yyyy/MM/dd")
private val FULL_TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

fun formatRelativeTimeZh(
    timestampSec: Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    if (timestampSec <= 0L) return ""
    val nowSec = nowMs / 1000L
    val diffSec = nowSec - timestampSec
    val target = Instant.ofEpochSecond(timestampSec).atZone(zoneId)
    val now = Instant.ofEpochMilli(nowMs).atZone(zoneId)

    if (diffSec in 0 until 60) return "刚刚"
    if (diffSec in 60 until 3600) return "${diffSec / 60}分钟前"

    val targetDate = target.toLocalDate()
    val today = now.toLocalDate()
    return when {
        targetDate == today -> "今天 ${target.format(TIME_HM)}"
        targetDate == today.minusDays(1) -> "昨天"
        targetDate.year == today.year -> target.format(DATE_MD)
        else -> target.format(DATE_YMD)
    }
}

fun formatFullTimestamp(
    timestampSec: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    if (timestampSec <= 0L) return ""
    return Instant.ofEpochSecond(timestampSec).atZone(zoneId).format(FULL_TS)
}

fun parseHexColorArgb(hex: String?): Long? {
    val clean = hex?.trim()?.removePrefix("#") ?: return null
    val parsed = clean.toLongOrNull(16) ?: return null
    return when (clean.length) {
        6 -> 0xFF000000L or parsed
        8 -> parsed
        else -> null
    }
}

fun parseComposeColor(hex: String?, fallback: Color = Color(0xFF059669)): Color {
    val argb = parseHexColorArgb(hex) ?: return fallback
    return Color(argb)
}

fun normalizePasswordForProvider(provider: FfiProviderKind, raw: String): String = when (provider) {
    FfiProviderKind.GMAIL -> raw.filterNot { it.isWhitespace() }
    else -> raw.trim()
}
