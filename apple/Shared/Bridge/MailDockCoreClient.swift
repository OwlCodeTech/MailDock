import Foundation

/// Non-reentrant FIFO async mutex used by actors to serialize blocking FFI operations in strict order.
internal actor AsyncFIFOMutex {
    private var isLocked = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    func withLock<T>(_ operation: () async throws -> T) async rethrows -> T {
        await acquire()
        defer { release() }
        return try await operation()
    }

    private func acquire() async {
        if !isLocked {
            isLocked = true
            return
        }
        await withCheckedContinuation { continuation in
            waiters.append(continuation)
        }
    }

    private func release() {
        if !waiters.isEmpty {
            let next = waiters.removeFirst()
            next.resume()
        } else {
            isLocked = false
        }
    }
}

/// Serializes read-state mutations (`markMessageRead`, `markAllRead`) and message detail loads
/// (`getMessageDetail`) in strict FIFO order so an explicit "标为未读" toggle is never overwritten
/// by an in-flight detail fetch or HTML/image reload.
public actor MessageReadStateCoordinator {
    private let mutex = AsyncFIFOMutex()

    public init() {}

    public func markRead(
        messageId: String,
        isRead: Bool,
        writeRead: @escaping (String, Bool) async throws -> Void
    ) async throws {
        try await mutex.withLock {
            try await writeRead(messageId, isRead)
        }
    }

    public func markAllRead(
        writeAllRead: @escaping () async throws -> Void
    ) async throws {
        try await mutex.withLock {
            try await writeAllRead()
        }
    }

    public func openDetail(
        messageId: String,
        preserveUnread: Bool,
        fetchDetail: @escaping (String) async throws -> FfiMessageDetail,
        writeRead: @escaping (String, Bool) async throws -> Void
    ) async throws -> FfiMessageDetail {
        try await mutex.withLock {
            var loaded = try await fetchDetail(messageId)
            if preserveUnread {
                try await writeRead(messageId, false)
                loaded.summary.isReadLocal = false
            }
            return loaded
        }
    }
}

extension MailDockCore: @unchecked Sendable {}

