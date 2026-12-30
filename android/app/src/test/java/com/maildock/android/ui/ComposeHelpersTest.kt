package com.maildock.android.ui

import com.maildock.android.ui.screens.ComposeMode
import com.maildock.android.ui.screens.buildComposePrefill
import com.maildock.android.ui.screens.ensureSubjectPrefix
import com.maildock.android.ui.screens.parseEmailAddresses
import com.maildock.android.ui.screens.sanitizeAttachmentFilename
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiMessageDetail
import uniffi.maildock_uniffi.FfiMessageSummary
import uniffi.maildock_uniffi.FfiProviderKind

class ComposeHelpersTest {
    private fun sampleDetail(
        fromName: String = "Alice",
        fromEmail: String = "alice@example.com",
        toRaw: String = "\"Me\" <me@example.com>, Bob <bob@example.com>; \"Carol, Jr.\" <carol@example.com>",
        subject: String = "Quarterly Review",
        messageId: String? = "<msg-99@example.com>",
    ): FfiMessageDetail = FfiMessageDetail(
        actionLinks = emptyList(),
        darkReaderApplied = false,
        summary = FfiMessageSummary(
            folder = FfiFolderKind.INBOX,
            category = FfiMailCategory.GENERAL,
            hasActionLink = false,
            id = "local-99",
            accountId = "acc-1",
            accountLabel = "Work",
            accountColor = "#2563EB",
            accountEmail = "me@example.com",
            provider = FfiProviderKind.GMAIL,
            uid = 99u,
            subject = subject,
            fromName = fromName,
            fromEmail = fromEmail,
            toRaw = toRaw,
            dateTs = 1_700_000_000L,
            snippet = "Snippet fallback",
            otpCode = null,
            otpConfidence = 0u,
            isReadLocal = true,
            isStarred = false,
            hasHtml = false,
            fetchedAt = 1_700_000_001L,
        ),
        toRaw = toRaw,
        messageId = messageId,
        textBody = "Line 1\nLine 2",
        sanitizedHtml = null,
        hasRemoteImages = false,
        remoteImagesLoaded = false,
        attachments = emptyList(),
    )

    @Test
    fun parseEmailAddressesHandlesDisplayNamesQuotesAndDedup() {
        val parsed = parseEmailAddresses(
            "\"Doe, Jane\" <Jane@Example.com>, bob@example.com; alice@example.com, jane@example.com",
        )
        assertEquals(
            listOf("Jane@Example.com", "bob@example.com", "alice@example.com"),
            parsed,
        )
    }

    @Test
    fun ensureSubjectPrefixAvoidsDoublePrefix() {
        assertEquals("Re: Hello", ensureSubjectPrefix("Hello", "Re: "))
        assertEquals("Re: Hello", ensureSubjectPrefix("Re: Hello", "Re: "))
        assertEquals("re: Hello", ensureSubjectPrefix("re: Hello", "Re: "))
        assertEquals("Fwd: Hello", ensureSubjectPrefix("Hello", "Fwd: "))
        assertEquals("Fwd: Hello", ensureSubjectPrefix("Fwd: Hello", "Fwd: "))
        assertEquals("Fw: Hello", ensureSubjectPrefix("Fw: Hello", "Fwd: "))
    }

    @Test
    fun replyAllExcludesSelfAndSenderFromCc() {
        val detail = sampleDetail()
        val prefill = buildComposePrefill(
            mode = ComposeMode.REPLY_ALL,
            detail = detail,
            selfEmail = "ME@example.com",
        )
        assertEquals(listOf("alice@example.com"), prefill.to)
        assertEquals(listOf("bob@example.com", "carol@example.com"), prefill.cc)
        assertEquals("Re: Quarterly Review", prefill.subject)
        assertEquals("<msg-99@example.com>", prefill.inReplyTo)
        assertEquals("<msg-99@example.com>", prefill.references)
        assertTrue(prefill.body.contains("> Line 1"))
    }

    @Test
    fun forwardClearsRecipientsAndThreadingHeaders() {
        val detail = sampleDetail()
        val prefill = buildComposePrefill(
            mode = ComposeMode.FORWARD,
            detail = detail,
            selfEmail = "me@example.com",
        )
        assertTrue(prefill.to.isEmpty())
        assertTrue(prefill.cc.isEmpty())
        assertEquals("Fwd: Quarterly Review", prefill.subject)
        assertNull(prefill.inReplyTo)
        assertNull(prefill.references)
        assertTrue(prefill.body.contains("---------- 转发邮件 ----------"))
        assertTrue(prefill.body.contains("Line 1"))
    }

    @Test
    fun sanitizeAttachmentFilenameStripsPathAndUnsafeChars() {
        assertEquals("report_2026.pdf", sanitizeAttachmentFilename("../../dir/report:2026.pdf"))
        assertEquals("attachment.bin", sanitizeAttachmentFilename("   "))
    }
}
