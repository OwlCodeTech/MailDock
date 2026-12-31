package com.maildock.android.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maildock.android.core.MailDockRepository
import com.maildock.android.core.PushChannelChoice
import com.maildock.android.core.mailDock
import com.maildock.android.oauth.OAuthCallbackBus
import com.maildock.android.sync.MailSyncForegroundService
import com.maildock.android.ui.model.InboxScope
import com.maildock.android.ui.model.MailboxViewMode
import com.maildock.android.ui.model.ProviderGroupId
import com.maildock.android.ui.model.shouldTriggerOnDemandSync
import com.maildock.android.ui.util.attachmentsRootDir
import com.maildock.android.ui.util.clearAttachmentBitmapCache
import com.maildock.android.ui.util.folderLabel
import com.maildock.android.ui.util.normalizeSenderRuleList
import com.maildock.android.ui.util.toggleMutedSenderLists
import com.maildock.android.ui.util.toggleVipSenderLists
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.*

data class InboxUiState(
    val scope: InboxScope = InboxScope.All,
    val viewMode: MailboxViewMode = MailboxViewMode.Inbox,
    val category: FfiMailCategory? = null,
    val searchQuery: String = "",
    val scopedCounts: FfiFolderCounts? = null,
    val messages: List<FfiMessageSummary> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val errorMessage: String? = null,
)

fun applyMessageReadState(
    state: InboxUiState,
    messageId: String,
    isRead: Boolean,
): InboxUiState {
    val updatedMessages = if (state.viewMode == MailboxViewMode.AllUnread && isRead) {
        state.messages.filterNot { it.id == messageId }
    } else {
        state.messages.map {
            if (it.id == messageId) it.copy(isReadLocal = isRead) else it
        }
    }
    return state.copy(messages = updatedMessages)
}

fun formatRestoreMessageFeedback(result: FfiRestoreMessageResult): String =
    "已放回原处（${folderLabel(result.restoredFolder)}）"

fun formatEmptyTrashFeedback(result: FfiEmptyTrashResult): String = when {
    result.failedAccounts.isNotEmpty() ->
        "已清空 ${result.deletedCount} 封，部分账号失败：${result.failedAccounts.first()}"
    result.deletedCount > 0u ->
        "已清空回收站（共删除 ${result.deletedCount} 封邮件）"
    else ->
        "回收站已是空的"
}

data class FilesUiState(
    val accountId: String? = null,
    val fileKind: FfiAttachmentFileKind? = null,
    val downloadedOnly: Boolean = false,
    val searchQuery: String = "",
    val items: List<FfiAttachmentSummary> = emptyList(),
    val cacheStats: FfiAttachmentCacheStats? = null,
    val downloadingIds: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val errorMessage: String? = null,
)

data class MobilePrefSnapshot(
    val keepAliveForegroundEnabled: Boolean,
    val activePushChannel: PushChannelChoice,
    val ntfyWsUrl: String,
    val hasNtfyWsToken: Boolean,
    val unifiedPushEndpoint: String?,
    val fcmDeviceToken: String?,
    val backgroundHtmlDefault: Boolean,
    val moreFoldersExpanded: Boolean,
    val collapsedProviderGroups: Set<String>,
    val railCollapsed: Boolean,
)

fun emptyUpdateSettingsInput() = FfiUpdateSettingsInput(
    proxyEnabled = null,
    proxyProtocol = null,
    proxyHost = null,
    proxyPort = null,
    proxyUsername = null,
    proxyPassword = null,
    pollIntervalSec = null,
    maxMessagesPerAccount = null,
    theme = null,
    accentColor = null,
    notifyOnOtp = null,
    notifyOnNewMail = null,
    notificationMode = null,
    vipSenders = null,
    mutedSenders = null,
    autoCopyOtp = null,
    autoLoadRemoteImages = null,
    launchOnStartup = null,
    startMinimized = null,
    closeToTray = null,
    outlookDefaultClientId = null,
    pushRelayEnabled = null,
    pushRelayMode = null,
    pushRelayUrl = null,
    pushRelayToken = null,
    pushDeviceToken = null,
    pushE2eeEnabled = null,
    pushE2eeKeyB64 = null,
    aliasDomains = null,
)

class MailDockViewModel(application: Application) : AndroidViewModel(application) {
    private val runtime = application.mailDock
    val repository: MailDockRepository = runtime.repository
    val preferences = runtime.preferences
    val pushManager = runtime.push

    val accounts = repository.accounts
    val settings = repository.settings
    val globalFolderCounts = repository.folderCounts
    val isSyncing = repository.isSyncing
    val lastSyncAt = repository.lastSyncAt
    val syncErrors = repository.syncErrors
    val pushStatus = repository.pushStatus

    private val _inboxState = MutableStateFlow(InboxUiState())
    val inboxState = _inboxState.asStateFlow()

    private val _vaultEntries = MutableStateFlow<List<FfiAccountVaultEntry>>(emptyList())
    val vaultEntries = _vaultEntries.asStateFlow()

