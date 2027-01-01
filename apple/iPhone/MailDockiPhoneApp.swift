import BackgroundTasks
import Foundation
import SwiftUI
import UserNotifications

enum IPhoneTab: String, CaseIterable, Identifiable, Hashable {
    case mail
    case vault
    case files
    case settings

    var id: String { rawValue }

    var title: String {
        switch self {
        case .mail: return "邮件"
        case .vault: return "账号库"
        case .files: return "文件"
        case .settings: return "设置"
        }
    }

    var systemImage: String {
        switch self {
        case .mail: return "tray.full"
        case .vault: return "key"
        case .files: return "folder"
        case .settings: return "gearshape"
        }
    }

    var selectedSystemImage: String {
        switch self {
        case .mail: return "tray.full.fill"
        case .vault: return "key.fill"
        case .files: return "folder.fill"
        case .settings: return "gearshape.fill"
        }
    }
}

private final class BackgroundRefreshCompletionGuard: @unchecked Sendable {
    private let lock = NSLock()
    private var isCompleted = false
    private let task: BGAppRefreshTask

    init(task: BGAppRefreshTask) {
        self.task = task
    }

    func complete(success: Bool) {
        lock.lock()
        let shouldFinish = !isCompleted
        isCompleted = true
        lock.unlock()
        if shouldFinish {
            task.setTaskCompleted(success: success)
        }
    }
}

@MainActor
final class IPhoneAppCoordinator: ObservableObject {
    static let backgroundRefreshTaskIdentifier = "com.maildock.iphone.refresh"
    private static var didRegisterBackgroundRefresh = false

    @Published var selectedTab: IPhoneTab = .mail
    @Published var activeDetailMessageId: String? = nil
    @Published var isDarkMode: Bool = false

    var didFinishInitialLoad: Bool = false
    let notificationCoordinator = NotificationCoordinator()

    private weak var store: MailDockStore?
    private var isConfigured = false

    init() {}

    func configureOnLaunch(store: MailDockStore) {
        guard !isConfigured else { return }
        isConfigured = true
        self.store = store

        notificationCoordinator.configure()

        store.onNewOtpDelivered = { [weak self] event in
            self?.notificationCoordinator.postOtpNotification(event)
        }
        store.onNewMailDelivered = { [weak self] event in
            self?.notificationCoordinator.postNewMailNotification(event)
        }

        notificationCoordinator.onOpenMessageId = { [weak self, weak store] messageId in
            Task { @MainActor in
                guard let self, let store else { return }
                self.selectedTab = .mail
                store.selectMessage(messageId, darkMode: self.isDarkMode)
                self.activeDetailMessageId = messageId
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

        registerBackgroundRefreshTaskIfNeeded(store: store)
    }

    private func registerBackgroundRefreshTaskIfNeeded(store: MailDockStore) {
        guard !Self.didRegisterBackgroundRefresh else { return }
        guard Self.canUseBackgroundTasks else { return }
        Self.didRegisterBackgroundRefresh = true

        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: Self.backgroundRefreshTaskIdentifier,
            using: nil
        ) { [weak store] task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }

            Self.submitBackgroundRefreshRequest()

            let completionGuard = BackgroundRefreshCompletionGuard(task: refreshTask)
            let syncTask = Task { @MainActor in
                if let store, store.hasEnabledAccounts {
                    await store.syncAllInbox(silent: true)
                }
                completionGuard.complete(success: !Task.isCancelled)
            }

            refreshTask.expirationHandler = {
                syncTask.cancel()
                completionGuard.complete(success: false)
            }
        }
    }

    func scheduleBackgroundRefresh() {
        Self.submitBackgroundRefreshRequest()
    }

    func updateAppBadgeCount(_ count: UInt32) {
        guard Self.canUseAppServices else { return }
        Task {
            try? await UNUserNotificationCenter.current().setBadgeCount(Int(count))
        }
    }

    nonisolated private static var canUseAppServices: Bool {
        let env = ProcessInfo.processInfo.environment
        guard env["XCTestConfigurationFilePath"] == nil,
              env["XCODE_RUNNING_FOR_PREVIEWS"] != "1" else {
            return false
        }
        return Bundle.main.bundleURL.pathExtension == "app"
    }

    nonisolated private static var canUseBackgroundTasks: Bool {
        canUseAppServices
    }

    nonisolated static func submitBackgroundRefreshRequest() {
        guard canUseBackgroundTasks else { return }
        let request = BGAppRefreshTaskRequest(identifier: backgroundRefreshTaskIdentifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        do {
            try BGTaskScheduler.shared.submit(request)
        } catch {
            // Expected on Simulator or when Background App Refresh is disabled by user.
        }
    }
}

@main
struct MailDockiPhoneApp: App {
    @StateObject private var store: MailDockStore
    @StateObject private var coordinator: IPhoneAppCoordinator
    @Environment(\.scenePhase) private var scenePhase

    @MainActor
    init() {
        let liveStore = MailDockStore.live()
        let appCoordinator = IPhoneAppCoordinator()
        _store = StateObject(wrappedValue: liveStore)
        _coordinator = StateObject(wrappedValue: appCoordinator)
        appCoordinator.configureOnLaunch(store: liveStore)
    }

    var body: some Scene {
        WindowGroup {
            IPhoneRootView(store: store, coordinator: coordinator)
                .preferredColorScheme(preferredColorScheme(for: store.settings?.theme))
                .task {
                    await store.loadInitial()
                    coordinator.didFinishInitialLoad = true
                    coordinator.updateAppBadgeCount(store.globalFolderCounts.allUnread)
                    _ = await coordinator.notificationCoordinator.requestAuthorization()
                    if scenePhase == .active {
                        store.startAutoSyncLoop()
                        if store.hasEnabledAccounts {
                            await store.syncAllInbox(silent: true)
                        }
                    }
                }
                .onChange(of: scenePhase) { _, newPhase in
                    switch newPhase {
                    case .active:
                        store.startAutoSyncLoop()
                        if coordinator.didFinishInitialLoad && store.hasEnabledAccounts {
                            Task {
                                await store.syncAllInbox(silent: true)
                            }
                        }
                    case .background:
                        store.stopAutoSyncLoop()
                        coordinator.scheduleBackgroundRefresh()
                    case .inactive:
                        break
                    @unknown default:
                        break
                    }
                }
                .onChange(of: store.globalFolderCounts.allUnread) { _, unread in
                    coordinator.updateAppBadgeCount(unread)
                }
        }
    }
}
