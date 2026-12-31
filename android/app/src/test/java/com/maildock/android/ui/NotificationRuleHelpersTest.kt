package com.maildock.android.ui

import com.maildock.android.ui.util.SenderNotificationState
import com.maildock.android.ui.util.normalizeSenderRuleInput
import com.maildock.android.ui.util.notificationModeLabel
import com.maildock.android.ui.util.notificationModeSummary
import com.maildock.android.ui.util.resolveSenderNotificationState
import com.maildock.android.ui.util.senderMatchesRuleList
import com.maildock.android.ui.util.toggleMutedSenderLists
import com.maildock.android.ui.util.toggleVipSenderLists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.maildock_uniffi.FfiNotificationMode

class NotificationRuleHelpersTest {

    @Test
    fun normalizeSenderRuleInputAcceptsEmailsAndDomains() {
        assertEquals("boss@corp.com", normalizeSenderRuleInput("  Boss@Corp.COM  "))
        assertEquals("alice+alerts@sub.example.co.uk", normalizeSenderRuleInput("Alice+Alerts@Sub.Example.CO.UK"))
        assertEquals("@bank.com", normalizeSenderRuleInput("bank.com"))
        assertEquals("@bank.com", normalizeSenderRuleInput("  @Bank.COM "))
        assertEquals("@promo.shop.io", normalizeSenderRuleInput("@Promo.Shop.IO"))
        assertEquals("@xn--fiq228c.xn--fiqs8s", normalizeSenderRuleInput("xn--fiq228c.xn--fiqs8s"))
    }

    @Test
    fun normalizeSenderRuleInputRejectsInvalidInputs() {
        assertEquals("", normalizeSenderRuleInput(""))
        assertEquals("", normalizeSenderRuleInput("   "))
        assertEquals("", normalizeSenderRuleInput("@"))
        assertEquals("", normalizeSenderRuleInput("not_a_valid_rule"))
        assertEquals("", normalizeSenderRuleInput("localhost"))
        assertEquals("", normalizeSenderRuleInput("@-bad.com"))
        assertEquals("", normalizeSenderRuleInput("@bad-.com"))
        assertEquals("", normalizeSenderRuleInput("user@.com"))
        assertEquals("", normalizeSenderRuleInput(".user@example.com"))
        assertEquals("", normalizeSenderRuleInput("user..name@example.com"))
        assertEquals("", normalizeSenderRuleInput("user@a@b.com"))
        assertEquals("", normalizeSenderRuleInput("user name@example.com"))
        assertEquals("", normalizeSenderRuleInput("https://example.com"))
    }

    @Test
    fun senderMatchesRuleListDistinguishesSubdomainFromFakeSuffix() {
        val rules = listOf("@bank.com", "alerts@github.com")

        val exactBank = senderMatchesRuleList("support@bank.com", rules)
        assertFalse(exactBank.exact)
        assertTrue(exactBank.domain)

        val subBank = senderMatchesRuleList("Notice <billing@mail.bank.com>", rules)
        assertFalse(subBank.exact)
        assertTrue(subBank.domain)

        val evilNoDot = senderMatchesRuleList("phish@evilbank.com", rules)
        assertFalse(evilNoDot.exact)
        assertFalse(evilNoDot.domain)
        assertFalse(evilNoDot.matched)

        val evilHyphen = senderMatchesRuleList("phish@evil-bank.com", rules)
        assertFalse(evilHyphen.exact)
        assertFalse(evilHyphen.domain)
        assertFalse(evilHyphen.matched)

        val exactGithub = senderMatchesRuleList("ALERTS@GITHUB.COM", rules)
        assertTrue(exactGithub.exact)
        assertFalse(exactGithub.domain)

        val otherGithub = senderMatchesRuleList("noreply@github.com", rules)
        assertFalse(otherGithub.matched)
    }

