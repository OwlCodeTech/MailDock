import AppKit
import Foundation
import SwiftUI

// MARK: - Non-Activating Floating Panel

@MainActor
final class NonActivatingNotificationPanel: NSPanel {
    override var canBecomeKey: Bool { false }
    override var canBecomeMain: Bool { false }

    init(contentRect: NSRect) {
        super.init(
            contentRect: contentRect,
            styleMask: [.borderless, .nonactivatingPanel],
            backing: .buffered,
            defer: false
        )
        isFloatingPanel = true
        level = .floating
        isOpaque = false
        backgroundColor = .clear
        hasShadow = false
        hidesOnDeactivate = false
        isMovable = false
        isReleasedWhenClosed = false
        acceptsMouseMovedEvents = true
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .ignoresCycle]
    }
}

// MARK: - Floating Notification Model

enum MacFloatingNotificationItem: Identifiable, Equatable {
    case otp(FfiNewOtpEvent)
    case mail(FfiNewMailEvent)

    var id: String {
        switch self {
        case .otp(let event):
            return event.localMessageId
        case .mail(let event):
            return event.localMessageId
        }
    }

    var localMessageId: String { id }

    var isDemo: Bool {
        localMessageId.hasPrefix(MacFloatingNotificationController.demoMessageIdPrefix)
    }

    var ttlSeconds: TimeInterval {
        switch self {
        case .otp:
            return 15.0
        case .mail:
            return 10.0
        }
    }
}

// MARK: - Floating Notification Controller

@MainActor
final class MacFloatingNotificationController: ObservableObject {
    nonisolated static let demoMessageIdPrefix = "maildock-demo-"
    static let panelWidth: CGFloat = 380
    static let screenInset: CGFloat = 16
    static let maxStackedCards: Int = 3
    static let maxRecentOtps: Int = 5

    @Published private(set) var items: [MacFloatingNotificationItem] = []
    @Published private(set) var recentOtps: [FfiNewOtpEvent] = []

    private var panel: NonActivatingNotificationPanel?
    private var hostingView: NSHostingView<AnyView>?
    private var elapsedById: [String: TimeInterval] = [:]
    private var isHovering: Bool = false
    private var tickTask: Task<Void, Never>?
    private var measuredContentHeight: CGFloat = 132
    private var openMessageHandler: ((String) -> Void)?
    private weak var boundStore: MailDockStore?

    deinit {
        tickTask?.cancel()
    }

    func recordRecentOtp(_ event: FfiNewOtpEvent) {
        guard !event.localMessageId.hasPrefix(Self.demoMessageIdPrefix) else { return }
        recentOtps.removeAll { $0.localMessageId == event.localMessageId }
        recentOtps.insert(event, at: 0)
        if recentOtps.count > Self.maxRecentOtps {
            recentOtps = Array(recentOtps.prefix(Self.maxRecentOtps))
        }
    }

    @discardableResult
    func showOtp(
        _ event: FfiNewOtpEvent,
        store: MailDockStore,
        onOpenMessage: @escaping (String) -> Void
    ) -> Bool {
        recordRecentOtp(event)
        guard !MacTestEnvironment.isRunningTests else { return false }
        return enqueue(.otp(event), store: store, onOpenMessage: onOpenMessage)
    }

    @discardableResult
    func showMail(
        _ event: FfiNewMailEvent,
        store: MailDockStore,
        onOpenMessage: @escaping (String) -> Void
    ) -> Bool {
        guard !MacTestEnvironment.isRunningTests else { return false }
        return enqueue(.mail(event), store: store, onOpenMessage: onOpenMessage)
    }

    @discardableResult
    func showDemoNotification(
        store: MailDockStore,
        onOpenMessage: @escaping (String) -> Void
    ) -> Bool {
        guard !MacTestEnvironment.isRunningTests else { return false }
        let nowTs = Int64(Date().timeIntervalSince1970)
        let demoEvent = FfiNewOtpEvent(
            autoCopied: false,
            localMessageId: "\(Self.demoMessageIdPrefix)\(UUID().uuidString)",
            messageId: nil,
            uidValidity: 1,
            uid: UInt32(max(0, nowTs % 100_000)),
            accountId: "demo-account",
            accountLabel: "MailDock",
            accountColor: "#225CC7",
            fromName: "MailDock 安全提醒",
            subject: "这是一条右下角悬浮通知预览（鼠标悬停可暂停倒计时）",
            otpCode: "482910",
            dateTs: nowTs
        )
        return enqueue(.otp(demoEvent), store: store, onOpenMessage: onOpenMessage)
    }

