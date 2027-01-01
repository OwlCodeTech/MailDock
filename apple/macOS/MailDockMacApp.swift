import AppKit
import Foundation
import SwiftUI

// MARK: - Test-Host Environment Guard

enum MacTestEnvironment {
    static var isRunningTests: Bool {
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
    }
}

// MARK: - Command Bus for Native Menu Bar & Cross-Scene Routing

enum MacAppCommand: Equatable {
    case compose
    case reply
    case replyAll
    case forward
    case focusSearch
    case refreshSync
    case copyCurrentOtp
    case openSettings
    case closeDetail
    case switchWorkspace(WorkspaceMode)
    case openMessage(String)
}

struct MacCommandEnvelope: Identifiable, Equatable {
    let id = UUID()
    let command: MacAppCommand
}

@MainActor
final class MacCommandBus: ObservableObject {
    @Published var pendingCommand: MacCommandEnvelope? = nil
    @Published var isModalPresented: Bool = false
    @Published var isListDialogPresented: Bool = false
    @Published var isSearchFieldFocused: Bool = false

    private var openMainWindowAction: (() -> Void)?

    func registerOpenMainWindow(_ action: @escaping () -> Void) {
        openMainWindowAction = action
    }

    func send(_ command: MacAppCommand) {
        pendingCommand = MacCommandEnvelope(command: command)
    }

    func consume(_ id: UUID) {
        if pendingCommand?.id == id {
            pendingCommand = nil
        }
    }

    func bringMainWindowToFront() {
        NSApp.activate(ignoringOtherApps: true)
        if let existing = Self.findMainWindow() {
            if existing.isMiniaturized {
                existing.deminiaturize(nil)
            }
            existing.makeKeyAndOrderFront(nil)
        } else {
            openMainWindowAction?()
        }
    }

    private static func findMainWindow() -> NSWindow? {
        NSApp.windows.first { window in
            !(window is NSPanel)
                && window.canBecomeMain
                && window.level == .normal
        }
    }
}

// MARK: - NSApplicationDelegate

final class MacAppDelegate: NSObject, NSApplicationDelegate {
    let notificationCoordinator = NotificationCoordinator()
    var keepRunningAfterLastWindowClosed: Bool = true
    var onReopenMainWindow: (@MainActor () -> Void)?

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        if MacTestEnvironment.isRunningTests {
            return false
        }
        return !keepRunningAfterLastWindowClosed
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        if MacTestEnvironment.isRunningTests {
            return true
        }
        Task { @MainActor in
            if let handler = self.onReopenMainWindow {
                handler()
            } else {
                NSApp.activate(ignoringOtherApps: true)
                if let window = sender.windows.first(where: { !($0 is NSPanel) && $0.canBecomeMain }) {
                    if window.isMiniaturized {
                        window.deminiaturize(nil)
                    }
                    window.makeKeyAndOrderFront(nil)
                }
            }
        }
        return true
    }
}

// MARK: - App Entry Point

@main
struct MailDockMacApp: App {
    @NSApplicationDelegateAdaptor(MacAppDelegate.self) private var appDelegate
    @StateObject private var store = MailDockStore.live()
    @StateObject private var commandBus = MacCommandBus()
    @StateObject private var floatingController = MacFloatingNotificationController()
    @State private var didBootstrapRuntime: Bool = false

    private var currentSelectedOtp: String? {
        if let detailOtp = store.selectedDetail?.summary.otpCode, !detailOtp.isEmpty {
            return detailOtp
        }
        if let selectedId = store.selectedMessageId,
           let summaryOtp = store.messages.first(where: { $0.id == selectedId })?.otpCode,
           !summaryOtp.isEmpty {
            return summaryOtp
        }
        return nil
    }