    private val _vaultLoading = MutableStateFlow(false)
    val vaultLoading = _vaultLoading.asStateFlow()

    private val _vaultError = MutableStateFlow<String?>(null)
    val vaultError = _vaultError.asStateFlow()

    private val _filesState = MutableStateFlow(FilesUiState())
    val filesState = _filesState.asStateFlow()

    private val _syncingAccountIds = MutableStateFlow<Set<String>>(emptySet())
    val syncingAccountIds = _syncingAccountIds.asStateFlow()

    private val _isEmptyingTrash = MutableStateFlow(false)
    val isEmptyingTrash = _isEmptyingTrash.asStateFlow()

    private val _mobilePrefs = MutableStateFlow(readMobilePrefs())
    val mobilePrefs = _mobilePrefs.asStateFlow()

    private val _snackbar = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbar = _snackbar.asSharedFlow()

    private val autoSyncedScopeFolders = mutableSetOf<Pair<InboxScope, FfiFolderKind>>()
    private var searchDebounceJob: Job? = null
    private var inboxLoadJob: Job? = null
    private var silentRefreshJob: Job? = null
    private var lastForegroundSyncAttemptMs: Long = 0L
    private var vaultLoadJob: Job? = null
    private var filesSearchDebounceJob: Job? = null
    private var filesLoadJob: Job? = null

    init {
        loadInitial()
        viewModelScope.launch {
            repository.mailUpdates.collect {
                refreshInboxSilently()
            }
        }
    }

    private fun readMobilePrefs(): MobilePrefSnapshot {
        val hasToken = runCatching { preferences.ntfyWsToken.isNotEmpty() }.getOrDefault(false)
        return MobilePrefSnapshot(
            keepAliveForegroundEnabled = preferences.keepAliveForegroundEnabled,
            activePushChannel = preferences.activePushChannel,
            ntfyWsUrl = preferences.ntfyWsUrl,
            hasNtfyWsToken = hasToken,
            unifiedPushEndpoint = preferences.unifiedPushEndpoint,
            fcmDeviceToken = preferences.fcmDeviceToken,
            backgroundHtmlDefault = preferences.backgroundHtmlDefault,
            moreFoldersExpanded = preferences.moreFoldersExpanded,
            collapsedProviderGroups = preferences.collapsedProviderGroups,
            railCollapsed = preferences.railCollapsed,
        )
    }

    fun refreshMobilePrefs() {
        _mobilePrefs.value = readMobilePrefs()
    }

    fun setMoreFoldersExpanded(expanded: Boolean) {
        preferences.moreFoldersExpanded = expanded
        refreshMobilePrefs()
    }

    fun toggleProviderGroupCollapsed(groupId: ProviderGroupId) {
        val current = preferences.collapsedProviderGroups.toMutableSet()
        if (!current.add(groupId.name)) {
            current.remove(groupId.name)
        }
        preferences.collapsedProviderGroups = current
        refreshMobilePrefs()
    }

    fun setRailCollapsed(collapsed: Boolean) {
        preferences.railCollapsed = collapsed
        refreshMobilePrefs()
    }

    fun emitSnackbar(message: String) {
        _snackbar.tryEmit(message)
    }

