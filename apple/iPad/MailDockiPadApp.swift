import BackgroundTasks
import Foundation
import SwiftUI
import UIKit

enum IPadCommandAction: Equatable {
    case composeNew
    case replyCurrent
    case replyAllCurrent
    case forwardCurrent
    case focusSearch
    case refreshNow
    case copyCurrentOtp
    case closeDetail
    case switchWorkspace(WorkspaceMode)
}

struct IPadCommandEvent: Identifiable, Equatable {
    let id = UUID()
    let action: IPadCommandAction
}

@MainActor
final class IPadCommandBus: ObservableObject {
    @Published private(set) var latestEvent: IPadCommandEvent?

    func send(_ action: IPadCommandAction) {
        latestEvent = IPadCommandEvent(action: action)
    }

    func consume(_ event: IPadCommandEvent) {
        if latestEvent?.id == event.id {
            latestEvent = nil
        }
    }
}

private final class BackgroundTaskCompletionGate: @unchecked Sendable {
    private let lock = NSLock()
    private var completed = false
    private let task: BGAppRefreshTask

    init(task: BGAppRefreshTask) {
        self.task = task
    }

    func complete(success: Bool) {
        lock.lock()
        guard !completed else {
            lock.unlock()
            return
        }
        completed = true
        lock.unlock()
        task.setTaskCompleted(success: success)
    }
}

private final class BackgroundRefreshRegistrationState: @unchecked Sendable {
    private let lock = NSLock()
    private var registered = false

    func claimRegistrationOnce() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard !registered else { return false }
        registered = true
        return true
    }
}

private let backgroundRefreshRegistrationState = BackgroundRefreshRegistrationState()

@MainActor
final class IPadAppCoordinator: ObservableObject {
    nonisolated static let backgroundRefreshTaskId = "com.maildock.ipad.refresh"

    let notificationCoordinator = NotificationCoordinator()

    private static weak var sharedStore: MailDockStore?

    private weak var store: MailDockStore?
    private weak var commandBus: IPadCommandBus?
    private var hasBound = false
    private var hasBootstrapped = false

    func bindIfNeeded(store: MailDockStore, commandBus: IPadCommandBus) {
        guard !hasBound else { return }
        hasBound = true
        self.store = store
        self.commandBus = commandBus
        Self.sharedStore = store

        // Single-surface notification delivery via UNUserNotificationCenter (no duplicate in-app alerts).
        store.onNewOtpDelivered = { [weak self] event in
            self?.notificationCoordinator.postOtpNotification(event)
        }
        store.onNewMailDelivered = { [weak self] event in
            self?.notificationCoordinator.postNewMailNotification(event)
        }

        notificationCoordinator.onOpenMessageId = { [weak store, weak commandBus] messageId in
            Task { @MainActor in
                guard let store else { return }
                commandBus?.send(.switchWorkspace(.mail))
                let darkMode = Self.resolveDarkMode(theme: store.settings?.theme)
                store.selectMessage(messageId, darkMode: darkMode)
            }
        }
        notificationCoordinator.onMarkMessageRead = { [weak store] messageId in
            Task { @MainActor in
                await store?.toggleRead(messageId: messageId, isRead: true)
            }
        }
        notificationCoordinator.onMuteSender = { [weak store] fromEmail in
            Task { @MainActor in
                await store?.toggleMutedSender(fromEmail)
            }
        }
        notificationCoordinator.onOtpCopied = { [weak store] code in
            Task { @MainActor in
                store?.showToast("已复制验证码 \(code)")
            }
        }

        notificationCoordinator.configure()
    }

