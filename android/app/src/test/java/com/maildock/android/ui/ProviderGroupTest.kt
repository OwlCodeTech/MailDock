package com.maildock.android.ui

import com.maildock.android.ui.model.InboxScope
import com.maildock.android.ui.model.ProviderGroupId
import com.maildock.android.ui.model.collectScopedErrors
import com.maildock.android.ui.model.groupAccountsByProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.maildock_uniffi.FfiAccountSummary
import uniffi.maildock_uniffi.FfiAuthType
import uniffi.maildock_uniffi.FfiProviderKind

class ProviderGroupTest {

    private fun sampleAccount(
        id: String,
        provider: FfiProviderKind,
        label: String = id,
        unread: UInt = 0u,
        lastError: String? = null,
    ) = FfiAccountSummary(
        id = id,
        provider = provider,
        label = label,
        color = "#059669",
        email = "$id@example.com",
        imapHost = "imap.example.com",
        imapPort = 993u,
        useTls = true,
        authType = FfiAuthType.PASSWORD,
        useProxy = false,
        enabled = true,
        hasSecret = true,
        oauthConnected = false,
        oauthClientId = null,
        lastSyncAt = null,
        lastError = lastError,
        messageCount = 10u,
        unreadCount = unread,
        otpCount = 1u,
        createdAt = 1_700_000_000L,
        notifyEnabled = true,
    )

    @Test
    fun netease163And126MergeIntoSingleNeteaseGroup() {
        val accounts = listOf(
            sampleAccount("a1", FfiProviderKind.NETEASE163, "工作163", unread = 3u),
            sampleAccount("a2", FfiProviderKind.NETEASE126, "个人126", unread = 4u),
        )

        val sections = groupAccountsByProvider(accounts)

        assertEquals(1, sections.size)
        val netease = sections.single()
        assertEquals(ProviderGroupId.NETEASE, netease.groupId)
        assertEquals(listOf("a1", "a2"), netease.accounts.map { it.id })
        assertEquals(7, netease.unreadCount)
        assertEquals(ProviderGroupId.NETEASE, ProviderGroupId.fromProvider(FfiProviderKind.NETEASE163))
        assertEquals(ProviderGroupId.NETEASE, ProviderGroupId.fromProvider(FfiProviderKind.NETEASE126))
        assertEquals(FfiProviderKind.NETEASE163, ProviderGroupId.NETEASE.defaultPreset)
    }

    @Test
    fun emptyProviderGroupsAreOmittedAndOrderedConsistently() {
        val accounts = listOf(
            sampleAccount("c1", FfiProviderKind.CUSTOM, unread = 1u),
            sampleAccount("g1", FfiProviderKind.GMAIL, unread = 2u),
            sampleAccount("n1", FfiProviderKind.NETEASE126, unread = 5u),
        )

        val sections = groupAccountsByProvider(accounts)

        assertEquals(
            listOf(ProviderGroupId.GMAIL, ProviderGroupId.NETEASE, ProviderGroupId.CUSTOM),
            sections.map { it.groupId },
        )
        assertTrue(groupAccountsByProvider(emptyList()).isEmpty())
    }

    @Test
    fun inboxScopeQueryParamsMatchExpectedProviders() {
        val (allAcc, allProviders) = InboxScope.All.toQueryParams()
        assertNull(allAcc)
        assertNull(allProviders)

        val (neteaseAcc, neteaseProviders) = InboxScope.ProviderGroup(ProviderGroupId.NETEASE).toQueryParams()
        assertNull(neteaseAcc)
        assertEquals(
            listOf(FfiProviderKind.NETEASE163, FfiProviderKind.NETEASE126),
            neteaseProviders,
        )

        val (gmailAcc, gmailProviders) = InboxScope.ProviderGroup(ProviderGroupId.GMAIL).toQueryParams()
        assertNull(gmailAcc)
        assertEquals(listOf(FfiProviderKind.GMAIL), gmailProviders)

        val (singleAcc, singleProviders) = InboxScope.SingleAccount("acc-42").toQueryParams()
        assertEquals("acc-42", singleAcc)
        assertNull(singleProviders)
    }

    @Test
    fun scopedErrorsFilterStrictlyByActiveScope() {
        val accounts = listOf(
            sampleAccount("g1", FfiProviderKind.GMAIL, "主Gmail", lastError = "代理连接超时"),
            sampleAccount("n1", FfiProviderKind.NETEASE163, "网易163", lastError = "授权码失效"),
            sampleAccount("n2", FfiProviderKind.NETEASE126, "网易126", lastError = null),
            sampleAccount("q1", FfiProviderKind.QQ, "QQ邮箱", lastError = null),
        )
        val syncErrors = mapOf("n2" to "握手失败")

        val allErrors = collectScopedErrors(InboxScope.All, accounts, syncErrors)
        assertEquals(listOf("g1", "n1", "n2"), allErrors.map { it.accountId })

        val neteaseErrors = collectScopedErrors(
            InboxScope.ProviderGroup(ProviderGroupId.NETEASE),
            accounts,
            syncErrors,
        )
        assertEquals(listOf("n1", "n2"), neteaseErrors.map { it.accountId })

        val qqErrors = collectScopedErrors(
            InboxScope.ProviderGroup(ProviderGroupId.QQ),
            accounts,
            syncErrors,
        )
        assertTrue(qqErrors.isEmpty())

        val singleError = collectScopedErrors(InboxScope.SingleAccount("g1"), accounts, syncErrors)
        assertEquals(1, singleError.size)
        assertEquals("主Gmail", singleError.single().accountLabel)
        assertFalse(InboxScope.SingleAccount("q1").matchesAccount(accounts.first()))
    }
}
