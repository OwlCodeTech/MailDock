package com.maildock.android.ui

import com.maildock.android.ui.model.MailboxViewMode
import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.maildock_uniffi.FfiEmptyTrashResult
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiRestoreMessageResult

class TrashUpgradeTest {

    @Test
    fun trashViewModeUsesRecycleBinLabel() {
        assertEquals("回收站", MailboxViewMode.MoreFolder(FfiFolderKind.TRASH).label)
    }

    @Test
    fun restoreFeedbackIncludesRestoredFolderLabel() {
        assertEquals(
            "已放回原处（收件箱）",
            formatRestoreMessageFeedback(
                FfiRestoreMessageResult(messageId = "m1", restoredFolder = FfiFolderKind.INBOX),
            ),
        )
        assertEquals(
            "已放回原处（垃圾邮件）",
            formatRestoreMessageFeedback(
                FfiRestoreMessageResult(messageId = "m2", restoredFolder = FfiFolderKind.JUNK),
            ),
        )
        assertEquals(
            "已放回原处（已发送）",
            formatRestoreMessageFeedback(
                FfiRestoreMessageResult(messageId = "m3", restoredFolder = FfiFolderKind.SENT),
            ),
        )
    }

    @Test
    fun emptyTrashFeedbackCoversDeletedEmptyAndPartialFailure() {
        assertEquals(
            "已清空回收站（共删除 12 封邮件）",
            formatEmptyTrashFeedback(
                FfiEmptyTrashResult(
                    deletedCount = 12u,
                    affectedAccounts = 2u,
                    failedAccounts = emptyList(),
                ),
            ),
        )
        assertEquals(
            "回收站已是空的",
            formatEmptyTrashFeedback(
                FfiEmptyTrashResult(
                    deletedCount = 0u,
                    affectedAccounts = 2u,
                    failedAccounts = emptyList(),
                ),
            ),
        )
        assertEquals(
            "已清空 5 封，部分账号失败：Work IMAP: auth expired",
            formatEmptyTrashFeedback(
                FfiEmptyTrashResult(
                    deletedCount = 5u,
                    affectedAccounts = 2u,
                    failedAccounts = listOf("Work IMAP: auth expired", "Backup: timeout"),
                ),
            ),
        )
    }
}