    nonisolated static func registerBackgroundRefreshIfNeeded() {
        guard ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil,
              ProcessInfo.processInfo.environment["XCODE_RUNNING_FOR_PREVIEWS"] != "1" else {
            return
        }
        guard backgroundRefreshRegistrationState.claimRegistrationOnce() else { return }

        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: Self.backgroundRefreshTaskId,
            using: nil
        ) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            Self.handleBackgroundRefresh(task: refreshTask)
        }
    }

    func bootstrapIfNeeded(store: MailDockStore, commandBus: IPadCommandBus) async {
        bindIfNeeded(store: store, commandBus: commandBus)
        guard !hasBootstrapped else { return }
        hasBootstrapped = true

        notificationCoordinator.configure()
        await store.loadInitial()
        _ = await notificationCoordinator.requestAuthorization()
        store.startAutoSyncLoop()

        if store.hasEnabledAccounts {
            await store.syncAllInbox(silent: true)
        }
    }

    func requestNotificationPermission() async -> Bool {
        await notificationCoordinator.requestAuthorization()
    }

    func handleScenePhaseChange(from oldPhase: ScenePhase, to newPhase: ScenePhase) {
        guard let store else { return }
        switch newPhase {
        case .active:
            store.startAutoSyncLoop()
            if hasBootstrapped && oldPhase != .active && store.hasEnabledAccounts {
                Task { @MainActor in
                    await store.syncAllInbox(silent: true)
                }
            }
        case .background:
            store.stopAutoSyncLoop()
            Self.scheduleBackgroundRefresh()
        case .inactive:
            break
        @unknown default:
            break
        }
    }

    static func resolveDarkMode(theme: FfiThemeMode?) -> Bool {
        switch theme ?? .system {
        case .dark:
            return true
        case .light:
            return false
        case .system:
            return UITraitCollection.current.userInterfaceStyle == .dark
        }
    }

    nonisolated static func scheduleBackgroundRefresh() {
        guard ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil,
              ProcessInfo.processInfo.environment["XCODE_RUNNING_FOR_PREVIEWS"] != "1" else {
            return
        }
        let request = BGAppRefreshTaskRequest(identifier: backgroundRefreshTaskId)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        do {
            try BGTaskScheduler.shared.submit(request)
        } catch {
            // Simulator or disabled Background App Refresh can reject scheduling; ignore gracefully.
        }
    }

    private nonisolated static func handleBackgroundRefresh(task: BGAppRefreshTask) {
        scheduleBackgroundRefresh()
        let gate = BackgroundTaskCompletionGate(task: task)

        let syncTask = Task { @MainActor in
            let activeStore: MailDockStore
            if let existing = Self.sharedStore {
                activeStore = existing
            } else {
                let headlessStore = MailDockStore.live()
                let bgNotifier = NotificationCoordinator()
                bgNotifier.configure()
                headlessStore.onNewOtpDelivered = { bgNotifier.postOtpNotification($0) }
                headlessStore.onNewMailDelivered = { bgNotifier.postNewMailNotification($0) }
                activeStore = headlessStore
            }
            if activeStore.accounts.isEmpty {
                await activeStore.loadInitial()
            }
            guard !Task.isCancelled else {
                gate.complete(success: false)
                return
            }
            if activeStore.hasEnabledAccounts {
                await activeStore.syncAllInbox(silent: true)
            }
            gate.complete(success: !Task.isCancelled)
        }

        task.expirationHandler = {
            syncTask.cancel()
            gate.complete(success: false)
        }
    }
}

@main
struct MailDockiPadApp: App {
    @StateObject private var store = MailDockStore.live()
    @StateObject private var coordinator = IPadAppCoordinator()
    @StateObject private var commandBus = IPadCommandBus()
    @Environment(\.scenePhase) private var scenePhase

    init() {
        IPadAppCoordinator.registerBackgroundRefreshIfNeeded()
    }

    var body: some Scene {
        WindowGroup {
            IPadRootView(
                store: store,
                coordinator: coordinator,
                commandBus: commandBus
            )
            .preferredColorScheme(MailDock_iPad.preferredColorScheme(for: store.settings?.theme))
            .onAppear {
                coordinator.bindIfNeeded(store: store, commandBus: commandBus)
            }
            .task {
                await coordinator.bootstrapIfNeeded(store: store, commandBus: commandBus)
            }
            .onChange(of: scenePhase) { oldPhase, newPhase in
                coordinator.handleScenePhaseChange(from: oldPhase, to: newPhase)
            }
        }
        .commands {
            CommandGroup(replacing: .newItem) {
                Button("写邮件") {
                    commandBus.send(.composeNew)
                }
                .keyboardShortcut("n", modifiers: [.command])
            }

            CommandMenu("邮件") {
                Button("回复") {
                    commandBus.send(.replyCurrent)
                }
                .keyboardShortcut("r", modifiers: [.command])
                .disabled(store.selectedDetail == nil)

                Button("回复全部") {
                    commandBus.send(.replyAllCurrent)
                }
                .keyboardShortcut("r", modifiers: [.command, .shift])
                .disabled(store.selectedDetail == nil)

                Button("转发") {
                    commandBus.send(.forwardCurrent)
                }
                .keyboardShortcut("f", modifiers: [.command, .shift])
                .disabled(store.selectedDetail == nil)

                Divider()

                Button("复制验证码") {
                    commandBus.send(.copyCurrentOtp)
                }
                .keyboardShortcut("c", modifiers: [.command, .shift])
                .disabled((store.selectedDetail?.summary.otpCode ?? "").isEmpty)

                Button("聚焦搜索") {
                    commandBus.send(.focusSearch)
                }
                .keyboardShortcut("k", modifiers: [.command])

                Button("立即刷新同步") {
                    commandBus.send(.refreshNow)
                }
                .keyboardShortcut("r", modifiers: [.command, .option])
                .disabled(store.isSyncing)

                Divider()

                Button("关闭阅读栏") {
                    commandBus.send(.closeDetail)
                }
                .keyboardShortcut(.escape, modifiers: [])
                .disabled(store.selectedMessageId == nil)
            }

            CommandMenu("工作区") {
                Button("邮件") {
                    commandBus.send(.switchWorkspace(.mail))
                }
                .keyboardShortcut("1", modifiers: [.command])

                Button("账号库") {
                    commandBus.send(.switchWorkspace(.vault))
                }
                .keyboardShortcut("2", modifiers: [.command])

                Button("文件中心") {
                    commandBus.send(.switchWorkspace(.files))
                }
                .keyboardShortcut("3", modifiers: [.command])
            }
        }
    }
}