/// Async Swift actor wrapping `MailDockCore` on a dedicated blocking I/O dispatch queue.
public actor MailDockCoreClient {
    public static let oauthRedirectUri = "maildock://oauth/callback"

    private let core: MailDockCore
    private let ioQueue = DispatchQueue(
        label: "com.maildock.core.io",
        qos: .userInitiated,
        attributes: .concurrent
    )
    private let readStateCoordinator = MessageReadStateCoordinator()
    private let syncMutex = AsyncFIFOMutex()

    public init(dbPath: String, vault: ForeignSecretVault) throws {
        self.core = try MailDockCore(dbPath: dbPath, vault: vault)
    }

    public static func defaultDatabasePath() throws -> String {
        let fm = FileManager.default
        let appSupport = try fm.url(
            for: .applicationSupportDirectory,
            in: .userDomainMask,
            appropriateFor: nil,
            create: true
        )
        let dir = appSupport.appendingPathComponent("MailDock", isDirectory: true)
        try fm.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("maildock.db").path
    }

    public static func defaultAttachmentsDirectory() throws -> String {
        let fm = FileManager.default
        let caches = try fm.url(
            for: .cachesDirectory,
            in: .userDomainMask,
            appropriateFor: nil,
            create: true
        )
        let dir = caches.appendingPathComponent("MailDock/Attachments", isDirectory: true)
        try fm.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.path
    }

    private func runBlocking<T>(_ work: @escaping (MailDockCore) throws -> T) async throws -> T {
        let coreRef = self.core
        return try await withCheckedThrowingContinuation { continuation in
            ioQueue.async {
                do {
                    continuation.resume(returning: try work(coreRef))
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    private func runBlockingNonThrowing<T>(_ work: @escaping (MailDockCore) -> T) async -> T {
        let coreRef = self.core
        return await withCheckedContinuation { continuation in
            ioQueue.async {
                continuation.resume(returning: work(coreRef))
            }
        }
    }

    // MARK: - Accounts & OAuth

    public func listAccounts() async throws -> [FfiAccountSummary] {
        try await runBlocking { try $0.listAccounts() }
    }

    public func createAccount(_ input: FfiCreateAccountInput) async throws -> FfiAccountSummary {
        try await runBlocking { try $0.createAccount(input: input) }
    }

    public func updateAccount(_ input: FfiUpdateAccountInput) async throws -> FfiAccountSummary {
        try await runBlocking { try $0.updateAccount(input: input) }
    }

    public func deleteAccount(accountId: String) async throws {
        try await runBlocking { try $0.deleteAccount(accountId: accountId) }
    }

    public func testConnection(_ input: FfiTestConnectionInput) async throws -> FfiTestConnectionResult {
        try await runBlocking { try $0.testConnection(input: input) }
    }

    public func beginOutlookOauth(
        clientId: String,
        tenant: String,
        redirectUri: String = MailDockCoreClient.oauthRedirectUri
    ) async throws -> FfiOutlookOAuthRequest {
        try await runBlocking {
            try $0.beginOutlookOauth(clientId: clientId, tenant: tenant, redirectUri: redirectUri)
        }
    }

    public func completeOutlookOauth(
        request: FfiOutlookOAuthRequest,
        callbackUrl: String,
        useProxy: Bool
    ) async throws -> FfiOAuthStartResult {
        try await runBlocking {
            try $0.completeOutlookOauth(request: request, callbackUrl: callbackUrl, useProxy: useProxy)
        }
    }

    // MARK: - Messages & Folders

    public func listMessages(filter: FfiMessageFilter) async throws -> [FfiMessageSummary] {
        try await runBlocking { try $0.listMessages(filter: filter) }
    }

    public func getMessageDetail(
        messageId: String,
        loadRemoteImages: Bool,
        darkMode: Bool,
        preserveUnread: Bool = false
    ) async throws -> FfiMessageDetail {
        try await readStateCoordinator.openDetail(
            messageId: messageId,
            preserveUnread: preserveUnread,
            fetchDetail: { id in
                try await self.runBlocking {
                    try $0.getMessageDetail(
                        messageId: id,
                        loadRemoteImages: loadRemoteImages,
                        darkMode: darkMode
                    )
                }
            },
            writeRead: { id, isRead in
                try await self.runBlocking {
                    try $0.markMessageRead(messageId: id, isRead: isRead)
                }
            }
        )
    }

    public func markMessageRead(messageId: String, isRead: Bool) async throws {
        try await readStateCoordinator.markRead(messageId: messageId, isRead: isRead) { id, read in
            try await self.runBlocking {
                try $0.markMessageRead(messageId: id, isRead: read)
            }
        }
    }

    public func markMessageStarred(messageId: String, isStarred: Bool) async throws {
        try await runBlocking {
            try $0.markMessageStarred(messageId: messageId, isStarred: isStarred)
        }
    }

    public func markAllRead(
        accountId: String? = nil,
        providers: [FfiProviderKind]? = nil,
        folder: FfiFolderKind? = nil
    ) async throws {
        try await readStateCoordinator.markAllRead {
            try await self.runBlocking {
                try $0.markAllRead(accountId: accountId, providers: providers, folder: folder)
            }
        }
    }

    public func sendMail(_ input: FfiSendMailInput) async throws -> FfiSendMailResult {
        try await runBlocking { try $0.sendMail(input: input) }
    }

    public func deleteMessage(messageId: String) async throws -> FfiDeleteMessageResult {
        try await runBlocking { try $0.deleteMessage(messageId: messageId) }
    }

    public func restoreMessage(messageId: String) async throws -> FfiRestoreMessageResult {
        try await runBlocking { try $0.restoreMessage(messageId: messageId) }
    }

    public func emptyTrash(
        accountId: String? = nil,
        providers: [FfiProviderKind]? = nil
    ) async throws -> FfiEmptyTrashResult {
        try await runBlocking {
            try $0.emptyTrash(accountId: accountId, providers: providers)
        }
    }

    public func getFolderCounts(
        accountId: String? = nil,
        providers: [FfiProviderKind]? = nil
    ) async throws -> FfiFolderCounts {
        try await runBlocking {
            try $0.getFolderCounts(accountId: accountId, providers: providers)
        }
    }

    // MARK: - Sync & Polling

    public func syncAccountFolder(
        accountId: String,
        folder: FfiFolderKind
    ) async throws -> FfiSyncOutcome {
        try await syncMutex.withLock {
            try await self.runBlocking {
                try $0.syncAccountFolder(accountId: accountId, folder: folder)
            }
        }
    }

    public func syncAllInbox() async throws -> FfiSyncBatchOutcome {
        try await syncMutex.withLock {
            try await self.runBlocking { try $0.syncAllInbox() }
        }
    }

    public func syncFolderForScope(
        folder: FfiFolderKind,
        accountId: String? = nil,
        providers: [FfiProviderKind]? = nil
    ) async throws -> FfiSyncBatchOutcome {
        try await syncMutex.withLock {
            try await self.runBlocking {
                try $0.syncFolderForScope(folder: folder, accountId: accountId, providers: providers)
            }
        }
    }

    public func nextJitteredPollDelayMs() async -> UInt64 {
        let raw = await runBlockingNonThrowing { $0.nextJitteredPollDelayMs() }
        return max(raw, 15_000)
    }

    // MARK: - Settings & Push Deduplication

    public func getSettings() async throws -> FfiAppSettingsView {
        try await runBlocking { try $0.getSettings() }
    }

    public func updateSettings(_ input: FfiUpdateSettingsInput) async throws -> FfiAppSettingsView {
        try await runBlocking { try $0.updateSettings(input: input) }
    }

    public func getOrCreatePushE2eeKey() async throws -> String {
        try await runBlocking { try $0.getOrCreatePushE2eeKey() }
    }

    public func regeneratePushE2eeKey() async throws -> String {
        try await runBlocking { try $0.regeneratePushE2eeKey() }
    }

    public func openAndDedupPushMessage(rawJson: String) async throws -> FfiPushOtpPayload? {
        try await runBlocking { try $0.openAndDedupPushMessage(rawJson: rawJson) }
    }

    public func tryMarkNotified(accountId: String, dedupKey: String) async throws -> Bool {
        try await runBlocking {
            try $0.tryMarkNotified(accountId: accountId, dedupKey: dedupKey)
        }
    }

    // MARK: - Account Vault

    public func listVaultEntries(
        accountId: String? = nil,
        search: String? = nil
    ) async throws -> [FfiAccountVaultEntry] {
        try await runBlocking {
            try $0.listVaultEntries(accountId: accountId, search: search)
        }
    }

    public func createVaultEntry(
        _ input: FfiCreateVaultEntryInput
    ) async throws -> FfiAccountVaultEntry {
        try await runBlocking { try $0.createVaultEntry(input: input) }
    }

    public func updateVaultEntry(
        _ input: FfiUpdateVaultEntryInput
    ) async throws -> FfiAccountVaultEntry {
        try await runBlocking { try $0.updateVaultEntry(input: input) }
    }

    public func deleteVaultEntry(entryId: String) async throws {
        try await runBlocking { try $0.deleteVaultEntry(entryId: entryId) }
    }

    // MARK: - Attachments / Files Center

    public func listAttachments(filter: FfiAttachmentFilter) async throws -> [FfiAttachmentSummary] {
        try await runBlocking { try $0.listAttachments(filter: filter) }
    }

    public func getAttachmentCacheStats(accountId: String? = nil) async throws -> FfiAttachmentCacheStats {
        try await runBlocking { try $0.getAttachmentCacheStats(accountId: accountId) }
    }

    public func downloadAttachment(
        attachmentId: String,
        destDir: String
    ) async throws -> FfiAttachmentSummary {
        try await runBlocking {
            try $0.downloadAttachment(attachmentId: attachmentId, destDir: destDir)
        }
    }

    public func deleteLocalAttachmentFile(attachmentId: String) async throws -> UInt64 {
        try await runBlocking { try $0.deleteLocalAttachmentFile(attachmentId: attachmentId) }
    }

    public func clearLocalAttachmentCache(accountId: String? = nil) async throws -> UInt64 {
        try await runBlocking { try $0.clearLocalAttachmentCache(accountId: accountId) }
    }

    // MARK: - Encrypted Transfer & URL Safety

    public func exportEncryptedConfig(_ input: FfiExportConfigInput) async throws -> String {
        try await runBlocking { try $0.exportEncryptedConfig(input: input) }
    }

    public func encodeTransferQrChunks(
        sealedJson: String,
        maxChunkChars: UInt32 = 900
    ) async throws -> [String] {
        try await runBlocking {
            try $0.encodeTransferQrChunks(sealedJson: sealedJson, maxChunkChars: maxChunkChars)
        }
    }

    public func decodeTransferQrChunks(chunks: [String]) async throws -> String {
        try await runBlocking { try $0.decodeTransferQrChunks(chunks: chunks) }
    }

    public func importEncryptedConfig(
        sealedJson: String,
        passphrase: String,
        updateExisting: Bool
    ) async throws -> FfiImportReport {
        try await runBlocking {
            try $0.importEncryptedConfig(
                sealedJson: sealedJson,
                passphrase: passphrase,
                updateExisting: updateExisting
            )
        }
    }

    public func parseHttpsUrlSafe(raw: String) async -> String? {
        await runBlockingNonThrowing { $0.parseHttpsUrlSafe(raw: raw) }
    }
}