    var body: some Scene {
        WindowGroup("MailDock", id: "main") {
            MacMainView(
                store: store,
                commandBus: commandBus,
                floatingController: floatingController
            )
            .frame(minWidth: 960, minHeight: 620)
            .preferredColorScheme(preferredColorScheme(for: store.settings?.theme))
            .task {
                await bootstrapRuntimeIfNeeded()
            }
            .onChange(of: store.settings?.closeToTray) { _, nextCloseToTray in
                appDelegate.keepRunningAfterLastWindowClosed = nextCloseToTray ?? true
            }
            .onChange(of: store.settings?.theme) { _, nextTheme in
                floatingController.syncAppearance(for: nextTheme)
            }
        }
        .defaultSize(width: 1240, height: 780)
        .commands {
            CommandGroup(replacing: .newItem) {
                Button("写邮件") {
                    commandBus.bringMainWindowToFront()
                    commandBus.send(.compose)
                }
                .keyboardShortcut("n", modifiers: .command)
            }

            CommandGroup(replacing: .appSettings) {
                Button("设置…") {
                    commandBus.bringMainWindowToFront()
                    commandBus.send(.openSettings)
                }
                .keyboardShortcut(",", modifiers: .command)
            }

            CommandMenu("邮件") {
                Button("回复") {
                    commandBus.send(.reply)
                }
                .keyboardShortcut("r", modifiers: .command)
                .disabled(store.selectedDetail == nil)

                Button("回复全部") {
                    commandBus.send(.replyAll)
                }
                .keyboardShortcut("r", modifiers: [.command, .shift])
                .disabled(store.selectedDetail == nil)

                Button("转发") {
                    commandBus.send(.forward)
                }
                .keyboardShortcut("f", modifiers: [.command, .shift])
                .disabled(store.selectedDetail == nil)

                Divider()

                Button("复制当前邮件验证码") {
                    commandBus.send(.copyCurrentOtp)
                }
                .keyboardShortcut("c", modifiers: [.command, .shift])
                .disabled(currentSelectedOtp == nil)

                Divider()

                Button("聚焦搜索框") {
                    commandBus.bringMainWindowToFront()
                    commandBus.send(.focusSearch)
                }
                .keyboardShortcut("k", modifiers: .command)

                Button("立即刷新同步") {
                    commandBus.send(.refreshSync)
                }
                .keyboardShortcut("r", modifiers: [.command, .option])
                .disabled(!store.hasEnabledAccounts)

                Divider()

                Button("关闭阅读栏") {
                    commandBus.send(.closeDetail)
                }
                .keyboardShortcut(.escape, modifiers: [])
                .disabled(
                    store.selectedMessageId == nil
                        || commandBus.isModalPresented
                        || commandBus.isListDialogPresented
                        || commandBus.isSearchFieldFocused
                )
            }

            CommandMenu("工作区") {
                Button("邮件") {
                    commandBus.send(.switchWorkspace(.mail))
                }
                .keyboardShortcut("1", modifiers: .command)

                Button("账号库") {
                    commandBus.send(.switchWorkspace(.vault))
                }
                .keyboardShortcut("2", modifiers: .command)

                Button("文件中心") {
                    commandBus.send(.switchWorkspace(.files))
                }
                .keyboardShortcut("3", modifiers: .command)
            }
        }

        MenuBarExtra {
            MacMenuBarExtraView(
                store: store,
                commandBus: commandBus,
                floatingController: floatingController
            )
            .preferredColorScheme(preferredColorScheme(for: store.settings?.theme))
        } label: {
            HStack(spacing: 4) {
                Image(
                    systemName: store.globalFolderCounts.allUnread > 0
                        ? "envelope.badge.fill"
                        : "envelope"
                )
                if store.globalFolderCounts.allUnread > 0 {
                    Text(
                        store.globalFolderCounts.allUnread > 99
                            ? "99+"
                            : "\(store.globalFolderCounts.allUnread)"
                    )
                    .monospacedDigit()
                }
            }
        }
        .menuBarExtraStyle(.window)
    }

