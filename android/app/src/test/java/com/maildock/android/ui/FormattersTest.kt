package com.maildock.android.ui

import com.maildock.android.notification.OtpAlert
import com.maildock.android.notification.formatOtpNotificationTitle
import com.maildock.android.ui.util.OTP_FRESH_WINDOW_SEC
import com.maildock.android.ui.util.folderLabel
import com.maildock.android.ui.util.formatOtpCode
import com.maildock.android.ui.util.formatRelativeTimeZh
import com.maildock.android.ui.util.isOtpFresh
import com.maildock.android.ui.util.normalizePasswordForProvider
import com.maildock.android.ui.util.parseHexColorArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiProviderKind
import java.time.ZoneId
import java.time.ZonedDateTime

class FormattersTest {

    @Test
    fun otpFreshnessRespects15MinuteBoundary() {
        val nowSec = 1_750_000_000L

        // Exact 0s age -> fresh
        assertTrue(isOtpFresh(nowSec, nowSec))
        // 14m 59s -> fresh
        assertTrue(isOtpFresh(nowSec - (OTP_FRESH_WINDOW_SEC - 1), nowSec))
        // Exact 15m (900s) -> fresh
        assertTrue(isOtpFresh(nowSec - OTP_FRESH_WINDOW_SEC, nowSec))
        // 15m 01s (901s) -> expired
        assertFalse(isOtpFresh(nowSec - (OTP_FRESH_WINDOW_SEC + 1), nowSec))
        // Minor future clock skew (+30s) -> fresh
        assertTrue(isOtpFresh(nowSec + 30L, nowSec))
        // Far future (+120s) -> not fresh
        assertFalse(isOtpFresh(nowSec + 120L, nowSec))
        // Invalid timestamp <= 0 -> not fresh
        assertFalse(isOtpFresh(0L, nowSec))
    }

    @Test
    fun relativeTimeZhFormatsAllBuckets() {
        val zone = ZoneId.of("Asia/Shanghai")
        // 2026-06-15 14:30:00 +08:00
        val now = ZonedDateTime.of(2026, 6, 15, 14, 30, 0, 0, zone)
        val nowSec = now.toEpochSecond()
        val nowMs = nowSec * 1000L

        assertEquals("刚刚", formatRelativeTimeZh(nowSec - 25, nowMs, zone))
        assertEquals("1分钟前", formatRelativeTimeZh(nowSec - 60, nowMs, zone))
        assertEquals("12分钟前", formatRelativeTimeZh(nowSec - 12 * 60, nowMs, zone))
        assertEquals("今天 09:05", formatRelativeTimeZh(
            ZonedDateTime.of(2026, 6, 15, 9, 5, 0, 0, zone).toEpochSecond(),
            nowMs,
            zone,
        ))
        assertEquals("昨天", formatRelativeTimeZh(
            ZonedDateTime.of(2026, 6, 14, 21, 0, 0, 0, zone).toEpochSecond(),
            nowMs,
            zone,
        ))
        assertEquals("03/08", formatRelativeTimeZh(
            ZonedDateTime.of(2026, 3, 8, 10, 0, 0, 0, zone).toEpochSecond(),
            nowMs,
            zone,
        ))
        assertEquals("2025/12/31", formatRelativeTimeZh(
            ZonedDateTime.of(2025, 12, 31, 23, 59, 0, 0, zone).toEpochSecond(),
            nowMs,
            zone,
        ))
    }

    @Test
    fun otpFormattingAndColorParsingAndGmailPasswordTrim() {
        assertEquals("123 456", formatOtpCode("123456"))
        assertEquals("1234 5678", formatOtpCode("12345678"))
        assertEquals("9876", formatOtpCode("9876"))

        assertEquals(0xFF059669L, parseHexColorArgb("#059669"))
        assertEquals(0x80059669L, parseHexColorArgb("#80059669"))
        assertNull(parseHexColorArgb("not-a-color"))

        assertEquals(
            "abcd efgh ijkl mnop".replace(" ", ""),
            normalizePasswordForProvider(FfiProviderKind.GMAIL, " abcd efgh ijkl mnop "),
        )
        assertEquals(
            "pass word",
            normalizePasswordForProvider(FfiProviderKind.CUSTOM, " pass word "),
        )
    }

    @Test
    fun folderLabelsIncludeTrashAndJunkInChinese() {
        assertEquals("收件箱", folderLabel(FfiFolderKind.INBOX))
        assertEquals("垃圾邮件", folderLabel(FfiFolderKind.JUNK))
        assertEquals("已发送", folderLabel(FfiFolderKind.SENT))
        assertEquals("草稿箱", folderLabel(FfiFolderKind.DRAFTS))
        assertEquals("已删除邮件", folderLabel(FfiFolderKind.TRASH))
    }

    @Test
    fun otpNotificationTitleReflectsAutoCopiedState() {
        val base = OtpAlert(
            accountId = "acc-1",
            accountLabel = "工作 Gmail",
            fromName = "GitHub",
            subject = "Verification code",
            otpCode = "482910",
            dedupKey = "mid:1",
            localMessageId = "msg-1",
            autoCopied = false,
        )
        assertEquals(
            "验证码 482 910 · 工作 Gmail",
            formatOtpNotificationTitle(base),
        )
        assertEquals(
            "验证码 482 910（已自动复制） · 工作 Gmail",
            formatOtpNotificationTitle(base.copy(autoCopied = true)),
        )
    }
}
