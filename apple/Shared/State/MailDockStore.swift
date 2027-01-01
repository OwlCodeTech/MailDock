import Combine
import Foundation
import SwiftUI

@MainActor
public final class MailDockStore: ObservableObject {
    public static let pageSize: UInt32 = 50

    public let client: MailDockCoreClient?

    @Published public var accounts: [FfiAccountSummary] = []
    @Published public var messages: [FfiMessageSummary] = []
    @Published public var hasMoreMessages: Bool = false
    @Published public var isLoadingMessages: Bool = false
    @Published public var isLoadingMoreMessages: Bool = false
    @Published public var folderCounts: FfiFolderCounts = .empty
    @Published public var globalFolderCounts: FfiFolderCounts = .empty

    @Published public var viewScope: ViewScope = .all
    @Published public var quickView: QuickViewMode = .folder
    @Published public var activeFolder: FfiFolderKind = .inbox
    @Published public var activeCategory: FfiMailCategory? = nil
    @Published public var searchQuery: String = ""

    @Published public var selectedMessageId: String? = nil
    @Published public var selectedDetail: FfiMessageDetail? = nil
    @Published public var isLoadingDetail: Bool = false
    @Published public var detailError: String? = nil

    @Published public var settings: FfiAppSettingsView? = nil
    @Published public var vaultEntries: [FfiAccountVaultEntry] = []
    @Published public var isLoadingVault: Bool = false

    @Published public var attachments: [FfiAttachmentSummary] = []
    @Published public var attachmentCacheStats = FfiAttachmentCacheStats(
        totalCount: 0,
        downloadedCount: 0,
        downloadedBytes: 0
    )
    @Published public var downloadingAttachmentIds: Set<String> = []
    @Published public var isLoadingAttachments: Bool = false

    @Published public var isSyncing: Bool = false
    @Published public var syncingAccountIds: Set<String> = []
    @Published public var isEmptyingTrash: Bool = false
    @Published public var syncErrors: [String: String] = [:]
    @Published public var lastSyncAt: Int64? = nil

    @Published public var toast: ToastFeedback? = nil
    @Published public var bootstrapError: String? = nil

    /// Single-surface delivery callbacks wired by the active platform shell:
    /// - iPhone / iPad wire these to `NotificationCoordinator` (UNUserNotificationCenter).
    /// - macOS wires these to its bottom-right floating `NSPanel` controller.
    public var onNewOtpDelivered: ((FfiNewOtpEvent) -> Void)?
    public var onNewMailDelivered: ((FfiNewMailEvent) -> Void)?

    private var manuallyMarkedUnreadIds: Set<String> = []
    private var searchDebounceTask: Task<Void, Never>?
    private var autoSyncTask: Task<Void, Never>?
    private var toastDismissTask: Task<Void, Never>?
    private var detailRequestSequence: UInt64 = 0

    public init(client: MailDockCoreClient?, bootstrapError: String? = nil) {
        self.client = client
        self.bootstrapError = bootstrapError
    }

    public static func live() -> MailDockStore {
        if ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil {
            return inMemory()
        }
        do {
            let dbPath = try MailDockCoreClient.defaultDatabasePath()
            let vault = KeychainSecretVault()
            let client = try MailDockCoreClient(dbPath: dbPath, vault: vault)
            return MailDockStore(client: client)
        } catch {
            return MailDockStore(client: nil, bootstrapError: friendlyError(error))
        }
    }

    public static func inMemory() -> MailDockStore {
        do {
            let client = try MailDockCoreClient(dbPath: ":memory:", vault: InMemorySecretVault())
            return MailDockStore(client: client)
        } catch {
            return MailDockStore(client: nil, bootstrapError: friendlyError(error))
        }
    }

    // MARK: - Computed Properties

    public var effectiveSyncFolder: FfiFolderKind {
        quickView == .folder ? activeFolder : .inbox
    }

    public var scopedAccounts: [FfiAccountSummary] {
        accounts.filter { viewScope.matchesAccount($0) }
    }

    public var hasEnabledAccounts: Bool {
        accounts.contains(where: \.enabled)
    }