    func dismiss(id: String) {
        elapsedById.removeValue(forKey: id)
        items.removeAll { $0.id == id }
        if items.isEmpty {
            hidePanel()
        } else {
            refreshPanelGeometry()
        }
    }

    func dismissAll() {
        elapsedById.removeAll()
        items.removeAll()
        hidePanel()
    }

    func setHovering(_ hovering: Bool) {
        isHovering = hovering
    }

    func updatePanelHeight(_ height: CGFloat) {
        guard height.isFinite, height > 24 else { return }
        let rounded = ceil(height)
        guard abs(rounded - measuredContentHeight) >= 1 else { return }
        measuredContentHeight = rounded
        if !items.isEmpty {
            refreshPanelGeometry(measureFromHostingView: false)
        }
    }

    func syncAppearance(for theme: FfiThemeMode?) {
        guard let panel else { return }
        switch theme ?? .system {
        case .system:
            panel.appearance = nil
        case .light:
            panel.appearance = NSAppearance(named: .aqua)
        case .dark:
            panel.appearance = NSAppearance(named: .darkAqua)
        }
    }

    func handleOpenCard(_ item: MacFloatingNotificationItem) {
        let messageId = item.localMessageId
        let isDemo = item.isDemo
        dismiss(id: item.id)

        NSApp.activate(ignoringOtherApps: true)
        if isDemo {
            boundStore?.showToast("测试悬浮通知已响应点击")
            return
        }
        openMessageHandler?(messageId)
    }

    // MARK: - Internal Queue & Panel Lifecycle

    private func enqueue(
        _ item: MacFloatingNotificationItem,
        store: MailDockStore,
        onOpenMessage: @escaping (String) -> Void
    ) -> Bool {
        guard let screen = NSScreen.main else { return false }

        boundStore = store
        openMessageHandler = onOpenMessage

        items.removeAll { $0.localMessageId == item.localMessageId }
        items.insert(item, at: 0)
        elapsedById[item.id] = 0

        while items.count > Self.maxStackedCards {
            let evicted = items.removeLast()
            elapsedById.removeValue(forKey: evicted.id)
        }

        ensurePanel(store: store, screen: screen)
        syncAppearance(for: store.settings?.theme)
        refreshPanelGeometry(using: screen)
        panel?.orderFrontRegardless()
        startTickLoopIfNeeded()
        return true
    }

    private func ensurePanel(store: MailDockStore, screen: NSScreen) {
        if let existingPanel = panel {
            if hostingView == nil {
                let root = makeRootView(store: store)
                let host = NSHostingView(rootView: root)
                host.wantsLayer = true
                host.layer?.backgroundColor = NSColor.clear.cgColor
                existingPanel.contentView = host
                hostingView = host
            }
            return
        }

        let initialRect = anchoredRect(forHeight: measuredContentHeight, on: screen)
        let newPanel = NonActivatingNotificationPanel(contentRect: initialRect)
        let host = NSHostingView(rootView: makeRootView(store: store))
        host.wantsLayer = true
        host.layer?.backgroundColor = NSColor.clear.cgColor
        host.frame = NSRect(origin: .zero, size: initialRect.size)
        host.autoresizingMask = [.width, .height]
        newPanel.contentView = host

        panel = newPanel
        hostingView = host
    }

    private func makeRootView(store: MailDockStore) -> AnyView {
        AnyView(
            MacFloatingNotificationStackView(
                controller: self,
                store: store
            )
        )
    }

    private func anchoredRect(forHeight rawHeight: CGFloat, on screen: NSScreen) -> NSRect {
        let visibleFrame = screen.visibleFrame
        let maxHeight = max(220, visibleFrame.height - Self.screenInset * 2)
        let clampedHeight = min(max(rawHeight, 96), maxHeight)
        let originX = visibleFrame.maxX - Self.panelWidth - Self.screenInset
        let originY = visibleFrame.minY + Self.screenInset
        return NSRect(
            x: originX,
            y: originY,
            width: Self.panelWidth,
            height: clampedHeight
        )
    }

