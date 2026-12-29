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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.*

sealed interface InboxScope {
    data object All : InboxScope
    data class ProviderGroup(val provider: FfiProviderKind) : InboxScope
    data class SingleAccount(val accountId: String) : InboxScope
}

data class InboxUiState(
    val scope: InboxScope = InboxScope.All,
    val folder: FfiFolderKind = FfiFolderKind.INBOX,
    val category: FfiMailCategory? = null,
    val searchQuery: String = "",
    val scopedCounts: FfiFolderCounts? = null,
    val messages: List<FfiMessageSummary> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val errorMessage: String? = null,
)

data class OtpFeedUiState(
    val messages: List<FfiMessageSummary> = emptyList(),
    val isLoading: Boolean = true,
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
    notifyOnOtp = null,
    autoCopyOtp = null,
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

    private val _otpState = MutableStateFlow(OtpFeedUiState())
    val otpState = _otpState.asStateFlow()

    private val _mobilePrefs = MutableStateFlow(readMobilePrefs())
    val mobilePrefs = _mobilePrefs.asStateFlow()

    private val _snackbar = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbar = _snackbar.asSharedFlow()

    private var searchDebounceJob: Job? = null
    private var inboxLoadJob: Job? = null
    private var otpLoadJob: Job? = null

    init {
        loadInitial()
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
        )
    }

    fun refreshMobilePrefs() {
        _mobilePrefs.value = readMobilePrefs()
    }

    fun emitSnackbar(message: String) {
        _snackbar.tryEmit(message)
    }

    fun loadInitial() {
        viewModelScope.launch {
            try {
                repository.refresh()
                refreshMobilePrefs()
                loadInboxPage(reset = true)
                loadOtpPage(reset = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = friendlyError(e)
                _inboxState.update { it.copy(isLoading = false, errorMessage = msg) }
                _otpState.update { it.copy(isLoading = false, errorMessage = msg) }
            }
        }
    }

    fun setInboxScope(scope: InboxScope) {
        if (_inboxState.value.scope == scope) return
        _inboxState.update { it.copy(scope = scope) }
        loadInboxPage(reset = true)
    }

    fun setInboxFolder(folder: FfiFolderKind) {
        if (_inboxState.value.folder == folder) return
        _inboxState.update { it.copy(folder = folder) }
        loadInboxPage(reset = true)
    }

    fun setInboxCategory(category: FfiMailCategory?) {
        if (_inboxState.value.category == category) return
        _inboxState.update { it.copy(category = category) }
        loadInboxPage(reset = true)
    }

    fun setSearchQuery(query: String) {
        _inboxState.update { it.copy(searchQuery = query) }
        searchDebounceJob?.cancel()
        searchDebounceJob = viewModelScope.launch {
            delay(250)
            loadInboxPage(reset = true)
        }
    }

    private fun InboxScope.toQueryParams(): Pair<String?, List<FfiProviderKind>?> = when (this) {
        InboxScope.All -> null to null
        is InboxScope.ProviderGroup -> null to listOf(provider)
        is InboxScope.SingleAccount -> accountId to null
    }

    fun loadInboxPage(reset: Boolean) {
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
                val filter = FfiMessageFilter(
                    accountId = accountId,
                    providers = providers,
                    folder = state.folder,
                    category = state.category,
                    search = state.searchQuery.trim().takeIf { it.isNotEmpty() },
                    otpOnly = null,
                    unreadOnly = null,
                    starredOnly = null,
                    limit = MailDockRepository.PAGE_SIZE.toUInt(),
                    offset = offset.toUInt(),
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _inboxState.update {
                    it.copy(isLoading = false, isLoadingMore = false, errorMessage = friendlyError(e))
                }
            }
        }
    }

    fun loadOtpPage(reset: Boolean) {
        val current = _otpState.value
        if (!reset && (current.isLoading || current.isLoadingMore || !current.hasMore)) return
        if (reset) otpLoadJob?.cancel()

        otpLoadJob = viewModelScope.launch {
            val offset = if (reset) 0 else current.messages.size
            _otpState.update {
                if (reset) it.copy(isLoading = true, errorMessage = null)
                else it.copy(isLoadingMore = true, errorMessage = null)
            }
            try {
                val filter = FfiMessageFilter(
                    accountId = null,
                    providers = null,
                    folder = null,
                    category = null,
                    search = null,
                    otpOnly = true,
                    unreadOnly = null,
                    starredOnly = null,
                    limit = MailDockRepository.PAGE_SIZE.toUInt(),
                    offset = offset.toUInt(),
                )
                val page = repository.listMessages(filter)
                _otpState.update {
                    val combined = if (reset) page else (it.messages + page).distinctBy { m -> m.id }
                    it.copy(
                        messages = combined,
                        isLoading = false,
                        isLoadingMore = false,
                        hasMore = page.size >= MailDockRepository.PAGE_SIZE,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _otpState.update {
                    it.copy(isLoading = false, isLoadingMore = false, errorMessage = friendlyError(e))
                }
            }
        }
    }

    fun syncCurrentInbox() {
        viewModelScope.launch {
            try {
                val state = _inboxState.value
                val (accountId, providers) = state.scope.toQueryParams()
                val outcome = repository.syncFolderForScope(state.folder, accountId, providers)
                loadInboxPage(reset = true)
                loadOtpPage(reset = true)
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
            }
        }
    }

    fun syncAllInbox() {
        viewModelScope.launch {
            try {
                val outcome = repository.syncAllInbox()
                loadInboxPage(reset = true)
                loadOtpPage(reset = true)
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
            }
        }
    }

    fun syncSingleAccount(accountId: String) {
        viewModelScope.launch {
            try {
                val outcome = repository.syncAccountFolder(accountId, FfiFolderKind.INBOX)
                loadInboxPage(reset = true)
                loadOtpPage(reset = true)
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
            }
        }
    }

    fun markMessageRead(messageId: String, isRead: Boolean) {
        viewModelScope.launch {
            runCatching {
                repository.markMessageRead(messageId, isRead)
                _inboxState.update { state ->
                    state.copy(
                        messages = state.messages.map {
                            if (it.id == messageId) it.copy(isReadLocal = isRead) else it
                        },
                    )
                }
                _otpState.update { state ->
                    state.copy(
                        messages = state.messages.map {
                            if (it.id == messageId) it.copy(isReadLocal = isRead) else it
                        },
                    )
                }
                val (accountId, providers) = _inboxState.value.scope.toQueryParams()
                val counts = repository.getFolderCounts(accountId, providers)
                _inboxState.update { it.copy(scopedCounts = counts) }
            }.onFailure { emitSnackbar(friendlyError(it)) }
        }
    }

    fun markAllReadCurrentScope() {
        viewModelScope.launch {
            runCatching {
                val state = _inboxState.value
                val (accountId, providers) = state.scope.toQueryParams()
                repository.markAllRead(accountId, providers, state.folder)
                loadInboxPage(reset = true)
                loadOtpPage(reset = true)
                emitSnackbar("已全部标记为已读")
            }.onFailure { emitSnackbar(friendlyError(it)) }
        }
    }

    suspend fun loadMessageDetail(
        messageId: String,
        loadRemoteImages: Boolean = false,
        darkMode: Boolean = false,
    ): Result<FfiMessageDetail> = runCatching {
        repository.getMessageDetail(messageId, loadRemoteImages, darkMode)
    }

    suspend fun validateHttpsUrl(rawUrl: String): String? =
        runCatching { repository.parseHttpsUrlSafe(rawUrl) }.getOrNull()

    suspend fun testConnection(input: FfiTestConnectionInput): Result<FfiTestConnectionResult> =
        runCatching { repository.testConnection(input) }

    suspend fun createAccount(input: FfiCreateAccountInput): Result<FfiAccountSummary> = runCatching {
        val created = repository.createAccount(input)
        loadInboxPage(reset = true)
        loadOtpPage(reset = true)
        created
    }

    suspend fun updateAccount(input: FfiUpdateAccountInput): Result<FfiAccountSummary> = runCatching {
        val updated = repository.updateAccount(input)
        loadInboxPage(reset = true)
        loadOtpPage(reset = true)
        updated
    }

    suspend fun deleteAccount(accountId: String): Result<Unit> = runCatching {
        repository.deleteAccount(accountId)
        if (_inboxState.value.scope is InboxScope.SingleAccount &&
            (_inboxState.value.scope as InboxScope.SingleAccount).accountId == accountId
        ) {
            _inboxState.update { it.copy(scope = InboxScope.All) }
        }
        loadInboxPage(reset = true)
        loadOtpPage(reset = true)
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
        loadInboxPage(reset = true)
        loadOtpPage(reset = true)
        if (report.pushPairingImported) {
            pushManager.initialize()
            refreshMobilePrefs()
        }
        report
    }

    suspend fun exportEncryptedConfig(
        includeProxy: Boolean,
        includePushPairing: Boolean,
        passphrase: String,
    ): Result<Pair<String, List<String>>> = runCatching {
        val sealed = repository.exportEncryptedConfig(
            FfiExportConfigInput(
                accountIds = null,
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
