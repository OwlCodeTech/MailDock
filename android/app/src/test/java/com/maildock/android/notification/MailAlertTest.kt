package com.maildock.android.notification

import com.maildock.android.ui.util.ensureSenderMutedLists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun ensureSenderMutedListsIsIdempotentAndRemovesFromVip() {
        val first = ensureSenderMutedLists(
            fromEmail = "Promo Bot <Ads@Shop.IO>",
            vipSenders = listOf("ads@shop.io", "@trusted.org"),
            mutedSenders = listOf("@noise.net"),
        )
        assertNotNull(first)
        assertTrue(first!!.enabled)
        assertEquals("ads@shop.io", first.email)
        assertEquals(listOf("@trusted.org"), first.vipSenders)
        assertEquals(listOf("@noise.net", "ads@shop.io"), first.mutedSenders)

        // Second tap must remain muted (idempotent) rather than unmuting.
        val second = ensureSenderMutedLists(
            fromEmail = "ADS@SHOP.IO",
            vipSenders = first.vipSenders,
            mutedSenders = first.mutedSenders,
        )
        assertNotNull(second)
        assertTrue(second!!.enabled)
        assertEquals("ads@shop.io", second.email)
        assertEquals(listOf("@trusted.org"), second.vipSenders)
        assertEquals(listOf("@noise.net", "ads@shop.io"), second.mutedSenders)

        assertNull(ensureSenderMutedLists("   ", emptyList(), emptyList()))
        assertNull(ensureSenderMutedLists("not-an-email", emptyList(), emptyList()))
    }

    @Test
    fun notificationActionRequestCodesAndConstantsAreDistinct() {
        val mailAlert = MailAlert(
            accountId = "acc-1",
            accountLabel = "Work",
            fromName = "Alice",
            fromEmail = "alice@example.com",
            subject = "Hello",
            snippet = "Body",
            dedupKey = "mid:1",
            localMessageId = "local-1",
        )
        val id = mailAlert.notificationId
        val markReadCode = MailNotificationActionReceiver.markReadRequestCode(id)
        val muteSenderCode = MailNotificationActionReceiver.muteSenderRequestCode(id)

        assertEquals(id xor 0x10000001, markReadCode)
        assertEquals(id xor 0x10000002, muteSenderCode)
        assertNotEquals(id, markReadCode)
        assertNotEquals(id, muteSenderCode)
        assertNotEquals(markReadCode, muteSenderCode)
        assertNotEquals(OtpNotificationManager.SERVICE_ID, markReadCode)
        assertNotEquals(OtpNotificationManager.SERVICE_ID, muteSenderCode)

        assertNotEquals(
            MailNotificationActionReceiver.ACTION_MARK_READ,
            MailNotificationActionReceiver.ACTION_MUTE_SENDER,
        )
        assertEquals(OtpNotificationManager.EXTRA_MESSAGE_ID, MailNotificationActionReceiver.EXTRA_MESSAGE_ID)
        assertEquals(OtpNotificationManager.EXTRA_NOTIFICATION_ID, MailNotificationActionReceiver.EXTRA_NOTIFICATION_ID)
        assertTrue(MailNotificationActionReceiver.EXTRA_FROM_EMAIL.isNotBlank())
    }
}
