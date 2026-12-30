package com.maildock.android.ui

import com.maildock.android.ui.model.InboxScope
import com.maildock.android.ui.model.MailboxViewMode
import com.maildock.android.ui.model.ProviderGroupId
import com.maildock.android.ui.model.shouldTriggerOnDemandSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.maildock_uniffi.FfiFolderCounts
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiProviderKind

class MailboxViewModeTest {

    private fun sampleCounts(
        inbox: UInt = 12u,
        inboxUnread: UInt = 4u,
        junk: UInt = 0u,
        junkUnread: UInt = 0u,
        sent: UInt = 5u,
        drafts: UInt = 0u,
        trash: UInt = 0u,
        trashUnread: UInt = 0u,
        allUnread: UInt = 6u,
        starred: UInt = 3u,
    ) = FfiFolderCounts(
        inbox = inbox,
        inboxUnread = inboxUnread,
        junk = junk,
        junkUnread = junkUnread,
        sent = sent,
        drafts = drafts,
        trash = trash,
        trashUnread = trashUnread,
        allUnread = allUnread,
        starred = starred,
    )

    @Test
    fun quickViewsBuildExpectedMessageFilters() {
        val neteaseScope = InboxScope.ProviderGroup(ProviderGroupId.NETEASE)

        val inboxFilter = MailboxViewMode.Inbox.toMessageFilter(
            scope = neteaseScope,
            category = FfiMailCategory.OTP,
            search = "  482910 ",
        )
        assertNull(inboxFilter.accountId)
        assertEquals(listOf(FfiProviderKind.NETEASE163, FfiProviderKind.NETEASE126), inboxFilter.providers)
        assertEquals(FfiFolderKind.INBOX, inboxFilter.folder)
        assertEquals(FfiMailCategory.OTP, inboxFilter.category)
        assertEquals("482910", inboxFilter.search)
        assertNull(inboxFilter.unreadOnly)
        assertNull(inboxFilter.starredOnly)

        val unreadFilter = MailboxViewMode.AllUnread.toMessageFilter(scope = InboxScope.All)
        assertNull(unreadFilter.folder)
        assertEquals(true, unreadFilter.unreadOnly)
        assertNull(unreadFilter.starredOnly)

        val starredFilter = MailboxViewMode.Starred.toMessageFilter(scope = InboxScope.SingleAccount("acc-1"))
        assertEquals("acc-1", starredFilter.accountId)
        assertNull(starredFilter.folder)
        assertNull(starredFilter.unreadOnly)
        assertEquals(true, starredFilter.starredOnly)
    }

    @Test
    fun moreFoldersBuildExpectedMessageFilters() {
        listOf(
            FfiFolderKind.JUNK,
            FfiFolderKind.SENT,
            FfiFolderKind.DRAFTS,
            FfiFolderKind.TRASH,
        ).forEach { folder ->
            val mode = MailboxViewMode.MoreFolder(folder)
            val filter = mode.toMessageFilter(scope = InboxScope.All)
            assertEquals(folder, filter.folder)
            assertNull(filter.unreadOnly)
            assertNull(filter.starredOnly)
            assertEquals(folder, mode.syncTargetFolder)
        }
    }

    @Test
    fun onDemandSyncTriggersOnlyForEmptyMoreFolderWithEnabledAccounts() {
        val counts = sampleCounts(inbox = 0u, junk = 0u, sent = 5u, drafts = 0u, trash = 0u)

        // Never auto-sync Quick Views even if inbox count is 0
        assertFalse(shouldTriggerOnDemandSync(MailboxViewMode.Inbox, counts, enabledAccountsInScope = 2))
        assertFalse(shouldTriggerOnDemandSync(MailboxViewMode.AllUnread, counts, enabledAccountsInScope = 2))
        assertFalse(shouldTriggerOnDemandSync(MailboxViewMode.Starred, counts, enabledAccountsInScope = 2))

        // MoreFolder with 0 cached messages & >= 1 enabled account -> triggers
        assertTrue(shouldTriggerOnDemandSync(MailboxViewMode.MoreFolder(FfiFolderKind.JUNK), counts, enabledAccountsInScope = 1))
        assertTrue(shouldTriggerOnDemandSync(MailboxViewMode.MoreFolder(FfiFolderKind.DRAFTS), counts, enabledAccountsInScope = 2))
        assertTrue(shouldTriggerOnDemandSync(MailboxViewMode.MoreFolder(FfiFolderKind.TRASH), counts, enabledAccountsInScope = 1))

        // MoreFolder with cached messages already > 0 -> does NOT auto-sync
        assertFalse(shouldTriggerOnDemandSync(MailboxViewMode.MoreFolder(FfiFolderKind.SENT), counts, enabledAccountsInScope = 2))

        // MoreFolder with 0 enabled accounts in scope -> does NOT auto-sync
        assertFalse(shouldTriggerOnDemandSync(MailboxViewMode.MoreFolder(FfiFolderKind.TRASH), counts, enabledAccountsInScope = 0))
    }

    @Test
    fun badgeCountsMapCorrectlyAcrossQuickViewsAndMoreFolders() {
        val counts = sampleCounts(
            inboxUnread = 4u,
            allUnread = 9u,
            starred = 3u,
            junk = 7u,
            junkUnread = 2u,
            sent = 15u,
            drafts = 1u,
            trash = 8u,
        )
        assertEquals(4, MailboxViewMode.Inbox.badgeCount(counts))
        assertEquals(9, MailboxViewMode.AllUnread.badgeCount(counts))
        assertEquals(3, MailboxViewMode.Starred.badgeCount(counts))
        assertEquals(2, MailboxViewMode.MoreFolder(FfiFolderKind.JUNK).badgeCount(counts))
        assertEquals(15, MailboxViewMode.MoreFolder(FfiFolderKind.SENT).badgeCount(counts))
        assertEquals(1, MailboxViewMode.MoreFolder(FfiFolderKind.DRAFTS).badgeCount(counts))
        assertEquals(8, MailboxViewMode.MoreFolder(FfiFolderKind.TRASH).badgeCount(counts))

        val junkReadOnly = counts.copy(junkUnread = 0u, junk = 7u)
        assertEquals(7, MailboxViewMode.MoreFolder(FfiFolderKind.JUNK).badgeCount(junkReadOnly))
    }
}
