package com.maildock.android.ui.model

import com.maildock.android.ui.util.folderLabel
import uniffi.maildock_uniffi.FfiFolderCounts
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiMessageFilter

sealed interface MailboxViewMode {
    data object Inbox : MailboxViewMode
    data object AllUnread : MailboxViewMode
    data object Starred : MailboxViewMode
    data class MoreFolder(val folder: FfiFolderKind) : MailboxViewMode

    val label: String
        get() = when (this) {
            Inbox -> "收件箱"
            AllUnread -> "所有未读"
            Starred -> "已加星标"
            is MoreFolder -> folderLabel(folder)
        }

    val queryFolder: FfiFolderKind?
        get() = when (this) {
            Inbox -> FfiFolderKind.INBOX
            AllUnread -> null
            Starred -> null
            is MoreFolder -> folder
        }

    val unreadOnly: Boolean?
        get() = if (this == AllUnread) true else null

    val starredOnly: Boolean?
        get() = if (this == Starred) true else null

    val syncTargetFolder: FfiFolderKind
        get() = when (this) {
            Inbox, AllUnread, Starred -> FfiFolderKind.INBOX
            is MoreFolder -> folder
        }

    fun badgeCount(counts: FfiFolderCounts?): Int {
        if (counts == null) return 0
        return when (this) {
            Inbox -> counts.inboxUnread.toInt()
            AllUnread -> counts.allUnread.toInt()
            Starred -> counts.starred.toInt()
            is MoreFolder -> when (folder) {
                FfiFolderKind.INBOX -> counts.inboxUnread.toInt()
                FfiFolderKind.JUNK -> if (counts.junkUnread > 0u) counts.junkUnread.toInt() else counts.junk.toInt()
                FfiFolderKind.SENT -> counts.sent.toInt()
                FfiFolderKind.DRAFTS -> counts.drafts.toInt()
                FfiFolderKind.TRASH -> counts.trash.toInt()
            }
        }
    }

    fun toMessageFilter(
        scope: InboxScope,
        category: FfiMailCategory? = null,
        search: String? = null,
        limit: Int = 25,
        offset: Int = 0,
    ): FfiMessageFilter {
        val (accountId, providers) = scope.toQueryParams()
        return FfiMessageFilter(
            accountId = accountId,
            providers = providers,
            folder = queryFolder,
            category = category,
            search = search?.trim()?.takeIf { it.isNotEmpty() },
            otpOnly = null,
            unreadOnly = unreadOnly,
            starredOnly = starredOnly,
            limit = limit.toUInt(),
            offset = offset.toUInt(),
        )
    }

    companion object {
        val MORE_FOLDERS: List<FfiFolderKind> = listOf(
            FfiFolderKind.JUNK,
            FfiFolderKind.SENT,
            FfiFolderKind.DRAFTS,
            FfiFolderKind.TRASH,
        )
    }
}

fun cachedFolderCount(folder: FfiFolderKind, counts: FfiFolderCounts?): Int {
    if (counts == null) return 0
    return when (folder) {
        FfiFolderKind.INBOX -> counts.inbox.toInt()
        FfiFolderKind.JUNK -> counts.junk.toInt()
        FfiFolderKind.SENT -> counts.sent.toInt()
        FfiFolderKind.DRAFTS -> counts.drafts.toInt()
        FfiFolderKind.TRASH -> counts.trash.toInt()
    }
}

/**
 * On-demand read-only sync runs ONLY when switching to a MoreFolder (JUNK/SENT/DRAFTS/TRASH)
 * whose cached count in the active scope is 0 and there is at least 1 enabled account in scope.
 * Quick Views (Inbox, AllUnread, Starred) never trigger on-demand folder sync here.
 */
fun shouldTriggerOnDemandSync(
    viewMode: MailboxViewMode,
    scopedCounts: FfiFolderCounts?,
    enabledAccountsInScope: Int,
): Boolean {
    if (enabledAccountsInScope <= 0) return false
    val more = viewMode as? MailboxViewMode.MoreFolder ?: return false
    if (more.folder == FfiFolderKind.INBOX) return false
    return cachedFolderCount(more.folder, scopedCounts) == 0
}
