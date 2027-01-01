import Foundation
import SwiftUI
import WebKit

private func buildMailReaderHTML(sanitizedHTML: String, darkMode: Bool) -> String {
    let darkCSS = darkMode ? """
      :root { color-scheme: dark; }
      html, body {
        background-color: #171A20 !important;
        color: #E6E8EE !important;
      }
      a { color: #7AA7F8 !important; }
      blockquote {
        border-left: 3px solid #3A404E !important;
        color: #A9B1C0 !important;
      }
      table, td, th, div, p, span {
        border-color: #2B313D !important;
      }
    """ : """
      :root { color-scheme: light; }
      html, body {
        background-color: #FFFFFF !important;
        color: #18191C !important;
      }
      a { color: #225CC7 !important; }
      blockquote {
        border-left: 3px solid #D4D1C9 !important;
        color: #5D616B !important;
      }
    """

    return """
    <!doctype html>
    <html>
    <head>
      <meta charset="utf-8" />
      <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=3.0" />
      <style>
        html, body {
          margin: 0;
          padding: 12px 14px;
          font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Helvetica Neue", sans-serif;
          font-size: 15px;
          line-height: 1.62;
          word-wrap: break-word;
          overflow-wrap: anywhere;
        }
        img, video, table {
          max-width: 100% !important;
          height: auto !important;
        }
        pre, code {
          white-space: pre-wrap;
          word-break: break-word;
          font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
          font-size: 13px;
        }
        blockquote {
          margin: 8px 0;
          padding-left: 12px;
        }
        \(darkCSS)
      </style>
    </head>
    <body>\(sanitizedHTML)</body>
    </html>
    """
}

public final class MessageWebViewCoordinator: NSObject, WKNavigationDelegate {
    var lastLoadedKey: String = ""
    var allowRemoteImages: Bool = false
    var onOpenExternalURL: (URL) -> Void

    init(allowRemoteImages: Bool, onOpenExternalURL: @escaping (URL) -> Void) {
        self.allowRemoteImages = allowRemoteImages
        self.onOpenExternalURL = onOpenExternalURL
    }

    public func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        if navigationAction.navigationType == .linkActivated {
            if let url = navigationAction.request.url,
               let scheme = url.scheme?.lowercased(),
               scheme == "https" || scheme == "http" || scheme == "mailto" {
                onOpenExternalURL(url)
            }
            decisionHandler(.cancel)
            return
        }

        if let url = navigationAction.request.url {
            let scheme = url.scheme?.lowercased() ?? ""
            if scheme == "about" || scheme == "data" {
                decisionHandler(.allow)
                return
            }
            if !allowRemoteImages && (scheme == "http" || scheme == "https") {
                decisionHandler(.cancel)
                return
            }
        }
        decisionHandler(.allow)
    }
}

private func makeConfiguredWebView(coordinator: MessageWebViewCoordinator) -> WKWebView {
    let config = WKWebViewConfiguration()
    config.defaultWebpagePreferences.allowsContentJavaScript = false
    let webView = WKWebView(frame: .zero, configuration: config)
    webView.navigationDelegate = coordinator
    #if os(iOS)
    webView.isOpaque = false
    webView.backgroundColor = .clear
    webView.scrollView.backgroundColor = .clear
    #elseif os(macOS)
    webView.setValue(false, forKey: "drawsBackground")
    #endif
    return webView
}

private func updateMailWebView(
    _ webView: WKWebView,
    coordinator: MessageWebViewCoordinator,
    sanitizedHTML: String,
    allowRemoteImages: Bool,
    darkMode: Bool,
    onOpenExternalURL: @escaping (URL) -> Void
) {
    coordinator.allowRemoteImages = allowRemoteImages
    coordinator.onOpenExternalURL = onOpenExternalURL
    let renderKey = "\(darkMode ? 1 : 0)|\(allowRemoteImages ? 1 : 0)|\(sanitizedHTML.hashValue)|\(sanitizedHTML.count)"
    guard coordinator.lastLoadedKey != renderKey else { return }
    coordinator.lastLoadedKey = renderKey
    let wrapped = buildMailReaderHTML(sanitizedHTML: sanitizedHTML, darkMode: darkMode)
    webView.loadHTMLString(wrapped, baseURL: nil)
}

#if os(iOS)
public struct MessageBodyWebView: UIViewRepresentable {
    public let sanitizedHTML: String
    public let allowRemoteImages: Bool
    public let darkMode: Bool
    public let onOpenExternalURL: (URL) -> Void

    public init(
        sanitizedHTML: String,
        allowRemoteImages: Bool,
        darkMode: Bool,
        onOpenExternalURL: @escaping (URL) -> Void = { openExternalURL($0) }
    ) {
        self.sanitizedHTML = sanitizedHTML
        self.allowRemoteImages = allowRemoteImages
        self.darkMode = darkMode
        self.onOpenExternalURL = onOpenExternalURL
    }

    public func makeCoordinator() -> MessageWebViewCoordinator {
        MessageWebViewCoordinator(
            allowRemoteImages: allowRemoteImages,
            onOpenExternalURL: onOpenExternalURL
        )
    }

    public func makeUIView(context: Context) -> WKWebView {
        makeConfiguredWebView(coordinator: context.coordinator)
    }

    public func updateUIView(_ uiView: WKWebView, context: Context) {
        updateMailWebView(
            uiView,
            coordinator: context.coordinator,
            sanitizedHTML: sanitizedHTML,
            allowRemoteImages: allowRemoteImages,
            darkMode: darkMode,
            onOpenExternalURL: onOpenExternalURL
        )
    }
}
#elseif os(macOS)
public struct MessageBodyWebView: NSViewRepresentable {
    public let sanitizedHTML: String
    public let allowRemoteImages: Bool
    public let darkMode: Bool
    public let onOpenExternalURL: (URL) -> Void

    public init(
        sanitizedHTML: String,
        allowRemoteImages: Bool,
        darkMode: Bool,
        onOpenExternalURL: @escaping (URL) -> Void = { openExternalURL($0) }
    ) {
        self.sanitizedHTML = sanitizedHTML
        self.allowRemoteImages = allowRemoteImages
        self.darkMode = darkMode
        self.onOpenExternalURL = onOpenExternalURL
    }

    public func makeCoordinator() -> MessageWebViewCoordinator {
        MessageWebViewCoordinator(
            allowRemoteImages: allowRemoteImages,
            onOpenExternalURL: onOpenExternalURL
        )
    }

    public func makeNSView(context: Context) -> WKWebView {
        makeConfiguredWebView(coordinator: context.coordinator)
    }

    public func updateNSView(_ nsView: WKWebView, context: Context) {
        updateMailWebView(
            nsView,
            coordinator: context.coordinator,
            sanitizedHTML: sanitizedHTML,
            allowRemoteImages: allowRemoteImages,
            darkMode: darkMode,
            onOpenExternalURL: onOpenExternalURL
        )
    }
}
#endif
