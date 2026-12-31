package com.maildock.android.ui

import com.maildock.android.core.MessageReadStateCoordinator
import com.maildock.android.ui.model.MailboxViewMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiMessageSummary
import uniffi.maildock_uniffi.FfiProviderKind

@OptIn(ExperimentalCoroutinesApi::class)
class MessageReadStateTest {

    private fun sampleSummary(id: String, isReadLocal: Boolean) = FfiMessageSummary(
        folder = FfiFolderKind.INBOX,
        category = FfiMailCategory.GENERAL,
        hasActionLink = false,
        id = id,
        accountId = "acc-1",
        accountLabel = "Work",
        accountColor = "#2563EB",
        accountEmail = "me@example.com",
        provider = FfiProviderKind.GMAIL,
        uid = 10u,
        subject = "Weekly Report",
        fromName = "Alice",
        fromEmail = "alice@example.com",
        toRaw = "me@example.com",
        dateTs = 1_750_000_000L,
        snippet = "Please review.",
        otpCode = null,
        otpConfidence = 0u,
        isReadLocal = isReadLocal,
        isStarred = false,
        hasHtml = true,
        fetchedAt = 1_750_000_005L,
    )

    @Test
    fun swipeUnreadThenOpenDetailMarksInboxReadAndRemovesFromAllUnread() = runTest {
        val coordinator = MessageReadStateCoordinator()
        val dbReadState = mutableMapOf("msg-1" to true)
        var inboxState = InboxUiState(
            viewMode = MailboxViewMode.Inbox,
            messages = listOf(sampleSummary("msg-1", isReadLocal = true)),
        )

        // 1. User right-swipes message in Inbox to mark unread.
        inboxState = applyMessageReadState(inboxState, "msg-1", isRead = false)
        coordinator.markRead("msg-1", isRead = false) { id, read ->
            dbReadState[id] = read
        }
        assertFalse(inboxState.messages.single().isReadLocal)
        assertFalse(dbReadState.getValue("msg-1"))

        // 2. User taps to open detail; Rust get_message_detail marks SQLite read and returns isReadLocal=true.
        val opened = coordinator.openDetail(
            messageId = "msg-1",
            preserveUnread = false,
            fetchDetail = { id ->
                dbReadState[id] = true
                sampleSummary(id, isReadLocal = true)
            },
            writeRead = { id, read -> dbReadState[id] = read },
            applyUnreadFlag = { it.copy(isReadLocal = false) },
        )
        inboxState = applyMessageReadState(inboxState, opened.id, isRead = true)

        assertTrue(opened.isReadLocal)
        assertTrue(dbReadState.getValue("msg-1"))
        assertTrue(inboxState.messages.single().isReadLocal)

        // 3. In AllUnread view, opening removes the message immediately.
        val allUnreadState = InboxUiState(
            viewMode = MailboxViewMode.AllUnread,
            messages = listOf(
                sampleSummary("msg-1", isReadLocal = false),
                sampleSummary("msg-2", isReadLocal = false),
            ),
        )
        val afterOpenAllUnread = applyMessageReadState(allUnreadState, "msg-1", isRead = true)
        assertEquals(listOf("msg-2"), afterOpenAllUnread.messages.map { it.id })
    }

    @Test
    fun concurrentSwipeUnreadFollowedImmediatelyByOpenSerializesFifoAndEndsRead() = runTest {
        val coordinator = MessageReadStateCoordinator()
        val dbReadState = mutableMapOf("msg-1" to true)
        val writeOrder = mutableListOf<String>()
        val allowSwipeFinish = CompletableDeferred<Unit>()

        // Swipe-unread starts first and suspends inside IO write.
        val swipeJob = launch {
            coordinator.markRead("msg-1", isRead = false) { id, read ->
                allowSwipeFinish.await()
                dbReadState[id] = read
                writeOrder.add("markRead:$read")
            }
        }
        // Let swipeJob acquire the FIFO lock before openJob starts.
        testScheduler.runCurrent()

        // Immediate tap-to-open arrives while swipe-unread is still in flight.
        var openedSummary: FfiMessageSummary? = null
        val openJob = launch {
            openedSummary = coordinator.openDetail(
                messageId = "msg-1",
                preserveUnread = false,
                fetchDetail = { id ->
                    dbReadState[id] = true
                    writeOrder.add("openDetail:true")
                    sampleSummary(id, isReadLocal = true)
                },
                writeRead = { id, read ->
                    dbReadState[id] = read
                    writeOrder.add("writeRead:$read")
                },
                applyUnreadFlag = { it.copy(isReadLocal = false) },
            )
        }
        testScheduler.runCurrent()

        // Release swipe-unread; openDetail must run strictly AFTER swipe-unread finishes.
        allowSwipeFinish.complete(Unit)
        advanceUntilIdle()
        swipeJob.join()
        openJob.join()

        assertEquals(listOf("markRead:false", "openDetail:true"), writeOrder)
        assertTrue(dbReadState.getValue("msg-1"))
        assertTrue(openedSummary!!.isReadLocal)
    }

    @Test
    fun manualUnreadInDetailIsPreservedAcrossHtmlOrImageReload() = runTest {
        val coordinator = MessageReadStateCoordinator()
        val dbReadState = mutableMapOf("msg-1" to true)
        var inboxState = InboxUiState(
            viewMode = MailboxViewMode.Inbox,
            messages = listOf(sampleSummary("msg-1", isReadLocal = true)),
        )

        // User taps top-bar "标为未读" inside MessageDetailScreen.
        inboxState = applyMessageReadState(inboxState, "msg-1", isRead = false)
        coordinator.markRead("msg-1", isRead = false) { id, read ->
            dbReadState[id] = read
        }
        assertFalse(dbReadState.getValue("msg-1"))
        assertFalse(inboxState.messages.single().isReadLocal)

        // User toggles HTML/Dark Reader/Remote Images while userMarkedUnread == true.
        val reloaded = coordinator.openDetail(
            messageId = "msg-1",
            preserveUnread = true,
            fetchDetail = { id ->
                // Rust get_message_detail always sets read=true on fetch.
                dbReadState[id] = true
                sampleSummary(id, isReadLocal = true)
            },
            writeRead = { id, read ->
                dbReadState[id] = read
            },
            applyUnreadFlag = { it.copy(isReadLocal = false) },
        )
        inboxState = applyMessageReadState(inboxState, reloaded.id, isRead = false)

        assertFalse(reloaded.isReadLocal)
        assertFalse(dbReadState.getValue("msg-1"))
        assertFalse(inboxState.messages.single().isReadLocal)
    }
}
