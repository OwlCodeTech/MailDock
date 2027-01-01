import Foundation
import SwiftUI
import UIKit
import UserNotifications

struct IPhoneRootView: View {
    @ObservedObject var store: MailDockStore
    @ObservedObject var coordinator: IPhoneAppCoordinator
    @Environment(\.colorScheme) private var colorScheme

    @State private var showMailboxDrawer: Bool = false
    @State private var composeMode: ComposeMode? = nil
    @State private var showAddAccountSheet: Bool = false
    @State private var showTransferSheet: Bool = false

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private var isViewingDetail: Bool {
        coordinator.selectedTab == .mail && coordinator.activeDetailMessageId != nil
    }

    var body: some View {
        ZStack {
            palette.canvasBackground
                .ignoresSafeArea()

            activeTabContent
                .frame(maxWidth: .infinity, maxHeight: .infinity)

            if !isViewingDetail {
                VStack(spacing: 0) {
                    Spacer(minLength: 0)
                    floatingBottomChrome
                }
                .ignoresSafeArea(.keyboard, edges: .bottom)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .overlay(alignment: .top) {
            topFeedbackOverlay
        }
        .tint(palette.accent)
        .onAppear {
            coordinator.isDarkMode = (colorScheme == .dark)
        }
        .onChange(of: colorScheme) { _, newScheme in
            coordinator.isDarkMode = (newScheme == .dark)
        }
        .onChange(of: store.selectedMessageId) { _, newId in
            if newId == nil && coordinator.activeDetailMessageId != nil {
                coordinator.activeDetailMessageId = nil
            }
        }
        .onChange(of: coordinator.activeDetailMessageId) { _, newId in
            if newId == nil && store.selectedMessageId != nil {
                store.closeDetail()
            }
        }
        .sheet(isPresented: $showMailboxDrawer) {
            IPhoneMailboxDrawerView(store: store)
                .presentationDetents([.fraction(0.85), .large])
                .presentationDragIndicator(.visible)
        }
        .sheet(item: $composeMode) { mode in
            ComposeSheetView(store: store, mode: mode)
        }
        .sheet(isPresented: $showAddAccountSheet) {
            AccountEditorSheet(store: store)
        }
        .sheet(isPresented: $showTransferSheet) {
            NavigationStack {
                TransferHubView(store: store) { onScannedQrChunk in
                    IPhoneQRScannerTriggerView(onScannedChunk: onScannedQrChunk)
                }
                .navigationTitle("加密跨端传输")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("关闭") {
                            showTransferSheet = false
                        }
                    }
                }
            }
        }
    }

    // MARK: - Active Tab Content

    @ViewBuilder
    private var activeTabContent: some View {
        switch coordinator.selectedTab {
        case .mail:
            mailTab
        case .vault:
            NavigationStack {
                VaultHubView(store: store)
                    .contentMargins(.bottom, 96, for: .scrollContent)
                    .navigationTitle("账号库")
                    .navigationBarTitleDisplayMode(.inline)
            }
        case .files:
            NavigationStack {
                FilesHubView(store: store)
                    .contentMargins(.bottom, 96, for: .scrollContent)
                    .navigationTitle("文件")
                    .navigationBarTitleDisplayMode(.inline)
            }
        case .settings:
            NavigationStack {
                SettingsHubView(
                    store: store,
                    onOpenTransfer: { showTransferSheet = true }
                ) {
                    IPhoneSettingsPlatformExtrasSection()
                }
                .contentMargins(.bottom, 96, for: .scrollContent)
                .navigationTitle("设置")
                .navigationBarTitleDisplayMode(.inline)
            }
        }
    }

