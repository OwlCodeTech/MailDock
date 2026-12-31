package com.maildock.android.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes read-state mutations (`markMessageRead`, `markAllRead`) and message detail opens
 * (`getMessageDetail`) in strict FIFO order on the caller's dispatcher before switching to IO.
 *
 * This prevents an in-flight swipe-unread (`markMessageRead(id, false)`) from finishing after
 * an immediate tap-to-open (`getMessageDetail(id)`) and flipping SQLite / UI state back to unread.
 */
class MessageReadStateCoordinator {
    private val readStateLock = Mutex()

    suspend fun markRead(
        messageId: String,
        isRead: Boolean,
        writeRead: suspend (String, Boolean) -> Unit,
    ) {
        readStateLock.withLock {
            writeRead(messageId, isRead)
        }
    }

    suspend fun markAllRead(writeAllRead: suspend () -> Unit) {
        readStateLock.withLock {
            writeAllRead()
        }
    }

    suspend fun <T> openDetail(
        messageId: String,
        preserveUnread: Boolean,
        fetchDetail: suspend (String) -> T,
        writeRead: suspend (String, Boolean) -> Unit,
        applyUnreadFlag: (T) -> T,
    ): T = readStateLock.withLock {
        val loaded = fetchDetail(messageId)
        if (preserveUnread) {
            writeRead(messageId, false)
            applyUnreadFlag(loaded)
        } else {
            loaded
        }
    }
}