    private func refreshPanelGeometry(
        using explicitScreen: NSScreen? = nil,
        measureFromHostingView: Bool = true
    ) {
        guard let panel, let screen = explicitScreen ?? NSScreen.main else { return }
        if measureFromHostingView, let hostingView {
            hostingView.layoutSubtreeIfNeeded()
            let fitted = hostingView.fittingSize.height
            if fitted.isFinite && fitted > 24 {
                measuredContentHeight = max(ceil(fitted), 96)
            }
        }
        let targetFrame = anchoredRect(forHeight: measuredContentHeight, on: screen)
        if panel.frame != targetFrame {
            panel.setFrame(targetFrame, display: true, animate: false)
        }
    }

    private func hidePanel() {
        tickTask?.cancel()
        tickTask = nil
        isHovering = false
        panel?.orderOut(nil)
    }

    private func startTickLoopIfNeeded() {
        guard tickTask == nil else { return }
        tickTask = Task { [weak self] in
            let tickIntervalSeconds: TimeInterval = 0.25
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 250_000_000)
                guard !Task.isCancelled, let self else { break }
                if self.items.isEmpty {
                    self.hidePanel()
                    break
                }

                let pointerInsidePanel = self.panel.map {
                    $0.isVisible && $0.frame.contains(NSEvent.mouseLocation)
                } ?? false
                if self.isHovering || pointerInsidePanel {
                    continue
                }

                var expiredIds: [String] = []
                for item in self.items {
                    let nextElapsed = (self.elapsedById[item.id] ?? 0) + tickIntervalSeconds
                    self.elapsedById[item.id] = nextElapsed
                    if nextElapsed >= item.ttlSeconds {
                        expiredIds.append(item.id)
                    }
                }
                for id in expiredIds {
                    self.dismiss(id: id)
                }
            }
        }
    }
}

// MARK: - Height Measurement Preference

private struct MacNotificationStackHeightKey: PreferenceKey {
    static var defaultValue: CGFloat = 0

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        let next = nextValue()
        if next > 0 {
            value = next
        }
    }
}

// MARK: - Floating Notification Stack UI

struct MacFloatingNotificationStackView: View {
    @ObservedObject var controller: MacFloatingNotificationController
    @ObservedObject var store: MailDockStore
    @Environment(\.colorScheme) private var colorScheme

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    var body: some View {
        VStack(spacing: 10) {
            ForEach(controller.items) { item in
                switch item {
                case .otp(let event):
                    MacOtpFloatingCard(
                        event: event,
                        palette: palette,
                        onCopy: {
                            copyToSystemPasteboard(event.otpCode)
                            store.showToast("已复制验证码 \(event.otpCode)")
                            controller.dismiss(id: item.id)
                        },
                        onClose: {
                            controller.dismiss(id: item.id)
                        },
                        onOpen: {
                            controller.handleOpenCard(item)
                        }
                    )
                case .mail(let event):
                    MacMailFloatingCard(
                        event: event,
                        palette: palette,
                        onMarkRead: {
                            controller.dismiss(id: item.id)
                            Task {
                                await store.toggleRead(messageId: event.localMessageId, isRead: true)
                            }
                        },
                        onMuteSender: {
                            controller.dismiss(id: item.id)
                            Task {
                                await store.toggleMutedSender(event.fromEmail)
                            }
                        },
                        onClose: {
                            controller.dismiss(id: item.id)
                        },
                        onOpen: {
                            controller.handleOpenCard(item)
                        }
                    )
                }
            }
        }
        .padding(10)
        .frame(width: MacFloatingNotificationController.panelWidth)
        .background {
            GeometryReader { proxy in
                Color.clear
                    .preference(key: MacNotificationStackHeightKey.self, value: proxy.size.height)
            }
        }
        .onPreferenceChange(MacNotificationStackHeightKey.self) { height in
            controller.updatePanelHeight(height)
        }
        .onHover { hovering in
            controller.setHovering(hovering)
        }
        .preferredColorScheme(MailDock_macOS.preferredColorScheme(for: store.settings?.theme))
        .animation(.easeOut(duration: 0.18), value: controller.items)
    }
}

// MARK: - OTP Card

private struct MacOtpFloatingCard: View {
    let event: FfiNewOtpEvent
    let palette: MailDockThemePalette
    let onCopy: () -> Void
    let onClose: () -> Void
    let onOpen: () -> Void

    @State private var isHovered: Bool = false

    private var senderTitle: String {
        let trimmed = event.fromName.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "验证码通知" : trimmed
    }

