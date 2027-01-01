import Foundation
import SwiftUI
#if os(macOS)
import AppKit
#elseif os(iOS)
import UIKit
#endif

public let otpFreshWindowSeconds: Int64 = 15 * 60

public let categoryFilterChoices: [FfiMailCategory?] = [
    nil,
    .otp,
    .security,
    .billing,
    .order,
    .promotion,
]

public let accountColorSwatches: [String] = [
    "#3B82F6",
    "#10B981",
    "#8B5CF6",
    "#F59E0B",
    "#EF4444",
    "#EC4899",
    "#06B6D4",
    "#6366F1",
]

public struct ProviderPresetInfo: Equatable {
    public let kind: FfiProviderKind
    public let displayName: String
    public let shortName: String
    public let imapHost: String
    public let imapPort: UInt16
    public let useTls: Bool
    public let authType: FfiAuthType
    public let defaultColorHex: String
    public let preferProxy: Bool
    public let setupHint: String
}

public func providerPresetInfo(_ kind: FfiProviderKind) -> ProviderPresetInfo {
    switch kind {
    case .gmail:
        return ProviderPresetInfo(
            kind: .gmail,
            displayName: "Gmail",
            shortName: "Gmail",
            imapHost: "imap.gmail.com",
            imapPort: 993,
            useTls: true,
            authType: .password,
            defaultColorHex: "#EF4444",
            preferProxy: true,
            setupHint: "请使用 Google 账号「应用专用密码」（16 位，可带空格，保存时会自动去除空格）。国内网络建议开启全局代理。"
        )
    case .qq:
        return ProviderPresetInfo(
            kind: .qq,
            displayName: "QQ 邮箱",
            shortName: "QQ",
            imapHost: "imap.qq.com",
            imapPort: 993,
            useTls: true,
            authType: .password,
            defaultColorHex: "#3B82F6",
            preferProxy: false,
            setupHint: "请在 QQ 邮箱网页端「设置 → 账号 → POP3/IMAP」开启 IMAP 服务，并填入 16 位授权码（非 QQ 登录密码）。"
        )
    case .netease163:
        return ProviderPresetInfo(
            kind: .netease163,
            displayName: "网易 163",
            shortName: "163",
            imapHost: "imap.163.com",
            imapPort: 993,
            useTls: true,
            authType: .password,
            defaultColorHex: "#10B981",
            preferProxy: false,
            setupHint: "请在 163 邮箱开启 IMAP 并填入客户端授权密码。MailDock 已内置 RFC 2971 IMAP ID 避免拦截。"
        )
    case .netease126:
        return ProviderPresetInfo(
            kind: .netease126,
            displayName: "网易 126",
            shortName: "126",
            imapHost: "imap.126.com",
            imapPort: 993,
            useTls: true,
            authType: .password,
            defaultColorHex: "#06B6D4",
            preferProxy: false,
            setupHint: "请在 126 邮箱开启 IMAP 并填入客户端授权密码。MailDock 已内置 RFC 2971 IMAP ID 避免拦截。"
        )
    case .outlook:
        return ProviderPresetInfo(
            kind: .outlook,
            displayName: "Outlook / Microsoft",
            shortName: "Outlook",
            imapHost: "outlook.office365.com",
            imapPort: 993,
            useTls: true,
            authType: .oAuth2,
            defaultColorHex: "#6366F1",
            preferProxy: true,
            setupHint: "Microsoft 个人/工作邮箱需使用 OAuth2 PKCE 授权登录。填入 Azure 应用 Client ID 后点击登录完成授权。"
        )
    case .custom:
        return ProviderPresetInfo(
            kind: .custom,
            displayName: "自定义 IMAP",
            shortName: "自定义",
            imapHost: "",
            imapPort: 993,
            useTls: true,
            authType: .password,
            defaultColorHex: "#8B5CF6",
            preferProxy: false,
            setupHint: "适用于企业邮、Fastmail、iCloud、自建邮局等标准 IMAP/SMTP 服务器，推荐使用 993 端口 TLS 加密。"
        )
    }
}

/// Canonical folder labels. `.trash` is ALWAYS displayed as `回收站`.
public func folderLabel(_ folder: FfiFolderKind) -> String {
    switch folder {
    case .inbox: return "收件箱"
    case .junk: return "垃圾邮件"
    case .sent: return "已发送"
    case .drafts: return "草稿箱"
    case .trash: return "回收站"
    }
}

public func folderSystemImage(_ folder: FfiFolderKind) -> String {
    switch folder {
    case .inbox: return "tray"
    case .junk: return "exclamationmark.octagon"
    case .sent: return "paperplane"
    case .drafts: return "doc.text"
    case .trash: return "trash"
    }
}

public func categoryLabel(_ category: FfiMailCategory?) -> String {
    guard let category else { return "全部" }
    switch category {
    case .otp: return "验证码"
    case .security: return "安全"
    case .billing: return "账单"
    case .order: return "订单"
    case .promotion: return "推广"
    case .general: return "普通"
    }
}

public func categoryTintColor(_ category: FfiMailCategory) -> Color {
    switch category {
    case .otp: return Color(mailDockHex: "#059669")
    case .security: return Color(mailDockHex: "#D97706")
    case .billing: return Color(mailDockHex: "#7C3AED")
    case .order: return Color(mailDockHex: "#0284C7")
    case .promotion: return Color(mailDockHex: "#64748B")
    case .general: return Color(mailDockHex: "#6B7280")
    }
}

public func attachmentKindLabel(_ kind: FfiAttachmentFileKind?) -> String {
    guard let kind else { return "全部" }
    switch kind {
    case .image: return "图片"
    case .document: return "文档"
    case .archive: return "压缩包"
    case .video: return "视频"
    case .audio: return "音频"
    case .other: return "其他"
    }
}