    @Test
    fun resolveSenderNotificationStateRespectsExactOverDomainPrecedence() {
        // Exact VIP beats domain Mute
        assertEquals(
            SenderNotificationState.VIP,
            resolveSenderNotificationState(
                fromEmail = "ceo@bank.com",
                vipSenders = listOf("ceo@bank.com"),
                mutedSenders = listOf("@bank.com"),
            ),
        )

        // Exact Mute beats domain VIP
        assertEquals(
            SenderNotificationState.MUTED,
            resolveSenderNotificationState(
                fromEmail = "ads@corp.com",
                vipSenders = listOf("@corp.com"),
                mutedSenders = listOf("ads@corp.com"),
            ),
        )

        // Subdomain falls back to domain rule when no exact override exists
        assertEquals(
            SenderNotificationState.MUTED,
            resolveSenderNotificationState(
                fromEmail = "promo@news.bank.com",
                vipSenders = listOf("ceo@bank.com"),
                mutedSenders = listOf("@bank.com"),
            ),
        )
        assertEquals(
            SenderNotificationState.VIP,
            resolveSenderNotificationState(
                fromEmail = "hr@team.corp.com",
                vipSenders = listOf("@corp.com"),
                mutedSenders = listOf("ads@corp.com"),
            ),
        )

        // Unmatched sender defaults to DEFAULT
        assertEquals(
            SenderNotificationState.DEFAULT,
            resolveSenderNotificationState(
                fromEmail = "hello@other.org",
                vipSenders = listOf("@corp.com"),
                mutedSenders = listOf("@bank.com"),
            ),
        )
    }

    @Test
    fun toggleVipAndMuteListsAreMutuallyExclusiveForExactEmails() {
        // Turning VIP ON adds to VIP and removes exact email from Muted (keeping domain rules intact)
        val vipOn = toggleVipSenderLists(
            fromEmail = "Boss <Boss@Bank.COM>",
            vipSenders = listOf("@trusted.org"),
            mutedSenders = listOf("boss@bank.com", "@bank.com"),
        )
        assertNotNull(vipOn)
        assertTrue(vipOn!!.enabled)
        assertEquals("boss@bank.com", vipOn.email)
        assertEquals(listOf("@trusted.org", "boss@bank.com"), vipOn.vipSenders)
        assertEquals(listOf("@bank.com"), vipOn.mutedSenders)

        // Turning VIP OFF removes exact email from VIP without touching Muted
        val vipOff = toggleVipSenderLists(
            fromEmail = "boss@bank.com",
            vipSenders = vipOn.vipSenders,
            mutedSenders = vipOn.mutedSenders,
        )
        assertNotNull(vipOff)
        assertFalse(vipOff!!.enabled)
        assertEquals(listOf("@trusted.org"), vipOff.vipSenders)
        assertEquals(listOf("@bank.com"), vipOff.mutedSenders)

        // Turning Mute ON adds to Muted and removes exact email from VIP
        val muteOn = toggleMutedSenderLists(
            fromEmail = "boss@bank.com",
            vipSenders = listOf("boss@bank.com", "@trusted.org"),
            mutedSenders = listOf("@promo.io"),
        )
        assertNotNull(muteOn)
        assertTrue(muteOn!!.enabled)
        assertEquals("boss@bank.com", muteOn.email)
        assertEquals(listOf("@trusted.org"), muteOn.vipSenders)
        assertEquals(listOf("@promo.io", "boss@bank.com"), muteOn.mutedSenders)

        // Turning Mute OFF removes exact email from Muted
        val muteOff = toggleMutedSenderLists(
            fromEmail = "BOSS@BANK.COM",
            vipSenders = muteOn.vipSenders,
            mutedSenders = muteOn.mutedSenders,
        )
        assertNotNull(muteOff)
        assertFalse(muteOff!!.enabled)
        assertEquals(listOf("@trusted.org"), muteOff.vipSenders)
        assertEquals(listOf("@promo.io"), muteOff.mutedSenders)

        // Invalid email returns null
        assertNull(toggleVipSenderLists("not-an-email", emptyList(), emptyList()))
        assertNull(toggleMutedSenderLists("   ", emptyList(), emptyList()))
    }

    @Test
    fun notificationModeLabelsAndSummariesCoverAllModes() {
        assertEquals("仅验证码", notificationModeLabel(FfiNotificationMode.OTP_ONLY))
        assertEquals("智能重要", notificationModeLabel(FfiNotificationMode.SMART_IMPORTANT))
        assertEquals("全部新邮件", notificationModeLabel(FfiNotificationMode.ALL))

        assertTrue(notificationModeSummary(FfiNotificationMode.OTP_ONLY).contains("验证码"))
        assertTrue(notificationModeSummary(FfiNotificationMode.SMART_IMPORTANT).contains("推广"))
        assertTrue(notificationModeSummary(FfiNotificationMode.ALL).contains("静音"))
    }
}
