import Foundation
import UserNotifications

/// Cross-platform `UNUserNotificationCenter` coordinator for iPhone & iPadOS (and optional fallback).
/// Handles category registration (`MAILDOCK_OTP`, `MAILDOCK_NEW_MAIL`), action clicks, and body taps.
public final class NotificationCoordinator: NSObject, UNUserNotificationCenterDelegate {
    public static let otpCategoryId = "MAILDOCK_OTP"
    public static let newMailCategoryId = "MAILDOCK_NEW_MAIL"

    public static let actionCopyOtp = "MAILDOCK_ACTION_COPY_OTP"
    public static let actionMarkRead = "MAILDOCK_ACTION_MARK_READ"
    public static let actionMuteSender = "MAILDOCK_ACTION_MUTE_SENDER"

    public static let userInfoMessageId = "messageId"
    public static let userInfoOtpCode = "otpCode"
    public static let userInfoFromEmail = "fromEmail"

    public var onOpenMessageId: ((String) -> Void)?
    public var onMarkMessageRead: ((String) -> Void)?
    public var onMuteSender: ((String) -> Void)?
    public var onOtpCopied: ((String) -> Void)?

    private var isConfigured = false

    public override init() {
        super.init()
    }

    private var canUseNotificationCenter: Bool {
        guard ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil else {
            return false
        }
        return Bundle.main.bundleURL.pathExtension == "app"
    }

    public func configure() {
        guard canUseNotificationCenter, !isConfigured else { return }
        isConfigured = true

        let center = UNUserNotificationCenter.current()
        center.delegate = self

        let copyOtpAction = UNNotificationAction(
            identifier: Self.actionCopyOtp,
            title: "复制验证码",
            options: []
        )
        let otpCategory = UNNotificationCategory(
            identifier: Self.otpCategoryId,
            actions: [copyOtpAction],
            intentIdentifiers: [],
            options: []
        )

        let markReadAction = UNNotificationAction(
            identifier: Self.actionMarkRead,
            title: "标为已读",
            options: []
        )
        let muteSenderAction = UNNotificationAction(
            identifier: Self.actionMuteSender,
            title: "静音此发件人",
            options: [.destructive]
        )
        let newMailCategory = UNNotificationCategory(
            identifier: Self.newMailCategoryId,
            actions: [markReadAction, muteSenderAction],
            intentIdentifiers: [],
            options: []
        )

        center.setNotificationCategories([otpCategory, newMailCategory])
    }

    @discardableResult
    public func requestAuthorization() async -> Bool {
        guard canUseNotificationCenter else { return false }
        configure()
        do {
            return try await UNUserNotificationCenter.current().requestAuthorization(
                options: [.alert, .sound, .badge]
            )
        } catch {
            return false
        }
    }

    public func postOtpNotification(_ event: FfiNewOtpEvent) {
        guard canUseNotificationCenter else { return }
        configure()

        let content = UNMutableNotificationContent()
        let formattedCode = formatOtpDisplay(event.otpCode)
        content.title = event.autoCopied
            ? "验证码 \(formattedCode)（已自动复制）"
            : "验证码 \(formattedCode)"
        let sender = event.fromName.trimmingCharacters(in: .whitespacesAndNewlines)
        let subject = event.subject.trimmingCharacters(in: .whitespacesAndNewlines)
        content.subtitle = sender.isEmpty ? event.accountLabel : "\(sender) · \(event.accountLabel)"
        content.body = subject.isEmpty ? "点击查看邮件详情" : subject
        content.sound = .default
        content.categoryIdentifier = Self.otpCategoryId
        content.userInfo = [
            Self.userInfoMessageId: event.localMessageId,
            Self.userInfoOtpCode: event.otpCode,
        ]

        let dedupId = "otp-\(event.accountId)-\(event.uidValidity)-\(event.uid)"
        let request = UNNotificationRequest(identifier: dedupId, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request, withCompletionHandler: nil)
    }

    public func postNewMailNotification(_ event: FfiNewMailEvent) {
        guard canUseNotificationCenter else { return }
        configure()

        let content = UNMutableNotificationContent()
        let sender = event.fromName.trimmingCharacters(in: .whitespacesAndNewlines)
        let senderDisplay = sender.isEmpty ? event.fromEmail : sender
        let subject = event.subject.trimmingCharacters(in: .whitespacesAndNewlines)
        let snippet = event.snippet.trimmingCharacters(in: .whitespacesAndNewlines)

        content.title = "\(senderDisplay) · \(event.accountLabel)"
        content.subtitle = subject.isEmpty ? "(无主题)" : subject
        content.body = snippet.isEmpty ? content.subtitle : snippet
        content.sound = .default
        content.categoryIdentifier = Self.newMailCategoryId
        content.userInfo = [
            Self.userInfoMessageId: event.localMessageId,
            Self.userInfoFromEmail: event.fromEmail,
        ]

        let dedupId = "mail-\(event.accountId)-\(event.uidValidity)-\(event.uid)"
        let request = UNNotificationRequest(identifier: dedupId, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request, withCompletionHandler: nil)
    }

    // MARK: - UNUserNotificationCenterDelegate

    public func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound, .list])
    }

    public func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let userInfo = response.notification.request.content.userInfo
        let messageId = userInfo[Self.userInfoMessageId] as? String
        let otpCode = userInfo[Self.userInfoOtpCode] as? String
        let fromEmail = userInfo[Self.userInfoFromEmail] as? String

        switch response.actionIdentifier {
        case Self.actionCopyOtp:
            if let otpCode, !otpCode.isEmpty {
                copyToSystemPasteboard(otpCode)
                DispatchQueue.main.async { [weak self] in
                    self?.onOtpCopied?(otpCode)
                }
            }
        case Self.actionMarkRead:
            if let messageId, !messageId.isEmpty {
                DispatchQueue.main.async { [weak self] in
                    self?.onMarkMessageRead?(messageId)
                }
            }
        case Self.actionMuteSender:
            if let fromEmail, !fromEmail.isEmpty {
                DispatchQueue.main.async { [weak self] in
                    self?.onMuteSender?(fromEmail)
                }
            }
        case UNNotificationDefaultActionIdentifier:
            if let messageId, !messageId.isEmpty {
                DispatchQueue.main.async { [weak self] in
                    self?.onOpenMessageId?(messageId)
                }
            }
        default:
            break
        }

        completionHandler()
    }
}
