import Foundation
import SwiftUI

// MARK: - UniFFI Model Conformances

extension FfiAccountSummary: Identifiable {}
extension FfiMessageSummary: Identifiable {}
extension FfiAccountVaultEntry: Identifiable {}
extension FfiAttachmentSummary: Identifiable {}

extension FfiFolderKind: CaseIterable, Identifiable {
    public static var allCases: [FfiFolderKind] {
        [.inbox, .junk, .sent, .drafts, .trash]
    }
    public var id: Self { self }
}

extension FfiMailCategory: CaseIterable, Identifiable {
    public static var allCases: [FfiMailCategory] {
        [.otp, .security, .billing, .order, .promotion, .general]
    }
    public var id: Self { self }
}

extension FfiNotificationMode: CaseIterable, Identifiable {
    public static var allCases: [FfiNotificationMode] {
        [.otpOnly, .smartImportant, .all]
    }
    public var id: Self { self }
}

extension FfiProviderKind: CaseIterable, Identifiable {
    public static var allCases: [FfiProviderKind] {
        [.gmail, .qq, .netease163, .netease126, .outlook, .custom]
    }
    public var id: Self { self }
}

extension FfiProxyProtocol: CaseIterable, Identifiable {
    public static var allCases: [FfiProxyProtocol] {
        [.http, .socks5]
    }
    public var id: Self { self }
}

extension FfiThemeMode: CaseIterable, Identifiable {
    public static var allCases: [FfiThemeMode] {
        [.system, .light, .dark]
    }
    public var id: Self { self }
}

extension FfiVaultEntryKind: CaseIterable, Identifiable {
    public static var allCases: [FfiVaultEntryKind] {
        [.credential, .note]
    }
    public var id: Self { self }
}

extension FfiAttachmentFileKind: CaseIterable, Identifiable {
    public static var allCases: [FfiAttachmentFileKind] {
        [.image, .document, .archive, .video, .audio, .other]
    }
    public var id: Self { self }
}

extension FfiFolderCounts {
    public static let empty = FfiFolderCounts(
        inbox: 0,
        inboxUnread: 0,
        junk: 0,
        junkUnread: 0,
        sent: 0,
        drafts: 0,
        trash: 0,
        trashUnread: 0,
        allUnread: 0,
        starred: 0
    )

    public func count(for folder: FfiFolderKind) -> UInt32 {
        switch folder {
        case .inbox: return inbox
        case .junk: return junk
        case .sent: return sent
        case .drafts: return drafts
        case .trash: return trash
        }
    }

    public func unreadCount(for folder: FfiFolderKind) -> UInt32 {
        switch folder {
        case .inbox: return inboxUnread
        case .junk: return junkUnread
        case .sent, .drafts: return 0
        case .trash: return trashUnread
        }
    }
}

// MARK: - Provider Groups & Scopes

public enum ProviderGroupId: String, CaseIterable, Identifiable, Hashable {
    case gmail
    case qq
    case netease
    case outlook
    case custom

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .gmail: return "Gmail"
        case .qq: return "QQ 邮箱"
        case .netease: return "网易邮箱"
        case .outlook: return "Outlook"
        case .custom: return "自定义 IMAP"
        }
    }

    public var glyph: String {
        switch self {
        case .gmail: return "G"
        case .qq: return "Q"
        case .netease: return "163"
        case .outlook: return "O"
        case .custom: return "IMAP"
        }
    }

    public var tint: Color {
        switch self {
        case .gmail: return Color(mailDockHex: "#EF4444")
        case .qq: return Color(mailDockHex: "#3B82F6")
        case .netease: return Color(mailDockHex: "#10B981")
        case .outlook: return Color(mailDockHex: "#6366F1")
        case .custom: return Color(mailDockHex: "#8B5CF6")
        }
    }

    public var providers: [FfiProviderKind] {
        switch self {
        case .gmail: return [.gmail]
        case .qq: return [.qq]
        case .netease: return [.netease163, .netease126]
        case .outlook: return [.outlook]
        case .custom: return [.custom]
        }
    }

    public var defaultPreset: FfiProviderKind {
        switch self {
        case .gmail: return .gmail
        case .qq: return .qq
        case .netease: return .netease163
        case .outlook: return .outlook
        case .custom: return .custom
        }
    }

    public func contains(_ provider: FfiProviderKind) -> Bool {
        providers.contains(provider)
    }

    public static func from(provider: FfiProviderKind) -> ProviderGroupId {
        switch provider {
        case .gmail: return .gmail
        case .qq: return .qq
        case .netease163, .netease126: return .netease
        case .outlook: return .outlook
        case .custom: return .custom
        }
    }
}