    public var activeScopeTitle: String {
        switch quickView {
        case .unread:
            return viewScope == .all ? "全部未读" : "\(viewScope.displayTitle(accounts: accounts)) · 未读"
        case .starred:
            return viewScope == .all ? "星标邮件" : "\(viewScope.displayTitle(accounts: accounts)) · 星标"
        case .folder:
            if viewScope == .all {
                return folderLabel(activeFolder)
            }
            return "\(viewScope.displayTitle(accounts: accounts)) · \(folderLabel(activeFolder))"
        }
    }

    // MARK: - Lifecycle & Initial Load

    public func loadInitial() async {
        guard client != nil else { return }
        await refreshSettings()
        await refreshAccounts()
        await refreshFolderCounts()
        await refreshMessages(reset: true)
    }

    public func startAutoSyncLoop() {
        guard autoSyncTask == nil, let client else { return }
        autoSyncTask = Task { [weak self] in
            while !Task.isCancelled {
                let delayMs = await client.nextJitteredPollDelayMs()
                let clampedMs = min(max(delayMs, 15_000), 3_600_000)
                try? await Task.sleep(nanoseconds: clampedMs * 1_000_000)
                if Task.isCancelled { break }
                guard let self, self.hasEnabledAccounts else { continue }
                await self.syncAllInbox(silent: true)
            }
        }
    }

    public func stopAutoSyncLoop() {
        autoSyncTask?.cancel()
        autoSyncTask = nil
    }

    // MARK: - Scope / Filter Navigation

    public func setScope(_ scope: ViewScope) {
        guard viewScope != scope else { return }
        viewScope = scope
        Task {
            await refreshFolderCounts()
            await refreshMessages(reset: true)
        }
    }

    public func setQuickView(_ mode: QuickViewMode) {
        guard quickView != mode else { return }
        quickView = mode
        Task {
            await refreshMessages(reset: true)
        }
    }

    public func setFolder(_ folder: FfiFolderKind) {
        let changed = (quickView != .folder) || (activeFolder != folder)
        guard changed else { return }
        quickView = .folder
        activeFolder = folder
        Task {
            await refreshMessages(reset: true)
        }
    }

    public func setCategory(_ category: FfiMailCategory?) {
        guard activeCategory != category else { return }
        activeCategory = category
        Task {
            await refreshMessages(reset: true)
        }
    }