    @MainActor
    private func bootstrapRuntimeIfNeeded() async {
        guard !MacTestEnvironment.isRunningTests else { return }
        guard !didBootstrapRuntime else { return }
        didBootstrapRuntime = true

        let busRef = commandBus
        appDelegate.onReopenMainWindow = { [weak busRef] in
            busRef?.bringMainWindowToFront()
        }

        wireSingleSurfaceNotifications()

        await store.loadInitial()
        appDelegate.keepRunningAfterLastWindowClosed = store.settings?.closeToTray ?? true
        floatingController.syncAppearance(for: store.settings?.theme)
        store.startAutoSyncLoop()
    }

    @MainActor
    private func wireSingleSurfaceNotifications() {
        let storeRef = store
        let floatingRef = floatingController
        let busRef = commandBus
        let delegateRef = appDelegate
        let coordinator = delegateRef.notificationCoordinator

        coordinator.onOpenMessageId = { [weak busRef] messageId in
            Task { @MainActor in
                busRef?.bringMainWindowToFront()
                busRef?.send(.openMessage(messageId))
            }
        }
        coordinator.onMarkMessageRead = { [weak storeRef] messageId in
            Task { @MainActor in
                await storeRef?.toggleRead(messageId: messageId, isRead: true)
            }
        }
        coordinator.onMuteSender = { [weak storeRef] fromEmail in
            Task { @MainActor in
                await storeRef?.toggleMutedSender(fromEmail)
            }
        }
        coordinator.onOtpCopied = { [weak storeRef] code in
            Task { @MainActor in
                storeRef?.showToast("已复制验证码 \(code)")
            }
        }

        storeRef.onNewOtpDelivered = { [weak storeRef, weak floatingRef, weak busRef, weak delegateRef] event in
            guard let storeRef, let floatingRef, let busRef, let delegateRef else { return }
            let shown = floatingRef.showOtp(event, store: storeRef) { messageId in
                busRef.bringMainWindowToFront()
                busRef.send(.openMessage(messageId))
            }
            if !shown {
                let fallback = delegateRef.notificationCoordinator
                Task { @MainActor in
                    _ = await fallback.requestAuthorization()
                    fallback.postOtpNotification(event)
                }
            }
        }

        storeRef.onNewMailDelivered = { [weak storeRef, weak floatingRef, weak busRef, weak delegateRef] event in
            guard let storeRef, let floatingRef, let busRef, let delegateRef else { return }
            let shown = floatingRef.showMail(event, store: storeRef) { messageId in
                busRef.bringMainWindowToFront()
                busRef.send(.openMessage(messageId))
            }
            if !shown {
                let fallback = delegateRef.notificationCoordinator
                Task { @MainActor in
                    _ = await fallback.requestAuthorization()
                    fallback.postNewMailNotification(event)
                }
            }
        }
    }
}

// MARK: - MenuBarExtra Content

private struct MacMenuBarExtraView: View {
    @ObservedObject var store: MailDockStore
    @ObservedObject var commandBus: MacCommandBus
    @ObservedObject var floatingController: MacFloatingNotificationController

