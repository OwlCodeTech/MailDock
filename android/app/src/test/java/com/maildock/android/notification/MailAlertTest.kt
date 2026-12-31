package com.maildock.android.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiNewMailEvent
import uniffi.maildock_uniffi.FfiNewOtpEvent

class MailAlertTest {
    @Test
    fun mailAlertFromEventUsesMidAndNegativeDistinctNotificationId() {
        val mailEvent = FfiNewMailEvent(
            localMessageId = "local-1",
            messageId = "<msg-123@example.com>",
            uidValidity = 10u,
            uid = 42u,
            accountId = "acc-1",
            accountLabel = "Gmail",
            accountColor = "#EA4335",
            fromName = "Alice",
            fromEmail = "alice@example.com",
            subject = "Project Update",
            snippet = "Here is the weekly status summary.",
            dateTs = 1_700_000_000L,
            category = FfiMailCategory.GENERAL,
        )
        val otpEvent = FfiNewOtpEvent(
            localMessageId = "local-1",
            messageId = "<msg-123@example.com>",
            uidValidity = 10u,
            uid = 42u,
            accountId = "acc-1",
            accountLabel = "Gmail",
            accountColor = "#EA4335",
            fromName = "Alice",
            subject = "Project Update",
            otpCode = "123456",
            dateTs = 1_700_000_000L,
            autoCopied = false,
        )

        val mailAlert = MailAlert.from(mailEvent)
        val otpAlert = OtpAlert.from(otpEvent)

        assertEquals("mid:<msg-123@example.com>", mailAlert.dedupKey)
        assertTrue(mailAlert.notificationId < 0)
        assertNotEquals(OtpNotificationManager.SERVICE_ID, mailAlert.notificationId)
        assertNotEquals(otpAlert.notificationId, mailAlert.notificationId)
        assertEquals("Alice · Gmail", formatNewMailNotificationTitle(mailAlert))
        assertEquals("Project Update", formatNewMailNotificationText(mailAlert))
        assertEquals(
            "Project Update\nHere is the weekly status summary.",
            formatNewMailNotificationBigText(mailAlert),
        )
    }

    @Test
    fun mailAlertFallsBackToFromEmailAndUidAndDefaultSubject() {
        val mailEvent = FfiNewMailEvent(
            localMessageId = "local-2",
            messageId = "   ",
            uidValidity = 7u,
            uid = 99u,
            accountId = "acc-2",
            accountLabel = "QQ",
            accountColor = "#2563EB",
            fromName = "",
            fromEmail = "noreply@service.io",
            subject = "",
            snippet = "   ",
            dateTs = 1_700_000_000L,
            category = FfiMailCategory.GENERAL,
        )

        val alert = MailAlert.from(mailEvent)
        assertEquals("uid:7:99", alert.dedupKey)
        assertEquals("noreply@service.io · QQ", formatNewMailNotificationTitle(alert))
        assertEquals("(无主题)", formatNewMailNotificationText(alert))
        assertEquals("(无主题)", formatNewMailNotificationBigText(alert))
    }
}
