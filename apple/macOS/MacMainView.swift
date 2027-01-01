import AppKit
import Foundation
import ServiceManagement
import SwiftUI

struct MacMainView: View {
    @ObservedObject var store: MailDockStore
    @ObservedObject var commandBus: MacCommandBus
    @ObservedObject var floatingController: MacFloatingNotificationController

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.openWindow) private var openWindow

    @State private var workspace: WorkspaceMode = .mail
    @State private var moreFoldersExpanded: Bool = false
    @State private var collapsedProviderGroups: Set<ProviderGroupId> = []
    @State private var focusSearchToken: Int = 0

    @State private var composeMode: ComposeMode? = nil
    @State private var showAddAccount: Bool = false
    @State private var addAccountPreset: FfiProviderKind? = nil
    @State private var editingAccount: FfiAccountSummary? = nil
    @State private var accountPendingDelete: FfiAccountSummary? = nil
    @State private var showSettings: Bool = false
    @State private var showTransfer: Bool = false

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private var sidebarBackground: Color {
        colorScheme == .dark
            ? Color(mailDockHex: "#12151B")
            : Color(mailDockHex: "#F1EFEA")
    }

    private var hasActiveModal: Bool {
        composeMode != nil
            || showAddAccount
            || editingAccount != nil
            || showSettings
            || showTransfer
            || accountPendingDelete != nil
    }

    private var totalVaultCount: UInt32 {
        store.accounts.reduce(0) { $0 + $1.vaultEntryCount }
    }

    private var groupedAccounts: [(group: ProviderGroupId, accounts: [FfiAccountSummary])] {
        ProviderGroupId.allCases.compactMap { group in
            let matches = store.accounts.filter { group.contains($0.provider) }
            guard !matches.isEmpty else { return nil }
            return (group, matches)
        }
    }

    private let secondaryFolders: [FfiFolderKind] = [.junk, .sent, .drafts, .trash]

    var body: some View {
        ZStack(alignment: .bottom) {
            HStack(spacing: 0) {
                sidebar
                    .frame(width: 240)
                Divider()
                workspaceContent
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .background(palette.canvasBackground)

            if let toast = store.toast {
                toastPill(toast)
                    .padding(.bottom, 18)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .allowsHitTesting(false)
            }
        }
        .animation(.easeOut(duration: 0.18), value: store.toast?.id)
        .onAppear {
            commandBus.registerOpenMainWindow {
                openWindow(id: "main")
            }
            commandBus.isModalPresented = hasActiveModal
            if let pending = commandBus.pendingCommand {
                handleCommand(pending)
            }
        }
        .onChange(of: hasActiveModal) { _, active in
            commandBus.isModalPresented = active
        }
        .onChange(of: commandBus.pendingCommand) { _, envelope in
            if let envelope {
                handleCommand(envelope)
            }
        }
        .onChange(of: store.activeFolder) { _, folder in
            if folder != .inbox {
                moreFoldersExpanded = true
            }
        }
        .sheet(item: $composeMode) { mode in
            ComposeSheetView(
                store: store,
                mode: mode,
                initialAccountId: store.viewScope.queryAccountId
            )
        }
        .sheet(isPresented: $showAddAccount) {
            AccountEditorSheet(
                store: store,
                editingAccount: nil,
                initialPreset: addAccountPreset
            )
        }
        .sheet(item: $editingAccount) { account in
            AccountEditorSheet(
                store: store,
                editingAccount: account
            )
        }
        .sheet(isPresented: $showSettings) {
            NavigationStack {
                SettingsHubView(
                    store: store,
                    onOpenTransfer: {
                        showSettings = false
                        Task { @MainActor in
                            try? await Task.sleep(nanoseconds: 250_000_000)
                            showTransfer = true
                        }
                    }
                ) {
                    MacSettingsPlatformExtrasSection(
                        store: store,
                        floatingController: floatingController,
                        onOpenMessage: { messageId in
                            commandBus.bringMainWindowToFront()
                            commandBus.send(.openMessage(messageId))
                        }
                    )
                }
                .navigationTitle("设置")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("完成") {
                            showSettings = false
                        }
                    }
                }
            }
            .frame(minWidth: 620, minHeight: 640)
            .preferredColorScheme(MailDock_macOS.preferredColorScheme(for: store.settings?.theme))
        }
        .sheet(isPresented: $showTransfer) {
            NavigationStack {
                TransferHubView(store: store)
                    .navigationTitle("跨端加密同步")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("关闭") {
                                showTransfer = false
                            }
                        }
                    }
            }
            .frame(minWidth: 560, minHeight: 600)
            .preferredColorScheme(MailDock_macOS.preferredColorScheme(for: store.settings?.theme))
        }
        .confirmationDialog(
            "删除邮箱「\(accountPendingDelete?.label ?? "")」？",
            isPresented: Binding(
                get: { accountPendingDelete != nil },
                set: { presented in
                    if !presented { accountPendingDelete = nil }
                }
            ),
            titleVisibility: .visible
        ) {
            Button("确认删除", role: .destructive) {
                if let account = accountPendingDelete {
                    accountPendingDelete = nil
                    Task {
                        do {
                            try await store.deleteAccount(account.id)
                        } catch {
                            store.showToast(friendlyError(error), isError: true)
                        }
                    }
                }
            }
            Button("取消", role: .cancel) {
                accountPendingDelete = nil
            }
        } message: {
            Text("仅移除本机缓存邮件与密钥，不会影响服务器邮件。")
        }
    }

    // MARK: - Left Sidebar (240pt)

    private var sidebar: some View {
        VStack(spacing: 0) {
            sidebarBrandHeader
            Divider()

            // Primary Compose CTA
            Button {
                composeMode = .new
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "square.and.pencil")
                        .font(.subheadline.weight(.semibold))
                    Text("写邮件")
                        .font(.subheadline.weight(.semibold))
                    Spacer()
                    Text("⌘N")
                        .font(.system(size: 10.5, weight: .medium, design: .monospaced))
                        .padding(.horizontal, 5)
                        .padding(.vertical, 2)
                        .background(palette.onAccent.opacity(0.16), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                }
                .padding(.horizontal, 12)
                .frame(height: 36)
                .background(palette.accent, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .foregroundStyle(palette.onAccent)
            }
            .buttonStyle(.plain)
            .padding(.horizontal, 12)
            .padding(.top, 12)
            .padding(.bottom, 10)

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    primaryNavSection
                    secondaryFoldersSection
                    Divider().opacity(0.6)
                    workspaceSection
                    Divider().opacity(0.6)
                    mailboxSourcesSection
                }
                .padding(.horizontal, 10)
                .padding(.bottom, 12)
            }

            Divider()
            sidebarFooterBar
        }
        .background(sidebarBackground)
    }

    private var sidebarBrandHeader: some View {
        HStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 7, style: .continuous)
                    .fill(palette.accent)
                    .frame(width: 24, height: 24)
                Image(systemName: "envelope.fill")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(palette.onAccent)
            }

            Text("MailDock")
                .font(.headline.weight(.bold))
                .foregroundStyle(.primary)

            Spacer()

            Button {
                Task { await store.syncAllInbox(silent: false) }
            } label: {
                HStack(spacing: 4) {
                    MacSpinningRefreshIcon(isSpinning: store.isSyncing)
                        .font(.caption.weight(.semibold))
                    Text("刷新")
                        .font(.caption.weight(.medium))
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(Color.primary.opacity(0.05), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
            }
            .buttonStyle(.plain)
            .foregroundStyle(store.isSyncing ? palette.accent : Color.secondary)
            .disabled(store.isSyncing || !store.hasEnabledAccounts)
            .help("立即同步所有邮箱 (⌥⌘R)")
        }
        .padding(.horizontal, 12)
        .frame(height: 48)
    }

    private var primaryNavSection: some View {
        let isInboxActive = workspace == .mail && store.quickView == .folder && store.activeFolder == .inbox
        let isUnreadActive = workspace == .mail && store.quickView == .unread
        let isStarredActive = workspace == .mail && store.quickView == .starred

        return VStack(spacing: 2) {
            MacSidebarNavRow(
                title: folderLabel(.inbox),
                systemImage: folderSystemImage(.inbox),
                badgeCount: store.folderCounts.inboxUnread,
                isSelected: isInboxActive,
                isRecessed: false,
                palette: palette
            ) {
                workspace = .mail
                store.setFolder(.inbox)
            }

            MacSidebarNavRow(
                title: "所有未读",
                systemImage: "envelope.badge",
                badgeCount: store.folderCounts.allUnread,
                isSelected: isUnreadActive,
                isRecessed: false,
                palette: palette
            ) {
                workspace = .mail
                store.setQuickView(.unread)
            }

            MacSidebarNavRow(
                title: "星标邮件",
                systemImage: isStarredActive ? "star.fill" : "star",
                badgeCount: store.folderCounts.starred,
                isSelected: isStarredActive,
                isRecessed: false,
                iconTintOverride: isStarredActive ? Color.orange : nil,
                palette: palette
            ) {
                workspace = .mail
                store.setQuickView(.starred)
            }
        }
    }

    private var secondaryFoldersSection: some View {
        VStack(alignment: .leading, spacing: 2) {
            Button {
                withAnimation(.easeOut(duration: 0.15)) {
                    moreFoldersExpanded.toggle()
                }
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: moreFoldersExpanded ? "chevron.down" : "chevron.right")
                        .font(.system(size: 9, weight: .semibold))
                        .frame(width: 12)
                    Text("更多文件夹")
                        .font(.caption.weight(.medium))
                    Spacer()
                }
                .foregroundStyle(.secondary)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if moreFoldersExpanded {
                ForEach(secondaryFolders) { folder in
                    let isSelected = workspace == .mail && store.quickView == .folder && store.activeFolder == folder
                    let count: UInt32 = (folder == .junk)
                        ? store.folderCounts.junkUnread
                        : store.folderCounts.count(for: folder)

                    MacSidebarNavRow(
                        title: folderLabel(folder),
                        systemImage: folderSystemImage(folder),
                        badgeCount: count,
                        isSelected: isSelected,
                        isRecessed: true,
                        palette: palette
                    ) {
                        workspace = .mail
                        store.setFolder(folder)
                    }
                }
            }
        }
    }

    private var workspaceSection: some View {
        VStack(spacing: 2) {
            MacSidebarNavRow(
                title: WorkspaceMode.vault.label,
                systemImage: WorkspaceMode.vault.systemImage,
                badgeCount: totalVaultCount,
                isSelected: workspace == .vault,
                isRecessed: false,
                palette: palette
            ) {
                workspace = .vault
            }

            MacSidebarNavRow(
                title: WorkspaceMode.files.label,
                systemImage: WorkspaceMode.files.systemImage,
                badgeCount: 0,
                isSelected: workspace == .files,
                isRecessed: false,
                palette: palette
            ) {
                workspace = .files
            }
        }
    }

    private var mailboxSourcesSection: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text("邮箱")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.primary)
                Spacer()
                Button {
                    addAccountPreset = nil
                    showAddAccount = true
                } label: {
                    Image(systemName: "plus")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 22, height: 22)
                        .background(Color.primary.opacity(0.05), in: RoundedRectangle(cornerRadius: 5, style: .continuous))
                }
                .buttonStyle(.plain)
                .help("添加邮箱账号")
            }
            .padding(.horizontal, 8)
            .padding(.bottom, 2)

            // All Mailboxes
            MacSidebarMailboxRow(
                title: "全部邮箱",
                unreadCount: store.globalFolderCounts.inboxUnread,
                isSelected: workspace == .mail && store.viewScope == .all,
                isBold: true,
                palette: palette,
                leadingIcon: {
                    Image(systemName: "tray.2.fill")
                        .font(.caption)
                        .foregroundStyle(store.viewScope == .all ? palette.accent : Color.secondary)
                        .frame(width: 16)
                }
            ) {
                workspace = .mail
                store.setScope(.all)
            }

            if store.accounts.isEmpty {
                Button {
                    addAccountPreset = nil
                    showAddAccount = true
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "plus.circle")
                            .font(.caption)
                        Text("添加第一个邮箱")
                            .font(.caption.weight(.medium))
                    }
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .strokeBorder(style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
                            .foregroundStyle(palette.subtleBorder)
                    )
                }
                .buttonStyle(.plain)
                .padding(.top, 4)
            } else {
                ForEach(groupedAccounts, id: \.group) { entry in
                    let isCollapsed = collapsedProviderGroups.contains(entry.group)
                    let groupUnread = entry.accounts.reduce(UInt32(0)) { $0 + $1.unreadCount }
                    let isGroupSelected = workspace == .mail && store.viewScope == .provider(entry.group)

                    VStack(alignment: .leading, spacing: 2) {
                        // Bold Provider Group Header
                        ZStack(alignment: .leading) {
                            if isGroupSelected {
                                RoundedRectangle(cornerRadius: 8, style: .continuous)
                                    .fill(palette.accentSoft)
                                RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                                    .fill(palette.accent)
                                    .frame(width: 3, height: 18)
                            }

                            HStack(spacing: 6) {
                                Button {
                                    withAnimation(.easeOut(duration: 0.14)) {
                                        if isCollapsed {
                                            collapsedProviderGroups.remove(entry.group)
                                        } else {
                                            collapsedProviderGroups.insert(entry.group)
                                        }
                                    }
                                } label: {
                                    Image(systemName: isCollapsed ? "chevron.right" : "chevron.down")
                                        .font(.system(size: 9, weight: .bold))
                                        .foregroundStyle(.secondary)
                                        .frame(width: 14, height: 20)
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)

                                Button {
                                    workspace = .mail
                                    store.setScope(.provider(entry.group))
                                } label: {
                                    HStack(spacing: 6) {
                                        Text(entry.group.glyph)
                                            .font(.system(size: 9, weight: .bold, design: .monospaced))
                                            .padding(.horizontal, 4)
                                            .padding(.vertical, 2)
                                            .background(entry.group.tint.opacity(0.16), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                                            .foregroundStyle(entry.group.tint)

                                        Text(entry.group.label)
                                            .font(.subheadline.weight(.bold))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)

                                        Spacer(minLength: 4)

                                        if groupUnread > 0 {
                                            MacSidebarCountPill(
                                                count: groupUnread,
                                                highlighted: isGroupSelected,
                                                palette: palette
                                            )
                                        }
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.leading, 6)
                            .padding(.trailing, 8)
                            .padding(.vertical, 5)
                        }

                        if !isCollapsed {
                            ForEach(entry.accounts) { account in
                                accountRow(account)
                            }
                        }
                    }
                    .padding(.top, 2)
                }
            }
        }
    }

    @ViewBuilder
    private func accountRow(_ account: FfiAccountSummary) -> some View {
        let isSelected = workspace == .mail && store.viewScope == .account(account.id)
        let isSyncing = store.syncingAccountIds.contains(account.id)
        let hasError = !(store.syncErrors[account.id] ?? account.lastError ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .isEmpty

        MacSidebarMailboxRow(
            title: account.label,
            unreadCount: account.unreadCount,
            isSelected: isSelected,
            isBold: true,
            isDimmed: !account.enabled,
            leadingPadding: 22,
            palette: palette,
            leadingIcon: {
                Circle()
                    .fill(Color(mailDockHex: account.color))
                    .frame(width: 8, height: 8)
            },
            trailingAccessory: {
                HStack(spacing: 4) {
                    if isSyncing {
                        ProgressView()
                            .controlSize(.mini)
                    } else if hasError {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .font(.caption2)
                            .foregroundStyle(.orange)
                            .help(store.syncErrors[account.id] ?? account.lastError ?? "同步失败")
                    }
                }
            }
        ) {
            workspace = .mail
            store.setScope(.account(account.id))
        }
        .contextMenu {
            Button {
                Task { await store.syncAccount(account.id, folder: store.effectiveSyncFolder) }
            } label: {
                Label("立即同步", systemImage: "arrow.clockwise")
            }
            .disabled(!account.enabled || isSyncing)

            Button {
                editingAccount = account
            } label: {
                Label("编辑邮箱", systemImage: "pencil")
            }

            Divider()

            Button(role: .destructive) {
                accountPendingDelete = account
            } label: {
                Label("删除邮箱", systemImage: "trash")
            }
        }
    }

    private var sidebarFooterBar: some View {
        let proxyOn = store.settings?.proxyEnabled == true
        let currentTheme = store.settings?.theme ?? .system
        let themeIcon: String = {
            switch currentTheme {
            case .system: return "desktopcomputer"
            case .light: return "sun.max"
            case .dark: return "moon"
            }
        }()

        return HStack(spacing: 6) {
            Button {
                showSettings = true
            } label: {
                HStack(spacing: 5) {
                    Circle()
                        .fill(proxyOn ? Color.green : Color.secondary.opacity(0.45))
                        .frame(width: 7, height: 7)
                    Text(proxyOn ? "代理已启用" : "直连模式")
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .padding(.horizontal, 7)
                .padding(.vertical, 4)
                .background(Color.primary.opacity(0.05), in: Capsule())
            }
            .buttonStyle(.plain)
            .help("点击配置网络代理")

            Spacer(minLength: 4)

            Button {
                showTransfer = true
            } label: {
                Image(systemName: "qrcode")
                    .font(.caption.weight(.medium))
                    .frame(width: 26, height: 26)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .help("跨端同步")

            Button {
                cycleTheme(from: currentTheme)
            } label: {
                Image(systemName: themeIcon)
                    .font(.caption.weight(.medium))
                    .frame(width: 26, height: 26)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .help("切换外观：\(themeModeLabel(currentTheme))")

            Button {
                showSettings = true
            } label: {
                Image(systemName: "gearshape")
                    .font(.caption.weight(.medium))
                    .frame(width: 26, height: 26)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .help("设置 (⌘,)")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
    }

    // MARK: - Workspace Content (Collapsible Right Detail Pane -> Full-Width Message List)

    @ViewBuilder
    private var workspaceContent: some View {
        switch workspace {
        case .mail:
            if store.selectedMessageId == nil {
                MacMessageListView(
                    store: store,
                    commandBus: commandBus,
                    isFullWidth: true,
                    focusSearchToken: focusSearchToken,
                    onReply: { composeMode = .reply($0) },
                    onReplyAll: { composeMode = .replyAll($0) },
                    onForward: { composeMode = .forward($0) },
                    onAddAccount: { preset in
                        addAccountPreset = preset
                        showAddAccount = true
                    },
                    onEditAccount: { editingAccount = $0 },
                    onOpenTransfer: { showTransfer = true }
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                HStack(spacing: 0) {
                    MacMessageListView(
                        store: store,
                        commandBus: commandBus,
                        isFullWidth: false,
                        focusSearchToken: focusSearchToken,
                        onReply: { composeMode = .reply($0) },
                        onReplyAll: { composeMode = .replyAll($0) },
                        onForward: { composeMode = .forward($0) },
                        onAddAccount: { preset in
                            addAccountPreset = preset
                            showAddAccount = true
                        },
                        onEditAccount: { editingAccount = $0 },
                        onOpenTransfer: { showTransfer = true }
                    )
                    .frame(width: 360)

                    Divider()

                    MessageDetailView(
                        store: store,
                        onReply: { composeMode = .reply($0) },
                        onReplyAll: { composeMode = .replyAll($0) },
                        onForward: { composeMode = .forward($0) },
                        onClose: { store.closeDetail() }
                    )
                    .frame(minWidth: 340, maxWidth: .infinity, maxHeight: .infinity)
                    .background(palette.cardSurface)
                }
            }

        case .vault:
            VStack(spacing: 0) {
                workspaceHeader(title: "账号库", subtitle: "管理各邮箱关联的服务凭据、随机别名与加密笔记")
                Divider()
                VaultHubView(store: store)
            }
            .background(palette.canvasBackground)

        case .files:
            VStack(spacing: 0) {
                workspaceHeader(title: "文件中心", subtitle: "统一浏览与管理所有邮件附件及本地缓存")
                Divider()
                FilesHubView(store: store)
            }
            .background(palette.canvasBackground)
        }
    }

    private func workspaceHeader(title: String, subtitle: String) -> some View {
        HStack(spacing: 10) {
            Text(title)
                .font(.headline.weight(.semibold))
            Text(subtitle)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Spacer()
        }
        .padding(.horizontal, 20)
        .frame(height: 48)
        .background(palette.cardSurface.opacity(colorScheme == .dark ? 0.65 : 0.9))
    }

    // MARK: - Bottom-Center Toast Pill

    private func toastPill(_ toast: ToastFeedback) -> some View {
        HStack(spacing: 8) {
            Image(systemName: toast.isError ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
                .font(.caption.weight(.semibold))
                .foregroundStyle(toast.isError ? Color.red : palette.accent)
            Text(toast.message)
                .font(.caption.weight(.medium))
                .foregroundStyle(.primary)
                .lineLimit(2)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
        .mailDockGlass(cornerRadius: 20, tint: toast.isError ? .red : palette.accent)
    }

    // MARK: - Command Dispatch

    private func handleCommand(_ envelope: MacCommandEnvelope) {
        commandBus.consume(envelope.id)

        switch envelope.command {
        case .compose:
            composeMode = .new
        case .reply:
            if let detail = store.selectedDetail {
                composeMode = .reply(detail)
            }
        case .replyAll:
            if let detail = store.selectedDetail {
                composeMode = .replyAll(detail)
            }
        case .forward:
            if let detail = store.selectedDetail {
                composeMode = .forward(detail)
            }
        case .focusSearch:
            workspace = .mail
            focusSearchToken &+= 1
        case .refreshSync:
            if store.hasEnabledAccounts {
                Task { await store.syncAllInbox(silent: false) }
            }
        case .copyCurrentOtp:
            let code = store.selectedDetail?.summary.otpCode
                ?? store.messages.first(where: { $0.id == store.selectedMessageId })?.otpCode
            if let code, !code.isEmpty {
                copyToSystemPasteboard(code)
                store.showToast("已复制验证码 \(code)")
            }
        case .openSettings:
            showSettings = true
        case .closeDetail:
            if store.selectedMessageId != nil {
                store.closeDetail()
            }
        case .switchWorkspace(let nextWorkspace):
            workspace = nextWorkspace
        case .openMessage(let messageId):
            workspace = .mail
            store.selectMessage(messageId, darkMode: colorScheme == .dark)
        }
    }

    private func cycleTheme(from current: FfiThemeMode) {
        let next: FfiThemeMode
        switch current {
        case .system: next = .light
        case .light: next = .dark
        case .dark: next = .system
        }
        Task {
            let ok = await store.updateSettings(.patch(theme: next))
            if ok {
                store.showToast("外观已切换为「\(themeModeLabel(next))」")
            }
        }
    }
}

// MARK: - macOS Settings Platform Extras (SMAppService + Menu Bar + Demo Popup)

private struct MacSettingsPlatformExtrasSection: View {
    @ObservedObject var store: MailDockStore
    @ObservedObject var floatingController: MacFloatingNotificationController
    let onOpenMessage: (String) -> Void

    @State private var launchOnStartupEnabled: Bool = false

    var body: some View {
        Section("macOS 桌面行为") {
            Toggle(
                "开机登录自动启动",
                isOn: Binding(
                    get: { launchOnStartupEnabled },
                    set: { nextValue in
                        updateLaunchOnStartup(nextValue)
                    }
                )
            )

            Toggle(
                "关闭主窗口后保持菜单栏后台运行",
                isOn: Binding(
                    get: { store.settings?.closeToTray ?? true },
                    set: { enabled in
                        Task {
                            let ok = await store.updateSettings(.patch(closeToTray: enabled))
                            if ok {
                                store.showToast(
                                    enabled
                                        ? "关闭主窗口后将保留菜单栏后台同步"
                                        : "关闭主窗口后将直接退出应用"
                                )
                            }
                        }
                    }
                )
            )

            Button {
                let shown = floatingController.showDemoNotification(
                    store: store,
                    onOpenMessage: onOpenMessage
                )
                if !shown {
                    store.showToast("当前环境无法展示测试浮窗", isError: true)
                }
            } label: {
                Label("发送测试右下角浮窗", systemImage: "macwindow.badge.plus")
            }
        }
        .onAppear {
            syncLoginItemState()
        }
    }

    private func syncLoginItemState() {
        if MacTestEnvironment.isRunningTests {
            launchOnStartupEnabled = store.settings?.launchOnStartup ?? false
            return
        }
        launchOnStartupEnabled = SMAppService.mainApp.status == .enabled
    }

    private func updateLaunchOnStartup(_ enable: Bool) {
        guard !MacTestEnvironment.isRunningTests else {
            launchOnStartupEnabled = enable
            return
        }
        do {
            if enable {
                if SMAppService.mainApp.status != .enabled {
                    try SMAppService.mainApp.register()
                }
            } else {
                if SMAppService.mainApp.status == .enabled {
                    try SMAppService.mainApp.unregister()
                }
            }
            launchOnStartupEnabled = enable
            Task {
                _ = await store.updateSettings(.patch(launchOnStartup: enable))
                store.showToast(enable ? "已开启开机登录自动启动" : "已关闭开机登录自动启动")
            }
        } catch {
            launchOnStartupEnabled = SMAppService.mainApp.status == .enabled
            store.showToast(
                "开机启动设置失败：\(friendlyError(error))",
                isError: true
            )
        }
    }
}

// MARK: - Sidebar Helper Views

private struct MacSidebarNavRow: View {
    let title: String
    let systemImage: String
    let badgeCount: UInt32
    let isSelected: Bool
    let isRecessed: Bool
    var iconTintOverride: Color? = nil
    let palette: MailDockThemePalette
    let action: () -> Void

    @State private var isHovered: Bool = false

    var body: some View {
        Button(action: action) {
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .fill(
                        isSelected
                            ? palette.accentSoft
                            : (isHovered ? Color.primary.opacity(0.05) : Color.clear)
                    )

                if isSelected {
                    RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                        .fill(palette.accent)
                        .frame(width: 3, height: 18)
                }

                HStack(spacing: 9) {
                    Image(systemName: systemImage)
                        .font(isRecessed ? .caption : .subheadline)
                        .foregroundStyle(
                            iconTintOverride
                                ?? (isSelected ? palette.accent : (isRecessed ? Color.secondary : Color.primary.opacity(0.75)))
                        )
                        .frame(width: 18)

                    Text(title)
                        .font(
                            isRecessed
                                ? .caption.weight(isSelected ? .semibold : .regular)
                                : .subheadline.weight(isSelected ? .semibold : .medium)
                        )
                        .foregroundStyle(
                            isSelected ? Color.primary : (isRecessed ? Color.secondary : Color.primary.opacity(0.88))
                        )
                        .lineLimit(1)

                    Spacer(minLength: 4)

                    if badgeCount > 0 {
                        MacSidebarCountPill(
                            count: badgeCount,
                            highlighted: isSelected,
                            palette: palette
                        )
                    }
                }
                .padding(.leading, isRecessed ? 18 : 10)
                .padding(.trailing, 8)
                .padding(.vertical, isRecessed ? 5 : 6)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .onHover { hovering in
            isHovered = hovering
        }
    }
}

fileprivate struct MacSidebarMailboxRow<LeadingIcon: View, TrailingAccessory: View>: View {
    let title: String
    let unreadCount: UInt32
    let isSelected: Bool
    let isBold: Bool
    var isDimmed: Bool = false
    var leadingPadding: CGFloat = 10
    let palette: MailDockThemePalette
    let leadingIcon: () -> LeadingIcon
    let trailingAccessory: () -> TrailingAccessory
    let action: () -> Void

    @State private var isHovered: Bool = false

    init(
        title: String,
        unreadCount: UInt32,
        isSelected: Bool,
        isBold: Bool = true,
        isDimmed: Bool = false,
        leadingPadding: CGFloat = 10,
        palette: MailDockThemePalette,
        @ViewBuilder leadingIcon: @escaping () -> LeadingIcon,
        @ViewBuilder trailingAccessory: @escaping () -> TrailingAccessory,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.unreadCount = unreadCount
        self.isSelected = isSelected
        self.isBold = isBold
        self.isDimmed = isDimmed
        self.leadingPadding = leadingPadding
        self.palette = palette
        self.leadingIcon = leadingIcon
        self.trailingAccessory = trailingAccessory
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .fill(
                        isSelected
                            ? palette.accentSoft
                            : (isHovered ? Color.primary.opacity(0.05) : Color.clear)
                    )

                if isSelected {
                    RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                        .fill(palette.accent)
                        .frame(width: 3, height: 18)
                }

                HStack(spacing: 8) {
                    leadingIcon()

                    Text(title)
                        .font(.subheadline.weight(isBold ? .semibold : .medium))
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    Spacer(minLength: 4)

                    trailingAccessory()

                    if unreadCount > 0 {
                        MacSidebarCountPill(
                            count: unreadCount,
                            highlighted: isSelected,
                            palette: palette
                        )
                    }
                }
                .padding(.leading, leadingPadding)
                .padding(.trailing, 8)
                .padding(.vertical, 6)
            }
            .opacity(isDimmed ? 0.5 : 1.0)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .onHover { hovering in
            isHovered = hovering
        }
    }
}

extension MacSidebarMailboxRow where TrailingAccessory == EmptyView {
    fileprivate init(
        title: String,
        unreadCount: UInt32,
        isSelected: Bool,
        isBold: Bool = true,
        isDimmed: Bool = false,
        leadingPadding: CGFloat = 10,
        palette: MailDockThemePalette,
        @ViewBuilder leadingIcon: @escaping () -> LeadingIcon,
        action: @escaping () -> Void
    ) {
        self.init(
            title: title,
            unreadCount: unreadCount,
            isSelected: isSelected,
            isBold: isBold,
            isDimmed: isDimmed,
            leadingPadding: leadingPadding,
            palette: palette,
            leadingIcon: leadingIcon,
            trailingAccessory: { EmptyView() },
            action: action
        )
    }
}

private struct MacSidebarCountPill: View {
    let count: UInt32
    let highlighted: Bool
    let palette: MailDockThemePalette

    var body: some View {
        Text(count > 99 ? "99+" : "\(count)")
            .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
            .monospacedDigit()
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(
                highlighted ? palette.accent : palette.accentSoft,
                in: Capsule()
            )
            .foregroundStyle(highlighted ? palette.onAccent : palette.accent)
            .fixedSize()
    }
}

private struct MacSpinningRefreshIcon: View {
    let isSpinning: Bool
    @State private var rotationDegrees: Double = 0

    var body: some View {
        Image(systemName: "arrow.clockwise")
            .rotationEffect(.degrees(rotationDegrees))
            .onAppear {
                if isSpinning {
                    startSpinning()
                }
            }
            .onChange(of: isSpinning) { _, spinning in
                if spinning {
                    startSpinning()
                } else {
                    withAnimation(.easeOut(duration: 0.2)) {
                        rotationDegrees = 0
                    }
                }
            }
    }

    private func startSpinning() {
        rotationDegrees = 0
        withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) {
            rotationDegrees = 360
        }
    }
}