public enum ViewScope: Hashable, Equatable {
    case all
    case provider(ProviderGroupId)
    case account(String)

    public var queryAccountId: String? {
        if case .account(let id) = self { return id }
        return nil
    }

    public var queryProviders: [FfiProviderKind]? {
        if case .provider(let group) = self { return group.providers }
        return nil
    }

    public func matchesAccount(_ account: FfiAccountSummary) -> Bool {
        switch self {
        case .all:
            return true
        case .provider(let group):
            return group.contains(account.provider)
        case .account(let id):
            return account.id == id
        }
    }

    public func displayTitle(accounts: [FfiAccountSummary]) -> String {
        switch self {
        case .all:
            return "全部邮箱"
        case .provider(let group):
            return group.label
        case .account(let id):
            return accounts.first(where: { $0.id == id })?.label ?? "邮箱"
        }
    }
}

public enum QuickViewMode: String, CaseIterable, Identifiable, Hashable {
    case folder
    case unread
    case starred

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .folder: return "文件夹"
        case .unread: return "未读"
        case .starred: return "星标"
        }
    }

    public var systemImage: String {
        switch self {
        case .folder: return "tray"
        case .unread: return "envelope.badge"
        case .starred: return "star"
        }
    }
}

public enum WorkspaceMode: String, CaseIterable, Identifiable, Hashable {
    case mail
    case vault
    case files

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .mail: return "邮件"
        case .vault: return "账号库"
        case .files: return "文件中心"
        }
    }

    public var systemImage: String {
        switch self {
        case .mail: return "tray.full"
        case .vault: return "key.fill"
        case .files: return "folder"
        }
    }
}

public enum ComposeMode: Identifiable, Equatable {
    case new
    case reply(FfiMessageDetail)
    case replyAll(FfiMessageDetail)
    case forward(FfiMessageDetail)

    public var id: String {
        switch self {
        case .new: return "new"
        case .reply(let d): return "reply:\(d.summary.id)"
        case .replyAll(let d): return "replyAll:\(d.summary.id)"
        case .forward(let d): return "forward:\(d.summary.id)"
        }
    }

    public var title: String {
        switch self {
        case .new: return "写邮件"
        case .reply: return "回复"
        case .replyAll: return "回复全部"
        case .forward: return "转发"
        }
    }
}

public struct DraftOutgoingAttachment: Identifiable, Hashable {
    public let id: UUID
    public let filename: String
    public let mimeType: String?
    public let filePath: String
    public let sizeBytes: UInt64

    public init(
        id: UUID = UUID(),
        filename: String,
        mimeType: String?,
        filePath: String,
        sizeBytes: UInt64
    ) {
        self.id = id
        self.filename = filename
        self.mimeType = mimeType
        self.filePath = filePath
        self.sizeBytes = sizeBytes
    }
}

public struct ToastFeedback: Identifiable, Equatable {
    public let id: UUID
    public let message: String
    public let isError: Bool

    public init(id: UUID = UUID(), message: String, isError: Bool = false) {
        self.id = id
        self.message = message
        self.isError = isError
    }
}

// MARK: - Settings Patch Helpers