    private var mailTab: some View {
        NavigationStack {
            IPhoneInboxView(
                store: store,
                coordinator: coordinator,
                onAddAccount: { showAddAccountSheet = true },
                onOpenTransfer: { showTransferSheet = true },
                onCompose: { mode in composeMode = mode }
            )
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        showMailboxDrawer = true
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "line.3.horizontal")
                                .font(.subheadline.weight(.semibold))
                            Text(store.activeScopeTitle)
                                .font(.headline)
                                .lineLimit(1)
                            Image(systemName: "chevron.down")
                                .font(.caption2.weight(.bold))
                                .foregroundStyle(.secondary)
                        }
                        .foregroundStyle(.primary)
                        .frame(maxWidth: 230, alignment: .leading)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("切换邮箱与文件夹，当前为\(store.activeScopeTitle)")
                }

                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button {
                        Task { await store.syncCurrentScope() }
                    } label: {
                        IPhoneSyncSpinningIcon(isSyncing: store.isSyncing)
                    }
                    .disabled(store.isSyncing || !store.hasEnabledAccounts)
                    .accessibilityLabel("手动同步")

                    Menu {
                        Button {
                            Task { await store.markAllReadCurrentScope() }
                        } label: {
                            Label("全部标为已读", systemImage: "envelope.open")
                        }
                        .disabled(store.accounts.isEmpty)

                        Button {
                            showAddAccountSheet = true
                        } label: {
                            Label("添加邮箱账号", systemImage: "plus.circle")
                        }

                        Button {
                            showTransferSheet = true
                        } label: {
                            Label("扫码 / 加密传输", systemImage: "qrcode.viewfinder")
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                    }
                    .accessibilityLabel("更多操作")
                }
            }
            .navigationDestination(item: $coordinator.activeDetailMessageId) { _ in
                MessageDetailView(
                    store: store,
                    onReply: { detail in composeMode = .reply(detail) },
                    onReplyAll: { detail in composeMode = .replyAll(detail) },
                    onForward: { detail in composeMode = .forward(detail) },
                    onClose: nil
                )
                .navigationBarTitleDisplayMode(.inline)
            }
        }
    }

    // MARK: - Floating Liquid Glass Bottom Pill Tab Bar & Compose FAB

    private var floatingBottomChrome: some View {
        VStack(alignment: .trailing, spacing: 12) {
            if coordinator.selectedTab == .mail && !store.accounts.isEmpty {
                Button {
                    composeMode = .new
                } label: {
                    Image(systemName: "square.and.pencil")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(palette.onAccent)
                        .frame(width: 54, height: 54)
                        .background(palette.accent, in: Circle())
                        .shadow(
                            color: Color.black.opacity(palette.isDark ? 0.36 : 0.16),
                            radius: 10,
                            x: 0,
                            y: 4
                        )
                }
                .buttonStyle(.plain)
                .padding(.trailing, 20)
                .accessibilityLabel("写邮件")
            }

            floatingPillTabBar
        }
        .padding(.bottom, 6)
    }

    private var floatingPillTabBar: some View {
        HStack(spacing: 4) {
            ForEach(IPhoneTab.allCases) { tab in
                let isSelected = coordinator.selectedTab == tab
                Button {
                    if coordinator.selectedTab != tab {
                        withAnimation(.easeInOut(duration: 0.18)) {
                            coordinator.selectedTab = tab
                        }
                    }
                } label: {
                    VStack(spacing: 3) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: isSelected ? tab.selectedSystemImage : tab.systemImage)
                                .font(.system(size: 17, weight: isSelected ? .semibold : .regular))
                                .frame(height: 20)

                            if tab == .mail && store.globalFolderCounts.allUnread > 0 {
                                Text(badgeText(store.globalFolderCounts.allUnread))
                                    .font(.system(size: 9, weight: .bold))
                                    .monospacedDigit()
                                    .foregroundStyle(palette.onAccent)
                                    .padding(.horizontal, 4.5)
                                    .padding(.vertical, 1)
                                    .background(palette.accent, in: Capsule())
                                    .offset(x: 13, y: -5)
                            }
                        }

                        Text(tab.title)
                            .font(.system(size: 10, weight: isSelected ? .semibold : .medium))
                            .lineLimit(1)
                    }
                    .foregroundStyle(isSelected ? palette.accent : .secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 7)
                    .background {
                        if isSelected {
                            Capsule()
                                .fill(palette.accentSoft)
                        }
                    }
                }
                .buttonStyle(.plain)
                .accessibilityLabel(
                    tab == .mail && store.globalFolderCounts.allUnread > 0
                        ? "\(tab.title)，\(store.globalFolderCounts.allUnread) 封未读"
                        : tab.title
                )
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .mailDockGlass(cornerRadius: 28, tint: palette.accent)
        .padding(.horizontal, 16)
    }

    // MARK: - Toast & Bootstrap Error Overlay

    private var topFeedbackOverlay: some View {
        VStack(spacing: 8) {
            if let bootstrapError = store.bootstrapError {
                HStack(spacing: 8) {
                    Image(systemName: "exclamationmark.octagon.fill")
                        .foregroundStyle(.red)
                    Text("初始化失败：\(bootstrapError)")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(3)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .mailDockGlass(cornerRadius: 16, tint: .red)
                .padding(.horizontal, 16)
            }

            if let toast = store.toast {
                HStack(spacing: 8) {
                    Image(systemName: toast.isError ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(toast.isError ? .red : palette.accent)
                    Text(toast.message)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(2)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .mailDockGlass(cornerRadius: 22, tint: toast.isError ? .red : palette.accent)
                .padding(.horizontal, 20)
                .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .padding(.top, 8)
        .allowsHitTesting(false)
        .animation(.spring(response: 0.32, dampingFraction: 0.85), value: store.toast?.id)
    }

    private func badgeText(_ count: UInt32) -> String {
        count > 99 ? "99+" : "\(count)"
    }
}

// MARK: - Spinning Sync Icon (iOS 17 Compatible)

private struct IPhoneSyncSpinningIcon: View {
    let isSyncing: Bool
    @State private var angle: Double = 0

    var body: some View {
        Image(systemName: "arrow.clockwise")
            .rotationEffect(.degrees(angle))
            .onAppear {
                if isSyncing {
                    startRotation()
                }
            }
            .onChange(of: isSyncing) { _, active in
                if active {
                    startRotation()
                } else {
                    withAnimation(.easeOut(duration: 0.2)) {
                        angle = 0
                    }
                }
            }
    }

    private func startRotation() {
        angle = 0
        withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) {
            angle = 360
        }
    }
}

// MARK: - Slide-Over Mailbox & Folder Drawer Sheet

struct IPhoneMailboxDrawerView: View {
    @ObservedObject var store: MailDockStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    @State private var showAddAccount: Bool = false
    @State private var editingAccount: FfiAccountSummary? = nil

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    var body: some View {
        NavigationStack {
            List {
                quickViewsSection
                foldersSection
                mailboxSourcesSection
            }
            .listStyle(.insetGrouped)
            .navigationTitle("邮箱与文件夹")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        dismiss()
                    }
                }
            }
        }
        .sheet(isPresented: $showAddAccount) {
            AccountEditorSheet(store: store)
        }
        .sheet(item: $editingAccount) { account in
            AccountEditorSheet(store: store, editingAccount: account)
        }
    }

    private var quickViewsSection: some View {
        Section("快捷视图") {
            drawerQuickRow(
                title: "收件箱",
                systemImage: "tray",
                badge: store.folderCounts.inboxUnread,
                highlightBadge: true,
                isSelected: store.quickView == .folder && store.activeFolder == .inbox
            ) {
                store.setFolder(.inbox)
                dismiss()
            }

            drawerQuickRow(
                title: "全部未读",
                systemImage: "envelope.badge",
                badge: store.folderCounts.allUnread,
                highlightBadge: true,
                isSelected: store.quickView == .unread
            ) {
                store.setQuickView(.unread)
                dismiss()
            }

            drawerQuickRow(
                title: "星标邮件",
                systemImage: "star",
                badge: store.folderCounts.starred,
                highlightBadge: false,
                isSelected: store.quickView == .starred
            ) {
                store.setQuickView(.starred)
                dismiss()
            }
        }
    }

    private var foldersSection: some View {
        Section("文件夹") {
            ForEach(FfiFolderKind.allCases) { folder in
                let isSelected = store.quickView == .folder && store.activeFolder == folder
                let unread = store.folderCounts.unreadCount(for: folder)
                let total = store.folderCounts.count(for: folder)
                Button {
                    store.setFolder(folder)
                    dismiss()
                } label: {
                    HStack(spacing: 12) {
                        Image(systemName: folderSystemImage(folder))
                            .foregroundStyle(isSelected ? palette.accent : .secondary)
                            .frame(width: 22)

                        Text(folderLabel(folder))
                            .font(.subheadline.weight(isSelected ? .semibold : .regular))
                            .foregroundStyle(.primary)

                        Spacer()

                        if unread > 0 {
                            Text("\(unread)")
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                                .padding(.horizontal, 8)
                                .padding(.vertical, 2)
                                .background(palette.accentSoft, in: Capsule())
                                .foregroundStyle(palette.accent)
                        } else if total > 0 {
                            Text("\(total)")
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }

                        if isSelected {
                            Image(systemName: "checkmark")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(palette.accent)
                        }
                    }
                }
                .buttonStyle(.plain)
            }
        }
    }

    private var mailboxSourcesSection: some View {
        Section("邮箱来源") {
            // All mailboxes scope
            Button {
                store.setScope(.all)
                dismiss()
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "tray.2.fill")
                        .font(.subheadline)
                        .foregroundStyle(store.viewScope == .all ? palette.accent : .secondary)
                        .frame(width: 24)

                    Text("全部邮箱")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.primary)

                    Spacer()

                    if store.globalFolderCounts.allUnread > 0 {
                        Text("\(store.globalFolderCounts.allUnread)")
                            .font(.caption.weight(.bold))
                            .monospacedDigit()
                            .padding(.horizontal, 8)
                            .padding(.vertical, 2)
                            .background(palette.accentSoft, in: Capsule())
                            .foregroundStyle(palette.accent)
                    }

                    if store.viewScope == .all {
                        Image(systemName: "checkmark")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(palette.accent)
                    }
                }
            }
            .buttonStyle(.plain)

            // Provider groups & individual accounts
            ForEach(ProviderGroupId.allCases) { group in
                let groupAccounts = store.accounts.filter { group.contains($0.provider) }
                if !groupAccounts.isEmpty {
                    let groupUnread = groupAccounts.reduce(UInt32(0)) { $0 + $1.unreadCount }
                    let isGroupSelected = store.viewScope == .provider(group)

                    // Bold Provider Group Header Row
                    Button {
                        store.setScope(.provider(group))
                        dismiss()
                    } label: {
                        HStack(spacing: 10) {
                            Text(group.glyph)
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 26, height: 22)
                                .background(group.tint, in: RoundedRectangle(cornerRadius: 6, style: .continuous))

                            Text(group.label)
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(.primary)

                            Spacer()

                            if groupUnread > 0 {
                                Text("\(groupUnread)")
                                    .font(.caption.weight(.bold))
                                    .monospacedDigit()
                                    .foregroundStyle(palette.accent)
                            }

                            if isGroupSelected {
                                Image(systemName: "checkmark")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(palette.accent)
                            }
                        }
                    }
                    .buttonStyle(.plain)

                    // Bold Individual Accounts under this Provider Group
                    ForEach(groupAccounts) { account in
                        let isAccountSelected = store.viewScope == .account(account.id)
                        HStack(spacing: 10) {
                            Button {
                                store.setScope(.account(account.id))
                                dismiss()
                            } label: {
                                HStack(spacing: 10) {
                                    Circle()
                                        .fill(Color(mailDockHex: account.color))
                                        .frame(width: 9, height: 9)
                                        .padding(.leading, 10)

                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(account.label)
                                            .font(.subheadline.weight(.bold))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        Text(account.email)
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }

                                    Spacer(minLength: 6)

                                    if !account.enabled {
                                        Text("已停用")
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    } else if account.lastError != nil {
                                        Image(systemName: "exclamationmark.triangle.fill")
                                            .font(.caption)
                                            .foregroundStyle(.orange)
                                            .accessibilityLabel("同步异常")
                                    }

                                    if account.unreadCount > 0 {
                                        Text("\(account.unreadCount)")
                                            .font(.caption.weight(.bold))
                                            .monospacedDigit()
                                            .padding(.horizontal, 7)
                                            .padding(.vertical, 2)
                                            .background(palette.accentSoft, in: Capsule())
                                            .foregroundStyle(palette.accent)
                                    }

                                    if isAccountSelected {
                                        Image(systemName: "checkmark")
                                            .font(.caption.weight(.bold))
                                            .foregroundStyle(palette.accent)
                                    }
                                }
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)

                            Button {
                                editingAccount = account
                            } label: {
                                Image(systemName: "pencil.circle")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.borderless)
                            .accessibilityLabel("编辑邮箱 \(account.label)")
                        }
                    }
                }
            }

            Button {
                showAddAccount = true
            } label: {
                Label("添加邮箱账号", systemImage: "plus.circle.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.accent)
            }
        }
    }

    @ViewBuilder
    private func drawerQuickRow(
        title: String,
        systemImage: String,
        badge: UInt32,
        highlightBadge: Bool,
        isSelected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: systemImage)
                    .foregroundStyle(isSelected ? palette.accent : .secondary)
                    .frame(width: 22)

                Text(title)
                    .font(.subheadline.weight(isSelected ? .semibold : .regular))
                    .foregroundStyle(.primary)

                Spacer()

                if badge > 0 {
                    Text("\(badge)")
                        .font(.caption.weight(highlightBadge ? .semibold : .regular))
                        .monospacedDigit()
                        .padding(.horizontal, 8)
                        .padding(.vertical, 2)
                        .background(
                            highlightBadge ? palette.accentSoft : Color.secondary.opacity(0.12),
                            in: Capsule()
                        )
                        .foregroundStyle(highlightBadge ? palette.accent : .secondary)
                }

                if isSelected {
                    Image(systemName: "checkmark")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(palette.accent)
                }
            }
        }
        .buttonStyle(.plain)
    }
}

