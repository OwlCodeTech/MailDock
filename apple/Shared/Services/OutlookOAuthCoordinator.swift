import AuthenticationServices
import Foundation
#if os(macOS)
import AppKit
#elseif os(iOS)
import UIKit
#endif

/// Cross-platform `ASWebAuthenticationSession` coordinator for Outlook OAuth2 PKCE (`maildock://oauth/callback`).
@MainActor
public final class OutlookOAuthCoordinator: NSObject, ASWebAuthenticationPresentationContextProviding {
    public static let callbackScheme = "maildock"

    private var activeSession: ASWebAuthenticationSession?

    nonisolated public override init() {
        super.init()
    }

    public func authenticate(authorizeURLString: String) async throws -> String {
        guard let url = URL(string: authorizeURLString) else {
            throw FfiError.MailDock(message: "无效的 Microsoft OAuth 授权链接")
        }

        return try await withCheckedThrowingContinuation { continuation in
            let session = ASWebAuthenticationSession(
                url: url,
                callbackURLScheme: Self.callbackScheme
            ) { [weak self] callbackURL, error in
                Task { @MainActor in
                    self?.activeSession = nil
                    if let error {
                        if let authError = error as? ASWebAuthenticationSessionError,
                           authError.code == .canceledLogin {
                            continuation.resume(throwing: FfiError.MailDock(message: "已取消 Microsoft 登录授权"))
                        } else {
                            continuation.resume(throwing: FfiError.MailDock(message: error.localizedDescription))
                        }
                        return
                    }
                    guard let callbackURL else {
                        continuation.resume(throwing: FfiError.MailDock(message: "未收到 OAuth 回调地址"))
                        return
                    }
                    continuation.resume(returning: callbackURL.absoluteString)
                }
            }
            session.presentationContextProvider = self
            session.prefersEphemeralWebBrowserSession = false
            self.activeSession = session
            if !session.start() {
                self.activeSession = nil
                continuation.resume(throwing: FfiError.MailDock(message: "无法启动系统认证浏览器"))
            }
        }
    }

    public func cancel() {
        activeSession?.cancel()
        activeSession = nil
    }

    public func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        #if os(macOS)
        return NSApplication.shared.keyWindow
            ?? NSApplication.shared.windows.first
            ?? ASPresentationAnchor()
        #elseif os(iOS)
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        if let keyWindow = scenes.flatMap(\.windows).first(where: \.isKeyWindow) {
            return keyWindow
        }
        if let firstScene = scenes.first {
            return ASPresentationAnchor(windowScene: firstScene)
        }
        return ASPresentationAnchor()
        #endif
    }
}