/// Returns an `FfiUpdateSettingsInput` with all fields set to `nil` (no-op patch).
public func emptyUpdateSettingsInput() -> FfiUpdateSettingsInput {
    FfiUpdateSettingsInput(
        proxyEnabled: nil,
        proxyProtocol: nil,
        proxyHost: nil,
        proxyPort: nil,
        proxyUsername: nil,
        proxyPassword: nil,
        pollIntervalSec: nil,
        maxMessagesPerAccount: nil,
        theme: nil,
        accentColor: nil,
        notifyOnOtp: nil,
        notifyOnNewMail: nil,
        notificationMode: nil,
        vipSenders: nil,
        mutedSenders: nil,
        autoCopyOtp: nil,
        autoLoadRemoteImages: nil,
        launchOnStartup: nil,
        startMinimized: nil,
        closeToTray: nil,
        outlookDefaultClientId: nil,
        pushRelayEnabled: nil,
        pushRelayMode: nil,
        pushRelayUrl: nil,
        pushRelayToken: nil,
        pushDeviceToken: nil,
        pushE2eeEnabled: nil,
        pushE2eeKeyB64: nil,
        aliasDomains: nil
    )
}

extension FfiUpdateSettingsInput {
    public static func patch(
        proxyEnabled: Bool? = nil,
        proxyProtocol: FfiProxyProtocol? = nil,
        proxyHost: String? = nil,
        proxyPort: UInt16? = nil,
        proxyUsername: String? = nil,
        proxyPassword: String? = nil,
        pollIntervalSec: UInt64? = nil,
        maxMessagesPerAccount: UInt32? = nil,
        theme: FfiThemeMode? = nil,
        accentColor: String? = nil,
        notifyOnOtp: Bool? = nil,
        notifyOnNewMail: Bool? = nil,
        notificationMode: FfiNotificationMode? = nil,
        vipSenders: [String]? = nil,
        mutedSenders: [String]? = nil,
        autoCopyOtp: Bool? = nil,
        autoLoadRemoteImages: Bool? = nil,
        launchOnStartup: Bool? = nil,
        startMinimized: Bool? = nil,
        closeToTray: Bool? = nil,
        outlookDefaultClientId: String? = nil,
        pushRelayEnabled: Bool? = nil,
        pushRelayMode: FfiPushRelayMode? = nil,
        pushRelayUrl: String? = nil,
        pushRelayToken: String? = nil,
        pushDeviceToken: String? = nil,
        pushE2eeEnabled: Bool? = nil,
        pushE2eeKeyB64: String? = nil,
        aliasDomains: [String]? = nil
    ) -> FfiUpdateSettingsInput {
        FfiUpdateSettingsInput(
            proxyEnabled: proxyEnabled,
            proxyProtocol: proxyProtocol,
            proxyHost: proxyHost,
            proxyPort: proxyPort,
            proxyUsername: proxyUsername,
            proxyPassword: proxyPassword,
            pollIntervalSec: pollIntervalSec,
            maxMessagesPerAccount: maxMessagesPerAccount,
            theme: theme,
            accentColor: accentColor,
            notifyOnOtp: notifyOnOtp,
            notifyOnNewMail: notifyOnNewMail,
            notificationMode: notificationMode,
            vipSenders: vipSenders,
            mutedSenders: mutedSenders,
            autoCopyOtp: autoCopyOtp,
            autoLoadRemoteImages: autoLoadRemoteImages,
            launchOnStartup: launchOnStartup,
            startMinimized: startMinimized,
            closeToTray: closeToTray,
            outlookDefaultClientId: outlookDefaultClientId,
            pushRelayEnabled: pushRelayEnabled,
            pushRelayMode: pushRelayMode,
            pushRelayUrl: pushRelayUrl,
            pushRelayToken: pushRelayToken,
            pushDeviceToken: pushDeviceToken,
            pushE2eeEnabled: pushE2eeEnabled,
            pushE2eeKeyB64: pushE2eeKeyB64,
            aliasDomains: aliasDomains
        )
    }
}

/// Extracts a human-readable error message from UniFFI `FfiError` or generic Swift `Error`.
public func friendlyError(_ error: Error) -> String {
    if let ffiError = error as? FfiError {
        switch ffiError {
        case .MailDock(let message):
            return message.isEmpty ? "操作失败" : message
        case .Vault(let message):
            return message.isEmpty ? "密钥库访问失败" : "密钥库错误：\(message)"
        }
    }
    let message = error.localizedDescription.trimmingCharacters(in: .whitespacesAndNewlines)
    return message.isEmpty ? "发生未知错误" : message
}