    fun loadInitial() {
        viewModelScope.launch {
            try {
                repository.refresh()
                refreshMobilePrefs()
                loadInboxPage(reset = true, checkOnDemandSync = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = friendlyError(e)
                _inboxState.update { it.copy(isLoading = false, errorMessage = msg) }
            }
        }
    }

    fun setInboxScope(scope: InboxScope) {
        if (_inboxState.value.scope == scope) return
        _inboxState.update { it.copy(scope = scope) }
        loadInboxPage(reset = true, checkOnDemandSync = true)
    }

    fun setViewMode(viewMode: MailboxViewMode) {
        if (_inboxState.value.viewMode == viewMode) return
        _inboxState.update { it.copy(viewMode = viewMode) }
        loadInboxPage(reset = true, checkOnDemandSync = true)
    }

    fun setInboxCategory(category: FfiMailCategory?) {
        if (_inboxState.value.category == category) return
        _inboxState.update { it.copy(category = category) }
        loadInboxPage(reset = true, checkOnDemandSync = false)
    }

    fun setSearchQuery(query: String) {
        _inboxState.update { it.copy(searchQuery = query) }
        searchDebounceJob?.cancel()
        searchDebounceJob = viewModelScope.launch {
            delay(250)
            loadInboxPage(reset = true, checkOnDemandSync = false)
        }
    }

    fun loadInboxPage(reset: Boolean, checkOnDemandSync: Boolean = false) {
        val current = _inboxState.value
        if (!reset && (current.isLoading || current.isLoadingMore || !current.hasMore)) return
        if (reset) inboxLoadJob?.cancel()

        inboxLoadJob = viewModelScope.launch {
            val offset = if (reset) 0 else current.messages.size
            _inboxState.update {
                if (reset) it.copy(isLoading = true, errorMessage = null)
                else it.copy(isLoadingMore = true, errorMessage = null)
            }
            try {
                val state = _inboxState.value
                val (accountId, providers) = state.scope.toQueryParams()
                val filter = state.viewMode.toMessageFilter(
                    scope = state.scope,
                    category = state.category,
                    search = state.searchQuery,
                    limit = MailDockRepository.PAGE_SIZE,
                    offset = offset,
                )
                val page = repository.listMessages(filter)
                val counts = if (reset) repository.getFolderCounts(accountId, providers) else state.scopedCounts
                _inboxState.update {
                    val combined = if (reset) page else (it.messages + page).distinctBy { m -> m.id }
                    it.copy(
                        messages = combined,
                        scopedCounts = counts,
                        isLoading = false,
                        isLoadingMore = false,
                        hasMore = page.size >= MailDockRepository.PAGE_SIZE,
                        errorMessage = null,
                    )
                }

                if (checkOnDemandSync && reset) {
                    val more = state.viewMode as? MailboxViewMode.MoreFolder
                    if (more != null) {
                        val key = state.scope to more.folder
                        val enabledCount = accounts.value.count { it.enabled && state.scope.matchesAccount(it) }
                        if (key !in autoSyncedScopeFolders &&
                            shouldTriggerOnDemandSync(more, counts, enabledCount)
                        ) {
                            autoSyncedScopeFolders.add(key)
                            syncFolderSilently(more.folder, state.scope)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _inboxState.update {
                    it.copy(isLoading = false, isLoadingMore = false, errorMessage = friendlyError(e))
                }
            }
        }
    }

    private fun syncFolderSilently(folder: FfiFolderKind, scope: InboxScope) {
        val targetIds = accounts.value.filter { it.enabled && scope.matchesAccount(it) }.map { it.id }.toSet()
        viewModelScope.launch {
            _syncingAccountIds.update { it + targetIds }
            try {
                val (accountId, providers) = scope.toQueryParams()
                repository.syncFolderForScope(folder, accountId, providers)
                if (_inboxState.value.scope == scope &&
                    _inboxState.value.viewMode == MailboxViewMode.MoreFolder(folder)
                ) {
                    loadInboxPage(reset = true, checkOnDemandSync = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Scoped error banner surfaces account-level failures without interrupting navigation.
            } finally {
                _syncingAccountIds.update { it - targetIds }
            }
        }
    }

    fun syncCurrentInbox() {
        val state = _inboxState.value
        val targetIds = accounts.value.filter { it.enabled && state.scope.matchesAccount(it) }.map { it.id }.toSet()
        viewModelScope.launch {
            _syncingAccountIds.update { it + targetIds }
            try {
                val (accountId, providers) = state.scope.toQueryParams()
                val outcome = repository.syncFolderForScope(state.viewMode.syncTargetFolder, accountId, providers)
                loadInboxPage(reset = true, checkOnDemandSync = false)
                val failed = outcome.statuses.count { it.error != null }
                val newTotal = outcome.statuses.sumOf { it.newCount.toInt() }
                when {
                    outcome.statuses.isEmpty() -> emitSnackbar("暂无已启用的邮箱")
                    failed > 0 -> emitSnackbar("同步完成，$failed 个邮箱失败")
                    newTotal > 0 -> emitSnackbar("已同步 $newTotal 封新邮件")
                    else -> emitSnackbar("已是最新")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emitSnackbar(friendlyError(e))
            } finally {
                _syncingAccountIds.update { it - targetIds }
            }
        }
    }

    fun syncAllInbox() {
        val targetIds = accounts.value.filter { it.enabled }.map { it.id }.toSet()
        viewModelScope.launch {
            _syncingAccountIds.update { it + targetIds }
            try {
                val outcome = repository.syncAllInbox()
                loadInboxPage(reset = true, checkOnDemandSync = false)
                val failed = outcome.statuses.count { it.error != null }
                val newTotal = outcome.statuses.sumOf { it.newCount.toInt() }
                when {
                    outcome.statuses.isEmpty() -> emitSnackbar("暂无已启用的邮箱")
                    failed > 0 -> emitSnackbar("同步完成，$failed 个邮箱失败")
                    newTotal > 0 -> emitSnackbar("已同步 $newTotal 封新邮件")
                    else -> emitSnackbar("已是最新")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emitSnackbar(friendlyError(e))
            } finally {
                _syncingAccountIds.update { it - targetIds }
            }
        }
    }

    fun syncProviderGroup(groupId: ProviderGroupId) {
        val targetIds = accounts.value
            .filter { it.enabled && groupId.contains(it.provider) }
            .map { it.id }
            .toSet()
        viewModelScope.launch {
            _syncingAccountIds.update { it + targetIds }
            try {
                val outcome = repository.syncFolderForScope(
                    folder = FfiFolderKind.INBOX,
                    accountId = null,
                    providers = groupId.providers,
                )
                loadInboxPage(reset = true, checkOnDemandSync = false)
                val failed = outcome.statuses.count { it.error != null }
                val newTotal = outcome.statuses.sumOf { it.newCount.toInt() }
                when {
                    outcome.statuses.isEmpty() -> emitSnackbar("${groupId.label} 暂无已启用邮箱")
                    failed > 0 -> emitSnackbar("${groupId.label} 同步完成，$failed 个失败")
                    newTotal > 0 -> emitSnackbar("${groupId.label} 已同步 $newTotal 封新邮件")
                    else -> emitSnackbar("${groupId.label} 已是最新")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emitSnackbar(friendlyError(e))
            } finally {
                _syncingAccountIds.update { it - targetIds }
            }
        }
    }

    fun syncSingleAccount(accountId: String) {
        viewModelScope.launch {
            _syncingAccountIds.update { it + accountId }
            try {
                val outcome = repository.syncAccountFolder(accountId, FfiFolderKind.INBOX)
                loadInboxPage(reset = true, checkOnDemandSync = false)
                if (outcome.status.error != null) {
                    emitSnackbar("同步失败：${outcome.status.error}")
                } else {
                    val count = outcome.status.newCount.toInt()
                    emitSnackbar(if (count > 0) "已同步 $count 封新邮件" else "该邮箱已是最新")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emitSnackbar(friendlyError(e))
            } finally {
                _syncingAccountIds.update { it - accountId }
            }
        }
    }

    private fun refreshInboxSilently() {
        silentRefreshJob?.cancel()
        silentRefreshJob = viewModelScope.launch {
            try {
                val state = _inboxState.value
                val (accountId, providers) = state.scope.toQueryParams()
                val limit = maxOf(MailDockRepository.PAGE_SIZE, state.messages.size).coerceAtMost(200)
                val filter = state.viewMode.toMessageFilter(
                    scope = state.scope,
                    category = state.category,
                    search = state.searchQuery,
                    limit = limit,
                    offset = 0,
                )
                val page = repository.listMessages(filter)
                val counts = repository.getFolderCounts(accountId, providers)
                if (_inboxState.value.scope == state.scope &&
                    _inboxState.value.viewMode == state.viewMode &&
                    _inboxState.value.category == state.category &&
                    _inboxState.value.searchQuery == state.searchQuery
                ) {
                    _inboxState.update {
                        it.copy(
                            messages = page,
                            scopedCounts = counts,
                            hasMore = page.size >= limit,
                            errorMessage = null,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Silent background refresh never interrupts active browsing with error overlays.
            }
        }
    }

    suspend fun runForegroundAutoSyncLoop() {
        val nowMs = System.currentTimeMillis()
        val lastSyncMs = (lastSyncAt.value ?: 0L) * 1000L
        val lastAttemptOrSyncMs = maxOf(lastSyncMs, lastForegroundSyncAttemptMs)
        if (accounts.value.any { it.enabled } && nowMs - lastAttemptOrSyncMs >= 10_000L) {
            lastForegroundSyncAttemptMs = nowMs
            try {
                repository.syncAllInbox()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep foreground auto-sync loop alive on transient network errors.
            }
        }

        while (currentCoroutineContext().isActive) {
            val delayMs = try {
                repository.nextJitteredPollDelayMs()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                30_000L
            }
            delay(delayMs)
            if (accounts.value.any { it.enabled }) {
                lastForegroundSyncAttemptMs = System.currentTimeMillis()
                try {
                    repository.syncAllInbox()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Keep foreground auto-sync loop alive on transient network errors.
                }
            }
        }
    }

    fun toggleMessageRead(messageId: String, nextRead: Boolean) = markMessageRead(messageId, nextRead)

    fun deleteMessage(messageId: String) {
        _inboxState.update { state ->
            state.copy(messages = state.messages.filterNot { it.id == messageId })
        }
        viewModelScope.launch {
            runCatching {
                repository.deleteMessage(messageId)
            }.onSuccess { result ->
                when (result.mode) {
                    FfiDeleteMode.MOVED_TO_TRASH -> emitSnackbar("已移至回收站")
                    FfiDeleteMode.DELETED_PERMANENTLY -> emitSnackbar("已彻底删除")
                }
            }.onFailure { err ->
                refreshInboxSilently()
                emitSnackbar(friendlyError(err))
            }
        }
    }

    fun restoreMessage(messageId: String) {
        _inboxState.update { state ->
            state.copy(messages = state.messages.filterNot { it.id == messageId })
        }
        viewModelScope.launch {
            runCatching {
                repository.restoreMessage(messageId)
            }.onSuccess { result ->
                emitSnackbar(formatRestoreMessageFeedback(result))
            }.onFailure { err ->
                refreshInboxSilently()
                emitSnackbar(friendlyError(err))
            }
        }
    }

    fun emptyTrashCurrentScope() {
        if (_isEmptyingTrash.value) return
        viewModelScope.launch {
            _isEmptyingTrash.value = true
            try {
                val (accountId, providers) = _inboxState.value.scope.toQueryParams()
                val result = repository.emptyTrash(accountId, providers)
                loadInboxPage(reset = true, checkOnDemandSync = false)
                emitSnackbar(formatEmptyTrashFeedback(result))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emitSnackbar(friendlyError(e))
            } finally {
                _isEmptyingTrash.value = false
            }
        }
    }

    fun sendMail(
        input: FfiSendMailInput,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching {
                repository.sendMail(input)
            }.onSuccess {
                onSuccess()
            }.onFailure { err ->
                onError(friendlyError(err))
            }
        }
    }

    fun updateAutoLoadRemoteImages(enabled: Boolean) {
        viewModelScope.launch {
            runCatching {
                repository.updateSettings(
                    emptyUpdateSettingsInput().copy(autoLoadRemoteImages = enabled),
                )
            }.onFailure { err ->
                emitSnackbar(friendlyError(err))
            }
        }
    }

    fun updateNotifyOnNewMail(enabled: Boolean) {
        viewModelScope.launch {
            runCatching {
                repository.updateSettings(
                    emptyUpdateSettingsInput().copy(notifyOnNewMail = enabled),
                )
            }.onFailure { err ->
                emitSnackbar(friendlyError(err))
            }
        }
    }

    fun updateNotificationMode(mode: FfiNotificationMode) {
        viewModelScope.launch {
            runCatching {
                repository.updateSettings(
                    emptyUpdateSettingsInput().copy(
                        notificationMode = mode,
                        notifyOnNewMail = mode != FfiNotificationMode.OTP_ONLY,
                    ),
                )
            }.onFailure { err ->
                emitSnackbar(friendlyError(err))
            }
        }
    }

    fun updateNotificationSenderRules(
        vipSenders: List<String>? = null,
        mutedSenders: List<String>? = null,
        onComplete: (Result<Unit>) -> Unit = {},
    ) {
        val normalizedVip = vipSenders?.let(::normalizeSenderRuleList)
        val normalizedMuted = mutedSenders?.let(::normalizeSenderRuleList)
        viewModelScope.launch {
            runCatching {
                repository.updateSettings(
                    emptyUpdateSettingsInput().copy(
                        vipSenders = normalizedVip,
                        mutedSenders = normalizedMuted,
                    ),
                )
            }.onSuccess {
                onComplete(Result.success(Unit))
            }.onFailure { err ->
                emitSnackbar(friendlyError(err))
                onComplete(Result.failure(err))
            }
        }
    }

    fun toggleVipSender(fromEmail: String) {
        val currentSettings = settings.value
        val updated = toggleVipSenderLists(
            fromEmail = fromEmail,
            vipSenders = currentSettings?.vipSenders.orEmpty(),
            mutedSenders = currentSettings?.mutedSenders.orEmpty(),
        )
        if (updated == null) {
            emitSnackbar("无法识别该发件人邮箱地址")
            return
        }
        updateNotificationSenderRules(
            vipSenders = updated.vipSenders,
            mutedSenders = updated.mutedSenders,
        ) { result ->
            result.onSuccess {
                emitSnackbar(
                    if (updated.enabled) {
                        "已将 ${updated.email} 设为重要发件人（始终弹窗）"
                    } else {
                        "已取消 ${updated.email} 的重要发件人标记"
                    },
                )
            }
        }
    }

    fun toggleMutedSender(fromEmail: String) {
        val currentSettings = settings.value
        val updated = toggleMutedSenderLists(
            fromEmail = fromEmail,
            vipSenders = currentSettings?.vipSenders.orEmpty(),
            mutedSenders = currentSettings?.mutedSenders.orEmpty(),
        )
        if (updated == null) {
            emitSnackbar("无法识别该发件人邮箱地址")
            return
        }
        updateNotificationSenderRules(
            vipSenders = updated.vipSenders,
            mutedSenders = updated.mutedSenders,
        ) { result ->
            result.onSuccess {
                emitSnackbar(
                    if (updated.enabled) {
                        "已静音 ${updated.email} 的通知（验证码仍放行）"
                    } else {
                        "已恢复 ${updated.email} 的新邮件通知"
                    },
                )
            }
        }
    }

    fun markMessageOpenedInState(messageId: String) {
        _inboxState.update { state ->
            applyMessageReadState(state, messageId = messageId, isRead = true)
        }
    }

    fun markMessageRead(messageId: String, isRead: Boolean) {
        _inboxState.update { state ->
            applyMessageReadState(state, messageId = messageId, isRead = isRead)
        }

        viewModelScope.launch {
            runCatching {
                repository.markMessageRead(messageId, isRead)
                val (accountId, providers) = _inboxState.value.scope.toQueryParams()
                val counts = repository.getFolderCounts(accountId, providers)
                _inboxState.update { it.copy(scopedCounts = counts) }
            }.onFailure { err ->
                refreshInboxSilently()
                emitSnackbar(friendlyError(err))
            }
        }
    }

    fun toggleMessageStarred(
        messageId: String,
        nextStarred: Boolean,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        val snapshotMessages = _inboxState.value.messages
        val snapshotCounts = _inboxState.value.scopedCounts
        val currentMode = _inboxState.value.viewMode

        _inboxState.update { state ->
            val updatedMessages = if (currentMode == MailboxViewMode.Starred && !nextStarred) {
                state.messages.filterNot { it.id == messageId }
            } else {
                state.messages.map {
                    if (it.id == messageId) it.copy(isStarred = nextStarred) else it
                }
            }
            val updatedCounts = state.scopedCounts?.let { counts ->
                val delta = if (nextStarred) 1 else -1
                counts.copy(starred = (counts.starred.toInt() + delta).coerceAtLeast(0).toUInt())
            }
            state.copy(messages = updatedMessages, scopedCounts = updatedCounts)
        }

        viewModelScope.launch {
            runCatching {
                repository.markMessageStarred(messageId, nextStarred)
                val (accountId, providers) = _inboxState.value.scope.toQueryParams()
                val refreshedCounts = repository.getFolderCounts(accountId, providers)
                _inboxState.update { it.copy(scopedCounts = refreshedCounts) }
            }.onSuccess {
                onResult?.invoke(true)
            }.onFailure { err ->
                _inboxState.update { it.copy(messages = snapshotMessages, scopedCounts = snapshotCounts) }
                emitSnackbar(friendlyError(err))
                onResult?.invoke(false)
            }
        }
    }

    fun markAllReadCurrentScope() {
        viewModelScope.launch {
            runCatching {
                val state = _inboxState.value
                val (accountId, providers) = state.scope.toQueryParams()
                repository.markAllRead(accountId, providers, state.viewMode.queryFolder)
                loadInboxPage(reset = true, checkOnDemandSync = false)
                emitSnackbar("已全部标记为已读")
            }.onFailure { emitSnackbar(friendlyError(it)) }
        }
    }

    suspend fun loadMessageDetail(
        messageId: String,
        loadRemoteImages: Boolean = false,
        darkMode: Boolean = false,
        preserveManualUnread: Boolean = false,
    ): Result<FfiMessageDetail> = runCatching {
        val loaded = repository.getMessageDetail(
            messageId = messageId,
            loadRemoteImages = loadRemoteImages,
            darkMode = darkMode,
            preserveUnread = preserveManualUnread,
        )
        val effectiveRead = !preserveManualUnread
        _inboxState.update { state ->
            applyMessageReadState(state, messageId = messageId, isRead = effectiveRead)
        }
        val (accountId, providers) = _inboxState.value.scope.toQueryParams()
        val counts = runCatching { repository.getFolderCounts(accountId, providers) }.getOrNull()
        if (counts != null) {
            _inboxState.update { it.copy(scopedCounts = counts) }
        }
        loaded
    }.onFailure {
        refreshInboxSilently()
    }

    suspend fun validateHttpsUrl(rawUrl: String): String? =
        runCatching { repository.parseHttpsUrlSafe(rawUrl) }.getOrNull()

    suspend fun testConnection(input: FfiTestConnectionInput): Result<FfiTestConnectionResult> =
        runCatching { repository.testConnection(input) }

    suspend fun createAccount(input: FfiCreateAccountInput): Result<FfiAccountSummary> = runCatching {
        val created = repository.createAccount(input)
        loadInboxPage(reset = true, checkOnDemandSync = false)
        created
    }

    suspend fun updateAccount(input: FfiUpdateAccountInput): Result<FfiAccountSummary> = runCatching {
        val updated = repository.updateAccount(input)
        loadInboxPage(reset = true, checkOnDemandSync = false)
        updated
    }

    suspend fun deleteAccount(accountId: String): Result<Unit> = runCatching {
        repository.deleteAccount(accountId)
        val remaining = accounts.value
        val currentScope = _inboxState.value.scope
        val scopeInvalidated = when (currentScope) {
            InboxScope.All -> false
            is InboxScope.SingleAccount -> currentScope.accountId == accountId
            is InboxScope.ProviderGroup -> remaining.none { currentScope.groupId.contains(it.provider) }
        }
        if (scopeInvalidated) {
            _inboxState.update { it.copy(scope = InboxScope.All) }
        }
        if (_filesState.value.accountId == accountId) {
            _filesState.update { it.copy(accountId = null) }
        }
        loadInboxPage(reset = true, checkOnDemandSync = false)
    }

    // ---- Per-Account Encrypted Notebook / Password Vault ----

    fun loadVaultEntries(accountId: String?, query: String = "") {
        vaultLoadJob?.cancel()
        vaultLoadJob = viewModelScope.launch {
            _vaultLoading.value = true
            _vaultError.value = null
            try {
                val trimmed = query.trim().ifBlank { null }
                val entries = repository.listVaultEntries(accountId = accountId, search = trimmed)
                _vaultEntries.value = entries
                _vaultLoading.value = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _vaultLoading.value = false
                _vaultError.value = friendlyError(e)
            }
        }
    }

    suspend fun createVaultEntry(input: FfiCreateVaultEntryInput): Result<FfiAccountVaultEntry> =
        runCatching { repository.createVaultEntry(input) }

    suspend fun updateVaultEntry(input: FfiUpdateVaultEntryInput): Result<FfiAccountVaultEntry> =
        runCatching { repository.updateVaultEntry(input) }

    suspend fun deleteVaultEntry(entryId: String): Result<Unit> =
        runCatching { repository.deleteVaultEntry(entryId) }

    // ---- Dedicated Files / Attachments Hub ----

    fun setFilesAccountFilter(accountId: String?) {
        if (_filesState.value.accountId == accountId) return
        _filesState.update { it.copy(accountId = accountId) }
        loadAttachmentsPage(reset = true)
    }

    fun setFilesKindFilter(kind: FfiAttachmentFileKind?) {
        if (_filesState.value.fileKind == kind) return
        _filesState.update { it.copy(fileKind = kind) }
        loadAttachmentsPage(reset = true)
    }

    fun setFilesDownloadedOnly(downloadedOnly: Boolean) {
        if (_filesState.value.downloadedOnly == downloadedOnly) return
        _filesState.update { it.copy(downloadedOnly = downloadedOnly) }
        loadAttachmentsPage(reset = true)
    }

    fun setFilesSearchQuery(query: String) {
        _filesState.update { it.copy(searchQuery = query) }
        filesSearchDebounceJob?.cancel()
        filesSearchDebounceJob = viewModelScope.launch {
            delay(250)
            loadAttachmentsPage(reset = true)
        }
    }

    fun loadAttachmentsPage(reset: Boolean) {
        val current = _filesState.value
        if (!reset && (current.isLoading || current.isLoadingMore || !current.hasMore)) return
        if (reset) filesLoadJob?.cancel()

        filesLoadJob = viewModelScope.launch {
            val offset = if (reset) 0 else current.items.size
            _filesState.update {
                if (reset) it.copy(isLoading = true, errorMessage = null)
                else it.copy(isLoadingMore = true, errorMessage = null)
            }
            try {
                val state = _filesState.value
                val filter = FfiAttachmentFilter(
                    accountId = state.accountId,
                    fileKind = state.fileKind,
                    downloadedOnly = if (state.downloadedOnly) true else null,
                    search = state.searchQuery.trim().ifBlank { null },
                    limit = MailDockRepository.PAGE_SIZE.toUInt(),
                    offset = offset.toUInt(),
                )
                val page = repository.listAttachments(filter)
                val stats = if (reset) repository.getAttachmentCacheStats(state.accountId) else state.cacheStats
                _filesState.update {
                    val combined = if (reset) page else (it.items + page).distinctBy { item -> item.id }
                    it.copy(
                        items = combined,
                        cacheStats = stats,
                        isLoading = false,
                        isLoadingMore = false,
                        hasMore = page.size >= MailDockRepository.PAGE_SIZE,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _filesState.update {
                    it.copy(isLoading = false, isLoadingMore = false, errorMessage = friendlyError(e))
                }
            }
        }
    }

    suspend fun downloadAttachment(attachmentId: String): Result<FfiAttachmentSummary> {
        _filesState.update { it.copy(downloadingIds = it.downloadingIds + attachmentId) }
        return try {
            val destDir = attachmentsRootDir(getApplication()).absolutePath
            val downloaded = repository.downloadAttachment(attachmentId, destDir)
            val stats = runCatching {
                repository.getAttachmentCacheStats(_filesState.value.accountId)
            }.getOrNull()
            _filesState.update { state ->
                state.copy(
                    items = state.items.map { if (it.id == downloaded.id) downloaded else it },
                    cacheStats = stats ?: state.cacheStats,
                )
            }
            Result.success(downloaded)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            _filesState.update { it.copy(downloadingIds = it.downloadingIds - attachmentId) }
        }
    }

    suspend fun deleteLocalAttachment(attachmentId: String): Result<ULong> = runCatching {
        val freed = repository.deleteLocalAttachmentFile(attachmentId)
        val stats = runCatching {
            repository.getAttachmentCacheStats(_filesState.value.accountId)
        }.getOrNull()
        _filesState.update { state ->
            val updatedItems = if (state.downloadedOnly) {
                state.items.filterNot { it.id == attachmentId }
            } else {
                state.items.map { item ->
                    if (item.id == attachmentId) item.copy(localPath = null, downloadedAt = null) else item
                }
            }
            state.copy(
                items = updatedItems,
                cacheStats = stats ?: state.cacheStats,
            )
        }
        freed
    }

    suspend fun clearLocalAttachmentCache(accountId: String? = null): Result<ULong> = runCatching {
        val freed = repository.clearLocalAttachmentCache(accountId)
        clearAttachmentBitmapCache()
        loadAttachmentsPage(reset = true)
        freed
    }

    suspend fun beginOutlookOAuth(clientId: String, tenant: String): Result<FfiOutlookOAuthRequest> =
        runCatching { repository.beginOutlookOAuth(clientId.trim(), tenant.trim()) }

    suspend fun completeOutlookOAuth(
        request: FfiOutlookOAuthRequest,
        callbackUrl: String,
        useProxy: Boolean,
    ): Result<FfiOAuthStartResult> = runCatching {
        repository.completeOutlookOAuth(request, callbackUrl, useProxy)
    }

    val oauthCallbacks = OAuthCallbackBus.callbacks

    suspend fun updateSettings(input: FfiUpdateSettingsInput): Result<FfiAppSettingsView> =
        runCatching { repository.updateSettings(input) }

    fun updateAliasDomains(
        domains: List<String>,
        onResult: ((Result<Unit>) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            runCatching {
                repository.updateSettings(
                    emptyUpdateSettingsInput().copy(aliasDomains = domains),
                )
            }.onSuccess {
                onResult?.invoke(Result.success(Unit))
            }.onFailure { err ->
                emitSnackbar(friendlyError(err))
                onResult?.invoke(Result.failure(err))
            }
        }
    }

    fun setBackgroundHtmlDefault(enabled: Boolean) {
        preferences.backgroundHtmlDefault = enabled
        refreshMobilePrefs()
    }

    fun setKeepAliveForeground(enabled: Boolean) {
        val app = getApplication<Application>()
        preferences.keepAliveForegroundEnabled = enabled
        val actual = if (enabled) {
            MailSyncForegroundService.start(app)
        } else {
            app.stopService(Intent(app, MailSyncForegroundService::class.java))
            false
        }
        preferences.keepAliveForegroundEnabled = actual
        refreshMobilePrefs()
        if (enabled && !actual) {
            emitSnackbar("系统限制了前台服务启动，将继续使用定时后台同步")
        } else {
            emitSnackbar(if (actual) "已开启前台持续收信服务" else "已关闭前台持续收信服务")
        }
    }

    fun selectPushChannel(choice: PushChannelChoice) {
        preferences.activePushChannel = choice
        refreshMobilePrefs()
        viewModelScope.launch {
            pushManager.initialize()
            refreshMobilePrefs()
        }
    }

    fun saveNtfyWebSocketConfig(url: String, token: String?, clearToken: Boolean) {
        preferences.ntfyWsUrl = url.trim()
        if (clearToken) {
            preferences.ntfyWsToken = ""
        } else if (!token.isNullOrBlank()) {
            preferences.ntfyWsToken = token.trim()
        }
        refreshMobilePrefs()
        viewModelScope.launch {
            pushManager.initialize()
            refreshMobilePrefs()
            emitSnackbar("WebSocket 推送配置已保存并尝试连接")
        }
    }

    fun reregisterUnifiedPush() {
        viewModelScope.launch {
            preferences.activePushChannel = PushChannelChoice.UNIFIED_PUSH
            pushManager.initialize()
            refreshMobilePrefs()
            emitSnackbar("已向 UnifiedPush 分发器发送重新注册请求")
        }
    }

    suspend fun getOrCreateE2eeKey(): Result<String> = runCatching {
        repository.getOrCreatePushE2eeKey()
    }

    suspend fun saveManualE2eeKey(keyB64: String): Result<FfiAppSettingsView> = runCatching {
        repository.updateSettings(
            emptyUpdateSettingsInput().copy(
                pushE2eeEnabled = true,
                pushE2eeKeyB64 = keyB64.trim(),
            ),
        )
    }

    suspend fun regenerateE2eeKey(): Result<String> = runCatching {
        repository.regeneratePushE2eeKey()
    }

    suspend fun decodeQrChunks(chunks: List<String>): Result<String> = runCatching {
        repository.decodeTransferQrChunks(chunks)
    }

    suspend fun importEncryptedConfig(
        sealedJson: String,
        passphrase: String,
        updateExisting: Boolean,
    ): Result<FfiImportReport> = runCatching {
        val report = repository.importEncryptedConfig(sealedJson, passphrase, updateExisting)
        loadInboxPage(reset = true, checkOnDemandSync = false)
        if (report.pushPairingImported) {
            pushManager.initialize()
            refreshMobilePrefs()
        }
        report
    }

    suspend fun exportEncryptedConfig(
        accountIds: List<String>? = null,
        includeProxy: Boolean,
        includePushPairing: Boolean,
        passphrase: String,
    ): Result<Pair<String, List<String>>> = runCatching {
        val sealed = repository.exportEncryptedConfig(
            FfiExportConfigInput(
                accountIds = accountIds,
                includeProxy = includeProxy,
                includePushPairing = includePushPairing,
                passphrase = passphrase,
            ),
        )
        val chunks = repository.encodeTransferQrChunks(sealed, 600u)
        sealed to chunks
    }

    fun friendlyError(error: Throwable): String = when (error) {
        is FfiException.MailDock -> error.message
        is FfiException.Vault -> "密钥库操作失败：${error.message}"
        is LinkageError -> "缺少当前设备架构的原生核心库，请重新构建安装包"
        else -> error.message?.takeIf { it.isNotBlank() } ?: "操作失败，请稍后重试"
    }
}