    @Environment(\.openWindow) private var openWindow
    @Environment(\.colorScheme) private var colorScheme
    @State private var copiedOtpId: String? = nil

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private var syncStatusText: String {
        if store.isSyncing {
            return "同步中…"
        }
        if let lastSync = store.lastSyncAt, lastSync > 0 {
            return "上次同步 \(formatRelativeTime(lastSync))"
        }
        return store.accounts.isEmpty ? "尚未添加邮箱" : "等待同步"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            // Header: Unread count & sync status
            HStack(alignment: .center, spacing: 10) {
                ZStack {
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(palette.accent)
                        .frame(width: 28, height: 28)
                    Image(systemName: "envelope.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.onAccent)
                }

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text("MailDock")
                            .font(.subheadline.weight(.semibold))
                        if store.globalFolderCounts.allUnread > 0 {
                            Text("\(store.globalFolderCounts.allUnread) 封未读")
                                .font(.caption2.weight(.semibold))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(palette.accentSoft, in: Capsule())
                                .foregroundStyle(palette.accent)
                        } else {
                            Text("全部已读")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }

                    HStack(spacing: 4) {
                        if store.isSyncing {
                            ProgressView()
                                .controlSize(.mini)
                        }
                        Text(syncStatusText)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }

                Spacer()
            }

            // Recent OTPs (up to 3)
            let topOtps = Array(floatingController.recentOtps.prefix(3))
            if !topOtps.isEmpty {
                Divider()

                VStack(alignment: .leading, spacing: 6) {
                    Text("最近验证码")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)

                    ForEach(topOtps, id: \.localMessageId) { otp in
                        let isCopied = copiedOtpId == otp.localMessageId
                        HStack(spacing: 8) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(formatOtpDisplay(otp.otpCode))
                                    .font(.system(.callout, design: .monospaced).weight(.bold))
                                    .foregroundStyle(palette.accent)
                                Text(otp.fromName.isEmpty ? otp.subject : otp.fromName)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }

                            Spacer(minLength: 4)

                            Button {
                                copyToSystemPasteboard(otp.otpCode)
                                copiedOtpId = otp.localMessageId
                                store.showToast("已复制验证码 \(otp.otpCode)")
                                Task { @MainActor in
                                    try? await Task.sleep(nanoseconds: 1_500_000_000)
                                    if copiedOtpId == otp.localMessageId {
                                        copiedOtpId = nil
                                    }
                                }
                            } label: {
                                Label(isCopied ? "已复制" : "复制", systemImage: isCopied ? "checkmark" : "doc.on.doc")
                                    .font(.caption2.weight(.medium))
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 6)
                        .background(palette.accentSoft.opacity(0.7), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    }
                }
            }

            Divider()

            // Quick Actions
            VStack(spacing: 2) {
                MacMenuBarActionRow(
                    title: "立即同步所有邮箱",
                    systemImage: "arrow.clockwise",
                    disabled: store.isSyncing || !store.hasEnabledAccounts
                ) {
                    Task { await store.syncAllInbox(silent: false) }
                }

                MacMenuBarActionRow(
                    title: "写新邮件",
                    systemImage: "square.and.pencil",
                    shortcutHint: "⌘N"
                ) {
                    showMainWindow()
                    commandBus.send(.compose)
                }

                MacMenuBarActionRow(
                    title: "显示 MailDock 主窗口",
                    systemImage: "macwindow"
                ) {
                    showMainWindow()
                }
            }

            Divider()

            MacMenuBarActionRow(
                title: "退出 MailDock",
                systemImage: "power",
                isDestructive: true
            ) {
                NSApp.terminate(nil)
            }
        }
        .padding(12)
        .frame(width: 286)
        .onAppear {
            commandBus.registerOpenMainWindow {
                openWindow(id: "main")
            }
        }
    }

    private func showMainWindow() {
        commandBus.registerOpenMainWindow {
            openWindow(id: "main")
        }
        commandBus.bringMainWindowToFront()
    }
}

private struct MacMenuBarActionRow: View {
    let title: String
    let systemImage: String
    var shortcutHint: String? = nil
    var disabled: Bool = false
    var isDestructive: Bool = false
    let action: () -> Void

    @State private var isHovered: Bool = false

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                Image(systemName: systemImage)
                    .font(.caption.weight(.medium))
                    .frame(width: 16)
                Text(title)
                    .font(.subheadline)
                Spacer()
                if let shortcutHint {
                    Text(shortcutHint)
                        .font(.caption2.monospaced())
                        .foregroundStyle(.secondary)
                }
            }
            .foregroundStyle(isDestructive ? Color.red : Color.primary)
            .padding(.horizontal, 8)
            .padding(.vertical, 6)
            .background(
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .fill(isHovered && !disabled ? Color.primary.opacity(0.08) : Color.clear)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(disabled)
        .opacity(disabled ? 0.45 : 1.0)
        .onHover { hovering in
            isHovered = hovering
        }
    }
}