    public func setSearchQuery(_ query: String) {
        searchQuery = query
        searchDebounceTask?.cancel()
        searchDebounceTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 250_000_000)
            guard !Task.isCancelled, let self else { return }
            await self.refreshMessages(reset: true)
        }
    }

    // MARK: - Messages & Counts

    private func buildCurrentMessageFilter(limit: UInt32, offset: UInt32) -> FfiMessageFilter {
        let trimmedSearch = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let folderParam: FfiFolderKind? = quickView == .folder ? activeFolder : nil
        let unreadOnlyParam: Bool? = quickView == .unread ? true : nil
        let starredOnlyParam: Bool? = quickView == .starred ? true : nil

        return FfiMessageFilter(
            accountId: viewScope.queryAccountId,
            providers: viewScope.queryProviders,
            folder: folderParam,
            category: activeCategory,
            search: trimmedSearch.isEmpty ? nil : trimmedSearch,
            otpOnly: nil,
            unreadOnly: unreadOnlyParam,
            starredOnly: starredOnlyParam,
            limit: limit,
            offset: offset
        )
    }

    public func refreshMessages(reset: Bool = true) async {
        guard let client else { return }
        if !reset && (isLoadingMessages || isLoadingMoreMessages || !hasMoreMessages) {
            return
        }
        let offset: UInt32 = reset ? 0 : UInt32(messages.count)
        if reset {
            isLoadingMessages = true
        } else {
            isLoadingMoreMessages = true
        }
        defer {
            if reset {
                isLoadingMessages = false
            } else {
                isLoadingMoreMessages = false
            }
        }

        do {
            let filter = buildCurrentMessageFilter(limit: Self.pageSize, offset: offset)
            let page = try await client.listMessages(filter: filter)
            if reset {
                messages = page
            } else {
                var existingIds = Set(messages.map(\.id))
                var combined = messages
                for item in page where existingIds.insert(item.id).inserted {
                    combined.append(item)
                }
                messages = combined
            }
            hasMoreMessages = UInt32(page.count) >= Self.pageSize
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    public func loadMoreMessages() async {
        await refreshMessages(reset: false)
    }

    public func refreshFolderCounts() async {
        guard let client else { return }
        do {
            async let scoped = client.getFolderCounts(
                accountId: viewScope.queryAccountId,
                providers: viewScope.queryProviders
            )
            async let global = client.getFolderCounts(accountId: nil, providers: nil)
            let (scopedResult, globalResult) = try await (scoped, global)
            folderCounts = scopedResult
            globalFolderCounts = globalResult
        } catch {
            // Keep existing counts on transient failure.
        }
    }

    public func refreshAccounts() async {
        guard let client else { return }
        do {
            let list = try await client.listAccounts()
            accounts = list
            lastSyncAt = list.compactMap(\.lastSyncAt).max()
            var errs: [String: String] = [:]
            for account in list {
                if let err = account.lastError, !err.isEmpty {
                    errs[account.id] = err
                }
            }
            syncErrors = errs
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    public func refreshSettings() async {
        guard let client else { return }
        do {
            settings = try await client.getSettings()
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    // MARK: - Detail Loading & Read-State Synchronization

    public func selectMessage(
        _ messageId: String,
        loadRemoteImages: Bool? = nil,
        darkMode: Bool = false
    ) {
        manuallyMarkedUnreadIds.remove(messageId)
        selectedMessageId = messageId
        detailError = nil
        let shouldLoadImages = loadRemoteImages ?? (settings?.autoLoadRemoteImages ?? true)
        Task {
            await loadDetail(
                messageId: messageId,
                loadRemoteImages: shouldLoadImages,
                darkMode: darkMode
            )
        }
    }

    public func closeDetail() {
        selectedMessageId = nil
        selectedDetail = nil
        detailError = nil
    }

    public func loadDetail(
        messageId: String,
        loadRemoteImages: Bool,
        darkMode: Bool
    ) async {
        guard let client else { return }
        detailRequestSequence &+= 1
        let requestToken = detailRequestSequence
        let preserveUnread = manuallyMarkedUnreadIds.contains(messageId)

        isLoadingDetail = true
        detailError = nil
        defer {
            if detailRequestSequence == requestToken {
                isLoadingDetail = false
            }
        }

        do {
            let loaded = try await client.getMessageDetail(
                messageId: messageId,
                loadRemoteImages: loadRemoteImages,
                darkMode: darkMode,
                preserveUnread: preserveUnread
            )
            guard detailRequestSequence == requestToken else { return }
            selectedDetail = loaded
            applyReadStateLocally(messageId: messageId, isRead: loaded.summary.isReadLocal)
            await refreshFolderCounts()
            await refreshAccounts()
        } catch {
            guard detailRequestSequence == requestToken else { return }
            detailError = friendlyError(error)
        }
    }

    private func applyReadStateLocally(messageId: String, isRead: Bool) {
        if quickView == .unread && isRead {
            messages.removeAll { $0.id == messageId }
        } else if let idx = messages.firstIndex(where: { $0.id == messageId }) {
            messages[idx].isReadLocal = isRead
        }
        if var detail = selectedDetail, detail.summary.id == messageId {
            detail.summary.isReadLocal = isRead
            selectedDetail = detail
        }
    }

    public func toggleRead(messageId: String, isRead: Bool) async {
        guard let client else { return }
        if !isRead && selectedMessageId == messageId {
            manuallyMarkedUnreadIds.insert(messageId)
        } else if isRead {
            manuallyMarkedUnreadIds.remove(messageId)
        }
        applyReadStateLocally(messageId: messageId, isRead: isRead)

        do {
            try await client.markMessageRead(messageId: messageId, isRead: isRead)
            await refreshFolderCounts()
            await refreshAccounts()
        } catch {
            await refreshMessages(reset: true)
            await refreshFolderCounts()
            showToast(friendlyError(error), isError: true)
        }
    }

    public func toggleStar(messageId: String, isStarred: Bool) async {
        guard let client else { return }
        if quickView == .starred && !isStarred {
            messages.removeAll { $0.id == messageId }
        } else if let idx = messages.firstIndex(where: { $0.id == messageId }) {
            messages[idx].isStarred = isStarred
        }
        if var detail = selectedDetail, detail.summary.id == messageId {
            detail.summary.isStarred = isStarred
            selectedDetail = detail
        }

        do {
            try await client.markMessageStarred(messageId: messageId, isStarred: isStarred)
            await refreshFolderCounts()
            showToast(isStarred ? "已加星标（免受自动清理）" : "已取消星标")
        } catch {
            await refreshMessages(reset: true)
            await refreshFolderCounts()
            showToast(friendlyError(error), isError: true)
        }
    }

    public func markAllReadCurrentScope() async {
        guard let client else { return }
        do {
            let folderParam: FfiFolderKind? = quickView == .folder ? activeFolder : nil
            try await client.markAllRead(
                accountId: viewScope.queryAccountId,
                providers: viewScope.queryProviders,
                folder: folderParam
            )
            manuallyMarkedUnreadIds.removeAll()
            await refreshFolderCounts()
            await refreshAccounts()
            await refreshMessages(reset: true)
            showToast("已全部标记为已读")
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    public func deleteMessage(_ messageId: String) async {
        guard let client else { return }
        messages.removeAll { $0.id == messageId }
        if selectedMessageId == messageId {
            closeDetail()
        }
        do {
            let result = try await client.deleteMessage(messageId: messageId)
            await refreshFolderCounts()
            await refreshAccounts()
            switch result.mode {
            case .movedToTrash:
                showToast("已移至回收站")
            case .deletedPermanently:
                showToast("已彻底删除")
            }
        } catch {
            await refreshMessages(reset: true)
            await refreshFolderCounts()
            showToast(friendlyError(error), isError: true)
        }
    }

    public func restoreMessage(_ messageId: String) async {
        guard let client else { return }
        messages.removeAll { $0.id == messageId }
        if selectedMessageId == messageId {
            closeDetail()
        }
        do {
            let result = try await client.restoreMessage(messageId: messageId)
            await refreshFolderCounts()
            await refreshAccounts()
            showToast(formatRestoreMessageFeedback(result))
        } catch {
            await refreshMessages(reset: true)
            await refreshFolderCounts()
            showToast(friendlyError(error), isError: true)
        }
    }

    public func emptyTrashCurrentScope() async {
        guard let client, !isEmptyingTrash else { return }
        isEmptyingTrash = true
        defer { isEmptyingTrash = false }
        do {
            let result = try await client.emptyTrash(
                accountId: viewScope.queryAccountId,
                providers: viewScope.queryProviders
            )
            if selectedDetail?.summary.folder == .trash {
                closeDetail()
            }
            await refreshFolderCounts()
            await refreshAccounts()
            await refreshMessages(reset: true)
            showToast(formatEmptyTrashFeedback(result), isError: !result.failedAccounts.isEmpty)
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    public func sendMail(_ input: FfiSendMailInput) async throws -> FfiSendMailResult {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        let result = try await client.sendMail(input)
        await refreshFolderCounts()
        if quickView == .folder && activeFolder == .sent {
            await refreshMessages(reset: true)
        }
        showToast("邮件已发送")
        return result
    }

    // MARK: - Syncing & Notification Delivery

    private func deliverSyncNotifications(
        otps: [FfiNewOtpEvent],
        mails: [FfiNewMailEvent]
    ) {
        let currentSettings = settings
        for otp in otps {
            if currentSettings?.autoCopyOtp == true {
                copyToSystemPasteboard(otp.otpCode)
            }
            if currentSettings?.notifyOnOtp ?? true {
                onNewOtpDelivered?(otp)
            }
        }
        for mail in mails {
            onNewMailDelivered?(mail)
        }
    }

    public func syncCurrentScope(silent: Bool = false) async {
        guard let client else { return }
        let targetIds = Set(scopedAccounts.filter(\.enabled).map(\.id))
        isSyncing = true
        syncingAccountIds.formUnion(targetIds)
        defer {
            syncingAccountIds.subtract(targetIds)
            isSyncing = !syncingAccountIds.isEmpty
        }

        do {
            let outcome = try await client.syncFolderForScope(
                folder: effectiveSyncFolder,
                accountId: viewScope.queryAccountId,
                providers: viewScope.queryProviders
            )
            await refreshSettings()
            deliverSyncNotifications(otps: outcome.newOtps, mails: outcome.newMails)
            await refreshAccounts()
            await refreshFolderCounts()
            await refreshMessages(reset: true)

            if !silent {
                presentSyncFeedback(statuses: outcome.statuses)
            }
        } catch {
            if !silent {
                showToast(friendlyError(error), isError: true)
            }
        }
    }

    public func syncAllInbox(silent: Bool = false) async {
        guard let client else { return }
        let targetIds = Set(accounts.filter(\.enabled).map(\.id))
        isSyncing = true
        syncingAccountIds.formUnion(targetIds)
        defer {
            syncingAccountIds.subtract(targetIds)
            isSyncing = !syncingAccountIds.isEmpty
        }

        do {
            let outcome = try await client.syncAllInbox()
            await refreshSettings()
            deliverSyncNotifications(otps: outcome.newOtps, mails: outcome.newMails)
            await refreshAccounts()
            await refreshFolderCounts()
            await refreshMessages(reset: true)

            if !silent {
                presentSyncFeedback(statuses: outcome.statuses)
            }
        } catch {
            if !silent {
                showToast(friendlyError(error), isError: true)
            }
        }
    }

    public func syncAccount(_ accountId: String, folder: FfiFolderKind = .inbox) async {
        guard let client else { return }
        isSyncing = true
        syncingAccountIds.insert(accountId)
        defer {
            syncingAccountIds.remove(accountId)
            isSyncing = !syncingAccountIds.isEmpty
        }
        do {
            let outcome = try await client.syncAccountFolder(accountId: accountId, folder: folder)
            await refreshSettings()
            deliverSyncNotifications(otps: outcome.newOtps, mails: outcome.newMails)
            await refreshAccounts()
            await refreshFolderCounts()
            await refreshMessages(reset: true)
            if let error = outcome.status.error, !error.isEmpty {
                showToast("同步失败：\(error)", isError: true)
            } else if outcome.status.newCount > 0 {
                showToast("已同步 \(outcome.status.newCount) 封新邮件")
            } else {
                showToast("该邮箱已是最新")
            }
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    private func presentSyncFeedback(statuses: [FfiSyncStatusEvent]) {
        let failed = statuses.filter { ($0.error ?? "").isEmpty == false }.count
        let totalNew = statuses.reduce(0) { $0 + Int($1.newCount) }
        if statuses.isEmpty {
            showToast("暂无已启用的邮箱")
        } else if failed > 0 {
            showToast("同步完成，\(failed) 个邮箱失败", isError: true)
        } else if totalNew > 0 {
            showToast("已同步 \(totalNew) 封新邮件")
        } else {
            showToast("已是最新")
        }
    }

    // MARK: - Smart Notifications & Settings

    @discardableResult
    public func updateSettings(_ input: FfiUpdateSettingsInput) async -> Bool {
        guard let client else { return false }
        do {
            settings = try await client.updateSettings(input)
            return true
        } catch {
            showToast(friendlyError(error), isError: true)
            return false
        }
    }

    public func updateNotificationMode(_ mode: FfiNotificationMode) async {
        let ok = await updateSettings(
            .patch(
                notifyOnNewMail: mode != .otpOnly,
                notificationMode: mode
            )
        )
        if ok {
            showToast("通知模式已切换为「\(notificationModeLabel(mode))」")
        }
    }

    public func updateNotificationSenderRules(
        vipSenders: [String]? = nil,
        mutedSenders: [String]? = nil
    ) async -> Bool {
        await updateSettings(
            .patch(
                vipSenders: vipSenders.map(normalizeSenderRuleList),
                mutedSenders: mutedSenders.map(normalizeSenderRuleList)
            )
        )
    }

    public func toggleVipSender(_ fromEmail: String) async {
        let result = toggleVipSenderLists(
            fromEmail: fromEmail,
            vipSenders: settings?.vipSenders ?? [],
            mutedSenders: settings?.mutedSenders ?? []
        )
        guard !result.normalizedEmail.isEmpty else {
            showToast("无法识别该发件人邮箱地址", isError: true)
            return
        }
        let ok = await updateNotificationSenderRules(
            vipSenders: result.vipSenders,
            mutedSenders: result.mutedSenders
        )
        if ok {
            showToast(
                result.active
                    ? "已将 \(result.normalizedEmail) 设为重要发件人（始终弹窗）"
                    : "已取消 \(result.normalizedEmail) 的重要发件人标记"
            )
        }
    }

    public func toggleMutedSender(_ fromEmail: String) async {
        let result = toggleMutedSenderLists(
            fromEmail: fromEmail,
            vipSenders: settings?.vipSenders ?? [],
            mutedSenders: settings?.mutedSenders ?? []
        )
        guard !result.normalizedEmail.isEmpty else {
            showToast("无法识别该发件人邮箱地址", isError: true)
            return
        }
        let ok = await updateNotificationSenderRules(
            vipSenders: result.vipSenders,
            mutedSenders: result.mutedSenders
        )
        if ok {
            showToast(
                result.active
                    ? "已静音 \(result.normalizedEmail) 的通知（验证码仍放行）"
                    : "已恢复 \(result.normalizedEmail) 的新邮件通知"
            )
        }
    }

    // MARK: - Accounts CRUD & OAuth

    public func createAccount(_ input: FfiCreateAccountInput) async throws -> FfiAccountSummary {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        let created = try await client.createAccount(input)
        await refreshAccounts()
        await refreshFolderCounts()
        showToast("邮箱已添加")
        return created
    }

    public func updateAccount(_ input: FfiUpdateAccountInput) async throws -> FfiAccountSummary {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        let updated = try await client.updateAccount(input)
        await refreshAccounts()
        await refreshFolderCounts()
        showToast("邮箱配置已保存")
        return updated
    }

    public func deleteAccount(_ accountId: String) async throws {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        try await client.deleteAccount(accountId: accountId)
        if case .account(let activeId) = viewScope, activeId == accountId {
            viewScope = .all
        }
        if selectedDetail?.summary.accountId == accountId {
            closeDetail()
        }
        await refreshAccounts()
        await refreshFolderCounts()
        await refreshMessages(reset: true)
        showToast("已删除邮箱")
    }

    public func testConnection(_ input: FfiTestConnectionInput) async throws -> FfiTestConnectionResult {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        return try await client.testConnection(input)
    }

    public func beginOutlookOauth(
        clientId: String,
        tenant: String
    ) async throws -> FfiOutlookOAuthRequest {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        return try await client.beginOutlookOauth(clientId: clientId, tenant: tenant)
    }

    public func completeOutlookOauth(
        request: FfiOutlookOAuthRequest,
        callbackUrl: String,
        useProxy: Bool
    ) async throws -> FfiOAuthStartResult {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        return try await client.completeOutlookOauth(
            request: request,
            callbackUrl: callbackUrl,
            useProxy: useProxy
        )
    }

    // MARK: - Account Vault

    public func loadVaultEntries(accountId: String? = nil, search: String? = nil) async {
        guard let client else { return }
        isLoadingVault = true
        defer { isLoadingVault = false }
        let trimmed = search?.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            vaultEntries = try await client.listVaultEntries(
                accountId: accountId,
                search: (trimmed?.isEmpty == false) ? trimmed : nil
            )
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    public func createVaultEntry(_ input: FfiCreateVaultEntryInput) async throws -> FfiAccountVaultEntry {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        let created = try await client.createVaultEntry(input)
        await refreshAccounts()
        showToast("已保存到账号库")
        return created
    }

    public func updateVaultEntry(_ input: FfiUpdateVaultEntryInput) async throws -> FfiAccountVaultEntry {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        let updated = try await client.updateVaultEntry(input)
        showToast("账号记录已更新")
        return updated
    }

    public func deleteVaultEntry(_ entryId: String) async throws {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        try await client.deleteVaultEntry(entryId: entryId)
        vaultEntries.removeAll { $0.id == entryId }
        await refreshAccounts()
        showToast("已删除账号记录")
    }

    // MARK: - Files & Attachments Center

    public func loadAttachments(
        accountId: String? = nil,
        fileKind: FfiAttachmentFileKind? = nil,
        downloadedOnly: Bool = false,
        search: String? = nil
    ) async {
        guard let client else { return }
        isLoadingAttachments = true
        defer { isLoadingAttachments = false }
        let trimmed = search?.trimmingCharacters(in: .whitespacesAndNewlines)
        let filter = FfiAttachmentFilter(
            accountId: accountId,
            fileKind: fileKind,
            downloadedOnly: downloadedOnly ? true : nil,
            search: (trimmed?.isEmpty == false) ? trimmed : nil,
            limit: 100,
            offset: 0
        )
        do {
            async let list = client.listAttachments(filter: filter)
            async let stats = client.getAttachmentCacheStats(accountId: accountId)
            let (loadedList, loadedStats) = try await (list, stats)
            attachments = loadedList
            attachmentCacheStats = loadedStats
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    public func downloadAttachment(_ attachmentId: String) async -> FfiAttachmentSummary? {
        guard let client else { return nil }
        downloadingAttachmentIds.insert(attachmentId)
        defer { downloadingAttachmentIds.remove(attachmentId) }
        do {
            let destDir = try MailDockCoreClient.defaultAttachmentsDirectory()
            let updated = try await client.downloadAttachment(attachmentId: attachmentId, destDir: destDir)
            if let idx = attachments.firstIndex(where: { $0.id == attachmentId }) {
                attachments[idx] = updated
            }
            if var detail = selectedDetail,
               let idx = detail.attachments.firstIndex(where: { $0.id == attachmentId }) {
                detail.attachments[idx] = updated
                selectedDetail = detail
            }
            attachmentCacheStats = try await client.getAttachmentCacheStats(accountId: nil)
            showToast("附件下载完成")
            return updated
        } catch {
            showToast(friendlyError(error), isError: true)
            return nil
        }
    }

    public func deleteLocalAttachmentFile(_ attachmentId: String) async {
        guard let client else { return }
        do {
            let freed = try await client.deleteLocalAttachmentFile(attachmentId: attachmentId)
            if let idx = attachments.firstIndex(where: { $0.id == attachmentId }) {
                attachments[idx].localPath = nil
                attachments[idx].downloadedAt = nil
            }
            if var detail = selectedDetail,
               let idx = detail.attachments.firstIndex(where: { $0.id == attachmentId }) {
                detail.attachments[idx].localPath = nil
                detail.attachments[idx].downloadedAt = nil
                selectedDetail = detail
            }
            attachmentCacheStats = try await client.getAttachmentCacheStats(accountId: nil)
            showToast("已移除本地缓存（释放 \(formatByteSize(freed))）")
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    public func clearLocalAttachmentCache(accountId: String? = nil) async {
        guard let client else { return }
        do {
            let freed = try await client.clearLocalAttachmentCache(accountId: accountId)
            for idx in attachments.indices {
                if accountId == nil || attachments[idx].accountId == accountId {
                    attachments[idx].localPath = nil
                    attachments[idx].downloadedAt = nil
                }
            }
            attachmentCacheStats = try await client.getAttachmentCacheStats(accountId: accountId)
            showToast("已清理附件缓存（释放 \(formatByteSize(freed))）")
        } catch {
            showToast(friendlyError(error), isError: true)
        }
    }

    // MARK: - Encrypted Transfer & Safe URL

    public func exportEncryptedConfig(_ input: FfiExportConfigInput) async throws -> String {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        return try await client.exportEncryptedConfig(input)
    }

    public func encodeTransferQrChunks(
        sealedJson: String,
        maxChunkChars: UInt32 = 900
    ) async throws -> [String] {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        return try await client.encodeTransferQrChunks(
            sealedJson: sealedJson,
            maxChunkChars: maxChunkChars
        )
    }

    public func decodeTransferQrChunks(_ chunks: [String]) async throws -> String {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        return try await client.decodeTransferQrChunks(chunks: chunks)
    }

    public func importEncryptedConfig(
        sealedJson: String,
        passphrase: String,
        updateExisting: Bool
    ) async throws -> FfiImportReport {
        guard let client else {
            throw FfiError.MailDock(message: bootstrapError ?? "核心服务未初始化")
        }
        let report = try await client.importEncryptedConfig(
            sealedJson: sealedJson,
            passphrase: passphrase,
            updateExisting: updateExisting
        )
        await refreshSettings()
        await refreshAccounts()
        await refreshFolderCounts()
        await refreshMessages(reset: true)
        showToast("已导入：新增 \(report.added)，更新 \(report.updated)，跳过 \(report.skipped)")
        return report
    }

    public func parseHttpsUrlSafe(_ raw: String) async -> URL? {
        guard let client else { return nil }
        guard let safe = await client.parseHttpsUrlSafe(raw: raw) else { return nil }
        return URL(string: safe)
    }

    // MARK: - Toast Feedback

    public func showToast(_ message: String, isError: Bool = false) {
        toastDismissTask?.cancel()
        let feedback = ToastFeedback(message: message, isError: isError)
        toast = feedback
        toastDismissTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            guard !Task.isCancelled, let self, self.toast?.id == feedback.id else { return }
            self.toast = nil
        }
    }
}
