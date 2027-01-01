package com.maildock.android.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.maildock_uniffi.*

class MailDockRepository internal constructor(
    private val open: () -> MailDockCore,
    private val notifyOtp: suspend (FfiNewOtpEvent, FfiAppSettingsView) -> Unit,
    private val notifyMail: suspend (FfiNewMailEvent, FfiAppSettingsView) -> Unit = { _, _ -> },
) {
    companion object {
        const val PAGE_SIZE = 25
        const val REDIRECT_URI = "maildock://oauth/callback"
    }

    private val core by lazy { open() }
    private val syncLock = Mutex()
    private val readStateCoordinator = MessageReadStateCoordinator()
    private val snapshotLock = Any()
    private val accountState = MutableStateFlow<List<FfiAccountSummary>>(emptyList())
    private val settingsState = MutableStateFlow<FfiAppSettingsView?>(null)
    private val countsState = MutableStateFlow<FfiFolderCounts?>(null)
    private val syncing = MutableStateFlow(false)
    private val lastSync = MutableStateFlow<Long?>(null)
    private val errors = MutableStateFlow<Map<String, String>>(emptyMap())
    private val transport = MutableStateFlow("正在检测推送")
    private val _mailUpdates = MutableSharedFlow<Int>(extraBufferCapacity = 8)

    val accounts = accountState.asStateFlow()
    val settings = settingsState.asStateFlow()
    val folderCounts = countsState.asStateFlow()
    val isSyncing = syncing.asStateFlow()
    val lastSyncAt = lastSync.asStateFlow() // Unix seconds
    val syncErrors = errors.asStateFlow()
    val pushStatus = transport.asStateFlow()
    val mailUpdates = _mailUpdates.asSharedFlow()

    internal fun pushStatusChanged(status: String) { transport.value = status }

    private suspend fun <T> io(block: suspend MailDockCore.() -> T) = withContext(Dispatchers.IO) { block(core) }

    private fun refreshAccounts() = synchronized(snapshotLock) {
        val all = core.listAccounts()
        accountState.value = all
        lastSync.value = all.mapNotNull { it.lastSyncAt }.maxOrNull()
        errors.value = all.mapNotNull { a -> a.lastError?.let { a.id to it } }.toMap()
        all
    }

    private fun refreshCounts() = synchronized(snapshotLock) {
        core.getFolderCounts(null, null).also { countsState.value = it }
    }

    private fun refreshSettings() = synchronized(snapshotLock) {
        core.getSettings().also { settingsState.value = it }
    }

    private fun refreshMail() {
        refreshAccounts()
        refreshCounts()
    }

    suspend fun refresh() = io { refreshMail(); refreshSettings() }
    suspend fun listAccounts() = io { refreshAccounts() }
    suspend fun createAccount(input: FfiCreateAccountInput) = io { createAccount(input).also { refreshMail() } }
    suspend fun updateAccount(input: FfiUpdateAccountInput) = io { updateAccount(input).also { refreshMail() } }
    suspend fun deleteAccount(accountId: String) = io { deleteAccount(accountId); refreshMail() }
    suspend fun testConnection(input: FfiTestConnectionInput) = io { testConnection(input) }

    suspend fun beginOutlookOAuth(clientId: String, tenant: String, redirectUri: String = REDIRECT_URI) =
        io { beginOutlookOauth(clientId, tenant, redirectUri) }

    suspend fun completeOutlookOAuth(request: FfiOutlookOAuthRequest, callbackUrl: String, useProxy: Boolean) =
        io { completeOutlookOauth(request, callbackUrl, useProxy) }

    suspend fun listVaultEntries(accountId: String? = null, search: String? = null) =
        io { listVaultEntries(accountId, search) }

    suspend fun createVaultEntry(input: FfiCreateVaultEntryInput) =
        io { createVaultEntry(input).also { refreshAccounts() } }

    suspend fun updateVaultEntry(input: FfiUpdateVaultEntryInput) = io { updateVaultEntry(input) }

    suspend fun deleteVaultEntry(entryId: String) = io {
        deleteVaultEntry(entryId)
        refreshAccounts()
        Unit
    }

    suspend fun listAttachments(
        filter: FfiAttachmentFilter = FfiAttachmentFilter(null, null, null, null, null, null),
    ) = io { listAttachments(filter.copy(limit = filter.limit ?: PAGE_SIZE.toUInt())) }

    suspend fun getAttachmentCacheStats(accountId: String? = null) = io { getAttachmentCacheStats(accountId) }
    suspend fun downloadAttachment(attachmentId: String, destDir: String) =
        io { downloadAttachment(attachmentId, destDir) }

    suspend fun deleteLocalAttachmentFile(attachmentId: String) = io { deleteLocalAttachmentFile(attachmentId) }
    suspend fun clearLocalAttachmentCache(accountId: String? = null) = io { clearLocalAttachmentCache(accountId) }

    suspend fun listMessages(
        filter: FfiMessageFilter = FfiMessageFilter(null, null, null, null, null, null, null, null, null, null),
    ) = io { listMessages(filter.copy(limit = filter.limit ?: PAGE_SIZE.toUInt())) }

    suspend fun getMessageDetail(
        messageId: String,
        loadRemoteImages: Boolean = false,
        darkMode: Boolean = false,
        preserveUnread: Boolean = false,
    ): FfiMessageDetail = readStateCoordinator.openDetail(
        messageId = messageId,
        preserveUnread = preserveUnread,
        fetchDetail = { id ->
            io {
                val loaded = getMessageDetail(id, loadRemoteImages, darkMode)
                if (!preserveUnread) {
                    refreshMail()
                    _mailUpdates.tryEmit(1)
                }
                loaded
            }
        },
        writeRead = { id, isRead ->
            io {
                markMessageRead(id, isRead)
                refreshMail()
                _mailUpdates.tryEmit(1)
            }
        },
        applyUnreadFlag = { loaded ->
            loaded.copy(summary = loaded.summary.copy(isReadLocal = false))
        },
    )

    suspend fun markMessageRead(messageId: String, isRead: Boolean = true) =
        readStateCoordinator.markRead(messageId, isRead) { id, read ->
            io {
                markMessageRead(id, read)
                refreshMail()
                _mailUpdates.tryEmit(1)
            }
        }

    suspend fun markMessageStarred(messageId: String, isStarred: Boolean) = io {
        markMessageStarred(messageId, isStarred)
        refreshMail()
    }

    suspend fun markAllRead(
        accountId: String? = null, providers: List<FfiProviderKind>? = null, folder: FfiFolderKind? = null,
    ) = readStateCoordinator.markAllRead {
        io {
            markAllRead(accountId, providers, folder)
            refreshMail()
            _mailUpdates.tryEmit(1)
        }
    }

    suspend fun getFolderCounts(accountId: String? = null, providers: List<FfiProviderKind>? = null) = io {
        if (accountId == null && providers == null) refreshCounts() else getFolderCounts(accountId, providers)
    }

    suspend fun sendMail(input: FfiSendMailInput) = io { sendMail(input) }

    suspend fun deleteMessage(messageId: String) = io {
        deleteMessage(messageId).also {
            refreshMail()
            _mailUpdates.tryEmit(1)
        }
    }

    suspend fun restoreMessage(messageId: String): FfiRestoreMessageResult = io {
        this.restoreMessage(messageId).also {
            refreshMail()
            _mailUpdates.tryEmit(1)
        }
    }

    suspend fun emptyTrash(
        accountId: String? = null,
        providers: List<FfiProviderKind>? = null,
    ): FfiEmptyTrashResult = io {
        this.emptyTrash(accountId, providers).also {
            refreshMail()
            _mailUpdates.tryEmit(1)
        }
    }

    // Serialize WorkManager, service and screen syncs. Deliver claimed OTPs and new mails before leaving IO,
    // even if the requesting screen disappears while Rust is blocking.
    private suspend fun <T> sync(
        block: MailDockCore.() -> T,
        otpEvents: (T) -> List<FfiNewOtpEvent>,
        mailEvents: (T) -> List<FfiNewMailEvent>,
        newCount: (T) -> Int,
    ) = io {
        syncLock.withLock {
            syncing.value = true
            try {
                val result = block(this)
                val currentSettings = refreshSettings()
                if (currentSettings.notifyOnOtp || currentSettings.autoCopyOtp) {
                    otpEvents(result).forEach { notifyOtp(it, currentSettings) }
                }
                mailEvents(result).forEach { notifyMail(it, currentSettings) }
                refreshMail()
                val totalNewCount = newCount(result)
                if (totalNewCount > 0) {
                    _mailUpdates.tryEmit(totalNewCount)
                }
                result
            } catch (e: Exception) {
                errors.value = mapOf("sync" to (e.message ?: "同步失败"))
                throw e
            } finally {
                syncing.value = false
            }
        }
    }

    suspend fun syncAccountFolder(accountId: String, folder: FfiFolderKind) = sync(
        block = { syncAccountFolder(accountId, folder) },
        otpEvents = { it.newOtps },
        mailEvents = { it.newMails },
        newCount = { it.status.newCount.toInt() },
    )

    suspend fun syncAllInbox() = sync(
        block = { syncAllInbox() },
        otpEvents = { it.newOtps },
        mailEvents = { it.newMails },
        newCount = { batch -> batch.statuses.sumOf { it.newCount.toInt() } },
    )

    suspend fun syncFolderForScope(
        folder: FfiFolderKind, accountId: String? = null, providers: List<FfiProviderKind>? = null,
    ) = sync(
        block = { syncFolderForScope(folder, accountId, providers) },
        otpEvents = { it.newOtps },
        mailEvents = { it.newMails },
        newCount = { batch -> batch.statuses.sumOf { it.newCount.toInt() } },
    )

    suspend fun nextJitteredPollDelayMs() = io {
        nextJitteredPollDelayMs().coerceIn(15_000uL, Long.MAX_VALUE.toULong()).toLong()
    }

    suspend fun getSettings() = io { refreshSettings() }
    suspend fun updateSettings(input: FfiUpdateSettingsInput) = io {
        synchronized(snapshotLock) { updateSettings(input).also { settingsState.value = it } }
    }

    suspend fun getOrCreatePushE2eeKey() = io { getOrCreatePushE2eeKey().also { refreshSettings() } }
    suspend fun regeneratePushE2eeKey() = io { regeneratePushE2eeKey().also { refreshSettings() } }
    suspend fun openAndDedupPushMessage(rawJson: String) = io { openAndDedupPushMessage(rawJson) }
    suspend fun tryMarkNotified(accountId: String, dedupKey: String) = io { tryMarkNotified(accountId, dedupKey) }

    suspend fun exportEncryptedConfig(input: FfiExportConfigInput) = io { exportEncryptedConfig(input) }
    suspend fun encodeTransferQrChunks(sealedJson: String, maxChunkChars: UInt) =
        io { encodeTransferQrChunks(sealedJson, maxChunkChars) }
    suspend fun decodeTransferQrChunks(chunks: List<String>) = io { decodeTransferQrChunks(chunks) }
    suspend fun importEncryptedConfig(sealedJson: String, passphrase: String, updateExisting: Boolean) =
        io { importEncryptedConfig(sealedJson, passphrase, updateExisting).also { refreshMail(); refreshSettings() } }

    suspend fun parseHttpsUrlSafe(raw: String) = io { parseHttpsUrlSafe(raw) }
}