public func attachmentKindSystemImage(_ kind: FfiAttachmentFileKind) -> String {
    switch kind {
    case .image: return "photo"
    case .document: return "doc.text"
    case .archive: return "archivebox"
    case .video: return "film"
    case .audio: return "waveform"
    case .other: return "paperclip"
    }
}

public func vaultEntryKindLabel(_ kind: FfiVaultEntryKind) -> String {
    switch kind {
    case .credential: return "注册服务"
    case .note: return "备忘笔记"
    }
}

public func themeModeLabel(_ mode: FfiThemeMode) -> String {
    switch mode {
    case .system: return "跟随系统"
    case .light: return "浅色"
    case .dark: return "深色"
    }
}

/// Formats 6-digit or 8-digit OTP codes with a center space for visual scanability.
/// Always copy the raw `code` string to the pasteboard, never the spaced display string.
public func formatOtpDisplay(_ code: String) -> String {
    let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
    let isDigits = !trimmed.isEmpty && trimmed.unicodeScalars.allSatisfy { $0.value >= 48 && $0.value <= 57 }
    guard isDigits else { return trimmed }
    if trimmed.count == 6 {
        let idx = trimmed.index(trimmed.startIndex, offsetBy: 3)
        return "\(trimmed[..<idx]) \(trimmed[idx...])"
    }
    if trimmed.count == 8 {
        let idx = trimmed.index(trimmed.startIndex, offsetBy: 4)
        return "\(trimmed[..<idx]) \(trimmed[idx...])"
    }
    return trimmed
}

public func isOtpFresh(
    dateTs: Int64,
    nowSec: Int64 = Int64(Date().timeIntervalSince1970),
    windowSec: Int64 = otpFreshWindowSeconds
) -> Bool {
    guard dateTs > 0 else { return false }
    let age = nowSec - dateTs
    return age >= -60 && age <= windowSec
}

private let timeHMFormatter: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "HH:mm"
    return formatter
}()

private let dateMDFormatter: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "MM/dd"
    return formatter
}()

private let dateYMDFormatter: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "yyyy/MM/dd"
    return formatter
}()

private let fullDateTimeFormatter: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "yyyy-MM-dd HH:mm"
    return formatter
}()

public func formatRelativeTime(
    _ tsSec: Int64,
    now: Date = Date(),
    calendar: Calendar = .current
) -> String {
    guard tsSec > 0 else { return "" }
    let target = Date(timeIntervalSince1970: TimeInterval(tsSec))
    let diffSec = Int64(now.timeIntervalSince(target))
    if diffSec >= -60 && diffSec < 60 {
        return "刚刚"
    }
    if diffSec >= 60 && diffSec < 3600 {
        return "\(diffSec / 60)分钟前"
    }
    if calendar.isDate(target, inSameDayAs: now) {
        return "今天 \(timeHMFormatter.string(from: target))"
    }
    if let yesterday = calendar.date(byAdding: .day, value: -1, to: now),
       calendar.isDate(target, inSameDayAs: yesterday) {
        return "昨天"
    }
    let targetYear = calendar.component(.year, from: target)
    let nowYear = calendar.component(.year, from: now)
    if targetYear == nowYear {
        return dateMDFormatter.string(from: target)
    }
    return dateYMDFormatter.string(from: target)
}

public func formatFullDateTime(_ tsSec: Int64) -> String {
    guard tsSec > 0 else { return "未知时间" }
    let date = Date(timeIntervalSince1970: TimeInterval(tsSec))
    return fullDateTimeFormatter.string(from: date)
}

public func formatByteSize(_ bytes: UInt64) -> String {
    if bytes == 0 { return "0 B" }
    let units = ["B", "KB", "MB", "GB", "TB"]
    var value = Double(bytes)
    var index = 0
    while value >= 1024.0 && index < units.count - 1 {
        value /= 1024.0
        index += 1
    }
    if index == 0 {
        return "\(bytes) B"
    }
    if value >= 100.0 {
        return String(format: "%.0f %@", value, units[index])
    }
    return String(format: "%.1f %@", value, units[index])
}

public func normalizePasswordForProvider(_ provider: FfiProviderKind, raw: String) -> String {
    switch provider {
    case .gmail:
        return raw.filter { !$0.isWhitespace }
    default:
        return raw.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

public func formatRestoreMessageFeedback(_ result: FfiRestoreMessageResult) -> String {
    "已放回原处（\(folderLabel(result.restoredFolder))）"
}

public func formatEmptyTrashFeedback(_ result: FfiEmptyTrashResult) -> String {
    if let firstError = result.failedAccounts.first {
        return "已清空 \(result.deletedCount) 封，部分账号失败：\(firstError)"
    }
    if result.deletedCount > 0 {
        return "已清空回收站（共删除 \(result.deletedCount) 封邮件）"
    }
    return "回收站已是空的"
}

public func copyToSystemPasteboard(_ text: String) {
    #if os(macOS)
    let pasteboard = NSPasteboard.general
    pasteboard.clearContents()
    pasteboard.setString(text, forType: .string)
    #elseif os(iOS)
    UIPasteboard.general.string = text
    #endif
}

public func readFromSystemPasteboard() -> String? {
    #if os(macOS)
    return NSPasteboard.general.string(forType: .string)
    #elseif os(iOS)
    return UIPasteboard.general.string
    #else
    return nil
    #endif
}

public func openExternalURL(_ url: URL) {
    Task { @MainActor in
        #if os(macOS)
        NSWorkspace.shared.open(url)
        #elseif os(iOS)
        UIApplication.shared.open(url)
        #endif
    }
}