    private var subjectTitle: String {
        let trimmed = event.subject.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "(无主题)" : trimmed
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                MacFloatingCategoryPill(
                    title: "验证码",
                    systemImage: "key.fill",
                    tint: categoryTintColor(.otp)
                )

                Text(senderTitle)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if event.autoCopied {
                    Text("已自动复制")
                        .font(.caption2.weight(.medium))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(palette.accentSoft, in: Capsule())
                        .foregroundStyle(palette.accent)
                }

                Spacer(minLength: 4)

                Button(action: onClose) {
                    Image(systemName: "xmark")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 20, height: 20)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help("关闭通知")
            }

            Text(subjectTitle)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(1)

            HStack(spacing: 10) {
                Text(formatOtpDisplay(event.otpCode))
                    .font(.system(.title3, design: .monospaced).weight(.bold))
                    .foregroundStyle(.primary)
                    .tracking(1.5)
                    .lineLimit(1)

                Spacer(minLength: 6)

                Button(action: onCopy) {
                    Label("复制验证码", systemImage: "doc.on.doc")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(palette.accent, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                        .foregroundStyle(palette.onAccent)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(palette.accentSoft, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(palette.accentBorder, lineWidth: 0.75)
            }
        }
        .padding(13)
        .frame(maxWidth: .infinity, alignment: .leading)
        .mailDockGlass(cornerRadius: 14, tint: palette.accent)
        .overlay {
            if isHovered {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(palette.accentBorder, lineWidth: 1)
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .onTapGesture {
            onOpen()
        }
        .onHover { hovering in
            isHovered = hovering
        }
    }
}

// MARK: - Mail Card

private struct MacMailFloatingCard: View {
    let event: FfiNewMailEvent
    let palette: MailDockThemePalette
    let onMarkRead: () -> Void
    let onMuteSender: () -> Void
    let onClose: () -> Void
    let onOpen: () -> Void

    @State private var isHovered: Bool = false

    private var senderTitle: String {
        let trimmed = event.fromName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { return trimmed }
        let email = event.fromEmail.trimmingCharacters(in: .whitespacesAndNewlines)
        return email.isEmpty ? "未知发件人" : email
    }

    private var subjectTitle: String {
        let trimmed = event.subject.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "(无主题)" : trimmed
    }

    private var snippetText: String {
        event.snippet.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var pillMeta: (title: String, icon: String, tint: Color) {
        switch event.category {
        case .otp:
            return ("验证码", "key.fill", categoryTintColor(.otp))
        case .security:
            return ("安全", "shield.lefthalf.filled", categoryTintColor(.security))
        case .billing:
            return ("账单", "doc.text.fill", categoryTintColor(.billing))
        case .order:
            return ("订单", "shippingbox.fill", categoryTintColor(.order))
        case .promotion, .general:
            return ("新邮件", "envelope.fill", palette.accent)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                MacFloatingCategoryPill(
                    title: pillMeta.title,
                    systemImage: pillMeta.icon,
                    tint: pillMeta.tint
                )

                Text(senderTitle)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                Spacer(minLength: 4)

                Button(action: onClose) {
                    Image(systemName: "xmark")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 20, height: 20)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help("关闭通知")
            }

            Text(subjectTitle)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.primary)
                .lineLimit(1)

            if !snippetText.isEmpty {
                Text(snippetText)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Divider()
                .opacity(0.6)

            HStack(spacing: 8) {
                Spacer()

                Button(action: onMarkRead) {
                    Label("标为已读", systemImage: "envelope.open")
                        .font(.caption.weight(.medium))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                }
                .buttonStyle(.bordered)
                .controlSize(.small)

                if !event.fromEmail.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Button(action: onMuteSender) {
                        Label("静音发件人", systemImage: "bell.slash")
                            .font(.caption.weight(.medium))
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }
            }
        }
        .padding(13)
        .frame(maxWidth: .infinity, alignment: .leading)
        .mailDockGlass(cornerRadius: 14, tint: nil)
        .overlay {
            if isHovered {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(palette.accentBorder, lineWidth: 1)
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .onTapGesture {
            onOpen()
        }
        .onHover { hovering in
            isHovered = hovering
        }
    }
}

private struct MacFloatingCategoryPill: View {
    let title: String
    let systemImage: String
    let tint: Color

    var body: some View {
        HStack(spacing: 4) {
            Image(systemName: systemImage)
                .font(.system(size: 9, weight: .semibold))
            Text(title)
                .font(.caption2.weight(.semibold))
        }
        .padding(.horizontal, 7)
        .padding(.vertical, 3)
        .background(tint.opacity(0.16), in: Capsule())
        .foregroundStyle(tint)
        .fixedSize()
    }
}