// MARK: - iPhone Platform Extras in Settings

private struct IPhoneSettingsPlatformExtrasSection: View {
    @State private var notificationStatusLabel: String = "检查中…"
    @State private var notificationGranted: Bool = false
    @State private var backgroundRefreshLabel: String = "检查中…"
    @State private var backgroundRefreshAvailable: Bool = false

    var body: some View {
        Section {
            HStack {
                Label("系统通知权限", systemImage: "bell.badge")
                Spacer()
                Text(notificationStatusLabel)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(notificationGranted ? Color.green : Color.orange)
            }

            HStack {
                Label("后台 App 刷新", systemImage: "arrow.triangle.2.circlepath")
                Spacer()
                Text(backgroundRefreshLabel)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(backgroundRefreshAvailable ? Color.green : Color.orange)
            }

            Text("开启 iOS「后台 App 刷新」与通知权限后，MailDock 可在后台定期检查新邮件与验证码，并通过系统通知第一时间提醒。")
                .font(.caption)
                .foregroundStyle(.secondary)

            Button {
                if let url = URL(string: UIApplication.openSettingsURLString) {
                    UIApplication.shared.open(url)
                }
            } label: {
                Label("打开 iOS 系统设置", systemImage: "gear")
            }
        } header: {
            Text("iPhone 后台同步与通知权限")
        }
        .task {
            await refreshSystemStatuses()
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            Task { await refreshSystemStatuses() }
        }
    }

    @MainActor
    private func refreshSystemStatuses() async {
        switch UIApplication.shared.backgroundRefreshStatus {
        case .available:
            backgroundRefreshLabel = "已开启"
            backgroundRefreshAvailable = true
        case .denied:
            backgroundRefreshLabel = "已关闭"
            backgroundRefreshAvailable = false
        case .restricted:
            backgroundRefreshLabel = "受系统限制"
            backgroundRefreshAvailable = false
        @unknown default:
            backgroundRefreshLabel = "未知"
            backgroundRefreshAvailable = false
        }

        guard Bundle.main.bundleURL.pathExtension == "app" else {
            notificationStatusLabel = "未就绪"
            notificationGranted = false
            return
        }

        let settings = await UNUserNotificationCenter.current().notificationSettings()
        switch settings.authorizationStatus {
        case .authorized, .provisional, .ephemeral:
            notificationStatusLabel = "已允许"
            notificationGranted = true
        case .denied:
            notificationStatusLabel = "已拒绝"
            notificationGranted = false
        case .notDetermined:
            notificationStatusLabel = "待授权"
            notificationGranted = false
        @unknown default:
            notificationStatusLabel = "未知"
            notificationGranted = false
        }
    }
}
