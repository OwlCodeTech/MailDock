import Foundation
import SwiftUI
import UIKit
import UserNotifications

private enum IPadRootSheet: Identifiable {
    case compose(ComposeMode, String?)
    case addAccount(FfiProviderKind?)
    case editAccount(FfiAccountSummary)
    case transfer
    case settings

    var id: String {
        switch self {
        case .compose(let mode, let accountId):
            return "compose-\(mode.id)-\(accountId ?? "auto")"
        case .addAccount(let preset):
            return "add-account-\(preset.map { String(describing: $0) } ?? "default")"
        case .editAccount(let account):
            return "edit-account-\(account.id)"
        case .transfer:
            return "transfer"
        case .settings:
            return "settings"
        }
    }
}

struct IPadRootView: View {
    @ObservedObject var store: MailDockStore
    @ObservedObject var coordinator: IPadAppCoordinator
    @ObservedObject var commandBus: IPadCommandBus

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var columnVisibility: NavigationSplitViewVisibility = .automatic
    @State private var workspace: WorkspaceMode = .mail
    @State private var searchFocusTrigger: Int = 0
    @State private var activeSheet: IPadRootSheet? = nil
    @State private var pendingSheetAfterDismiss: IPadRootSheet? = nil

    private let secondaryFolders: [FfiFolderKind] = [.junk, .sent, .drafts, .trash]

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private var compactDetailPresented: Binding<Bool> {
        Binding(
            get: { workspace == .mail && store.selectedMessageId != nil },
            set: { isPresented in
                if !isPresented {
                    store.closeDetail()
                }
            }
        )
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            NavigationSplitView(columnVisibility: $columnVisibility) {
                sidebarView
                    .navigationSplitViewColumnWidth(min: 244, ideal: 272, max: 312)
                    .navigationTitle("MailDock")
                    .navigationBarTitleDisplayMode(.inline)
            } detail: {
                mainWorkspaceView
            }
            .navigationSplitViewStyle(.balanced)

            if let toast = store.toast {
                toastPill(toast)
                    .padding(.horizontal, 20)
                    .padding(.bottom, 22)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .allowsHitTesting(false)
            }
        }
        .tint(palette.accent)
        .animation(.easeInOut(duration: 0.2), value: store.toast?.id)
        .onAppear {
            if let event = commandBus.latestEvent {
                handleCommandEvent(event)
            }
        }
        .onChange(of: commandBus.latestEvent) { _, event in
            if let event {
                handleCommandEvent(event)
            }
        }
        .sheet(item: $activeSheet, onDismiss: {
            if let next = pendingSheetAfterDismiss {
                pendingSheetAfterDismiss = nil
                activeSheet = next
            }
        }) { sheet in
            sheetContent(for: sheet)
                .tint(palette.accent)
                .preferredColorScheme(MailDock_iPad.preferredColorScheme(for: store.settings?.theme))
        }
    }

    // MARK: - Sidebar

    private var sidebarView: some View {
        VStack(spacing: 0) {
            sidebarHeader
            Divider()

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    quickViewsSection
                    secondaryFoldersSection
                    workspacesSection
                    mailboxSourcesSection
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 14)
            }

            Divider()
            sidebarFooter
        }
        .background(palette.canvasBackground)
    }

    private var sidebarHeader: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(palette.accentSoft)
                    .frame(width: 34, height: 34)
                    .overlay {
                        Image(systemName: "envelope.badge.shield.half.filled")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(palette.accent)
                    }

                VStack(alignment: .leading, spacing: 1) {
                    Text("MailDock")
                        .font(.headline.weight(.bold))
                    Text(sidebarSyncSubtitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Spacer()
            }

            HStack(spacing: 8) {
                Button {
                    openCompose(.new, accountId: store.viewScope.queryAccountId)
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "square.and.pencil")
                            .font(.subheadline.weight(.semibold))
                        Text("写邮件")
                            .font(.subheadline.weight(.semibold))
                        Spacer(minLength: 4)
                        Text("⌘N")
                            .font(.caption2.monospaced())
                            .opacity(0.78)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .frame(maxWidth: .infinity)
                    .background(palette.accent, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .foregroundStyle(palette.onAccent)
                }
                .buttonStyle(.plain)
                .hoverEffect(.automatic)

                Button {
                    Task { await store.syncCurrentScope(silent: false) }
                } label: {
                    Group {
                        if store.isSyncing {
                            ProgressView()
                                .controlSize(.small)
                        } else {
                            Image(systemName: "arrow.clockwise")
                                .font(.subheadline.weight(.semibold))
                        }
                    }
                    .frame(width: 38, height: 38)
                    .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .strokeBorder(palette.subtleBorder, lineWidth: 0.75)
                    }
                }
                .buttonStyle(.plain)
                .disabled(store.isSyncing)
                .hoverEffect(.automatic)
                .accessibilityLabel("刷新同步")
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
    }

    private var sidebarSyncSubtitle: String {
        if store.isSyncing {
            return "正在同步邮箱…"
        }
        if let lastSyncAt = store.lastSyncAt, lastSyncAt > 0 {
            return "已同步 · \(formatRelativeTime(lastSyncAt))"
        }
        return store.accounts.isEmpty ? "尚未添加邮箱" : "\(store.accounts.count) 个邮箱已连接"
    }

    private var quickViewsSection: some View {
        VStack(alignment: .leading, spacing: 3) {
            sidebarNavRow(
                title: folderLabel(.inbox),
                systemImage: folderSystemImage(.inbox),
                badgeCount: store.folderCounts.inboxUnread,
                badgeAccent: true,
                isActive: workspace == .mail && store.quickView == .folder && store.activeFolder == .inbox
            ) {
                workspace = .mail
                store.setFolder(.inbox)
            }

            sidebarNavRow(
                title: "所有未读",
                systemImage: QuickViewMode.unread.systemImage,
                badgeCount: store.folderCounts.allUnread,
                badgeAccent: true,
                isActive: workspace == .mail && store.quickView == .unread
            ) {
                workspace = .mail
                store.setQuickView(.unread)
            }

            sidebarNavRow(
                title: "星标邮件",
                systemImage: QuickViewMode.starred.systemImage,
                badgeCount: store.folderCounts.starred,
                badgeAccent: false,
                isActive: workspace == .mail && store.quickView == .starred
            ) {
                workspace = .mail
                store.setQuickView(.starred)
            }
        }
    }

    private var secondaryFoldersSection: some View {
        VStack(alignment: .leading, spacing: 3) {
            sectionTitle("文件夹")

            ForEach(secondaryFolders) { folder in
                let unread = store.folderCounts.unreadCount(for: folder)
                let total = store.folderCounts.count(for: folder)
                let displayBadge: UInt32 = (folder == .junk && unread > 0) ? unread : total
                let useAccentBadge = (folder == .junk && unread > 0) || (folder == .trash && unread > 0)

                sidebarNavRow(
                    title: folderLabel(folder),
                    systemImage: folderSystemImage(folder),
                    badgeCount: displayBadge,
                    badgeAccent: useAccentBadge,
                    isActive: workspace == .mail && store.quickView == .folder && store.activeFolder == folder
                ) {
                    workspace = .mail
                    store.setFolder(folder)
                }
            }
        }
    }

    private var workspacesSection: some View {
        VStack(alignment: .leading, spacing: 3) {
            sectionTitle("工作区")

            sidebarNavRow(
                title: WorkspaceMode.vault.label,
                systemImage: WorkspaceMode.vault.systemImage,
                badgeCount: 0,
                badgeAccent: false,
                isActive: workspace == .vault
            ) {
                workspace = .vault
            }

            sidebarNavRow(
                title: WorkspaceMode.files.label,
                systemImage: WorkspaceMode.files.systemImage,
                badgeCount: 0,
                badgeAccent: false,
                isActive: workspace == .files
            ) {
                workspace = .files
            }
        }
    }

    private var mailboxSourcesSection: some View {
        let groupedProviders = ProviderGroupId.allCases.filter { group in
            store.accounts.contains { group.contains($0.provider) }
        }

        return VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text("邮箱")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.secondary)
                    .padding(.leading, 8)
                Spacer()
                Button {
                    activeSheet = .addAccount(nil)
                } label: {
                    Image(systemName: "plus")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(palette.accent)
                        .frame(width: 24, height: 24)
                        .background(palette.accentSoft, in: Circle())
                }
                .buttonStyle(.plain)
                .hoverEffect(.automatic)
                .accessibilityLabel("添加邮箱账号")
            }
            .padding(.bottom, 2)

            // All Mailboxes source row (bold)
            sidebarSourceRow(
                isActive: workspace == .mail && store.viewScope == .all,
                action: {
                    workspace = .mail
                    store.setScope(.all)
                }
            ) {
                Image(systemName: "tray.2.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(workspace == .mail && store.viewScope == .all ? palette.accent : .secondary)
                    .frame(width: 22)
                Text("全部邮箱")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(.primary)
                Spacer(minLength: 6)
                if store.globalFolderCounts.allUnread > 0 {
                    unreadBadge(store.globalFolderCounts.allUnread, accented: true)
                }
            }

            if store.accounts.isEmpty {
                Button {
                    activeSheet = .addAccount(nil)
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "plus.circle.fill")
                            .foregroundStyle(palette.accent)
                        Text("添加第一个邮箱")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(palette.accent)
                        Spacer()
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .background(palette.accentSoft, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
                .buttonStyle(.plain)
                .padding(.top, 4)
            } else {
                ForEach(groupedProviders) { group in
                    let groupAccounts = store.accounts.filter { group.contains($0.provider) }
                    let groupUnread = groupAccounts.reduce(UInt32(0)) { $0 + $1.unreadCount }
                    let isGroupActive = workspace == .mail && store.viewScope == .provider(group)

                    VStack(alignment: .leading, spacing: 2) {
                        // Bold provider group header
                        sidebarSourceRow(
                            isActive: isGroupActive,
                            action: {
                                workspace = .mail
                                store.setScope(.provider(group))
                            }
                        ) {
                            Text(group.glyph)
                                .font(.system(size: 10, weight: .bold, design: .rounded))
                                .foregroundStyle(.white)
                                .frame(minWidth: 22, minHeight: 20)
                                .padding(.horizontal, 3)
                                .background(group.tint, in: RoundedRectangle(cornerRadius: 6, style: .continuous))

                            Text(group.label)
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(.primary)
                                .lineLimit(1)

                            Spacer(minLength: 6)

                            if groupUnread > 0 {
                                unreadBadge(groupUnread, accented: isGroupActive)
                            }
                        }
                        .contextMenu {
                            Button {
                                workspace = .mail
                                store.setScope(.provider(group))
                                Task { await store.syncCurrentScope(silent: false) }
                            } label: {
                                Label("立即同步 \(group.label)", systemImage: "arrow.clockwise")
                            }
                            Button {
                                activeSheet = .addAccount(group.defaultPreset)
                            } label: {
                                Label("添加 \(group.label)", systemImage: "plus")
                            }
                        }

                        // Bold individual accounts under provider group
                        ForEach(groupAccounts) { account in
                            let isAccountActive = workspace == .mail && store.viewScope == .account(account.id)
                            let isAccountSyncing = store.syncingAccountIds.contains(account.id)

                            sidebarSourceRow(
                                isActive: isAccountActive,
                                leadingIndent: 10,
                                action: {
                                    workspace = .mail
                                    store.setScope(.account(account.id))
                                }
                            ) {
                                Circle()
                                    .fill(Color(mailDockHex: account.color))
                                    .frame(width: 9, height: 9)

                                VStack(alignment: .leading, spacing: 1) {
                                    Text(account.label)
                                        .font(.subheadline.weight(.bold))
                                        .foregroundStyle(account.enabled ? .primary : .secondary)
                                        .lineLimit(1)
                                    Text(account.email)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }

                                Spacer(minLength: 6)

                                if isAccountSyncing {
                                    ProgressView()
                                        .controlSize(.mini)
                                } else if !account.enabled {
                                    Text("停用")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                } else if account.lastError != nil {
                                    Image(systemName: "exclamationmark.triangle.fill")
                                        .font(.caption)
                                        .foregroundStyle(.orange)
                                } else if account.unreadCount > 0 {
                                    unreadBadge(account.unreadCount, accented: true)
                                }
                            }
                            .contextMenu {
                                Button {
                                    Task {
                                        await store.syncAccount(account.id, folder: store.effectiveSyncFolder)
                                    }
                                } label: {
                                    Label("立即同步", systemImage: "arrow.clockwise")
                                }
                                Button {
                                    activeSheet = .editAccount(account)
                                } label: {
                                    Label("编辑邮箱", systemImage: "slider.horizontal.3")
                                }
                            }
                        }
                    }
                    .padding(.top, 2)
                }
            }
        }
    }

    private var sidebarFooter: some View {
        VStack(spacing: 6) {
            Button {
                activeSheet = .transfer
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "qrcode.viewfinder")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.accent)
                        .frame(width: 22)
                    Text("扫码 / 跨端传输")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                    Spacer()
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .hoverEffect(.automatic)

            Button {
                activeSheet = .settings
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "gearshape")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                        .frame(width: 22)
                    Text("设置")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                    Spacer()
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .hoverEffect(.automatic)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
    }

    private func sectionTitle(_ title: String) -> some View {
        Text(title)
            .font(.caption.weight(.bold))
            .foregroundStyle(.secondary)
            .padding(.leading, 8)
            .padding(.bottom, 2)
    }

    private func sidebarNavRow(
        title: String,
        systemImage: String,
        badgeCount: UInt32,
        badgeAccent: Bool,
        isActive: Bool,
        action: @escaping () -> Void
    ) -> some View {
        sidebarSourceRow(isActive: isActive, action: action) {
            Image(systemName: systemImage)
                .font(.subheadline.weight(isActive ? .semibold : .regular))
                .foregroundStyle(isActive ? palette.accent : .secondary)
                .frame(width: 22)
            Text(title)
                .font(.subheadline.weight(isActive ? .semibold : .medium))
                .foregroundStyle(.primary)
                .lineLimit(1)
            Spacer(minLength: 6)
            if badgeCount > 0 {
                unreadBadge(badgeCount, accented: badgeAccent || isActive)
            }
        }
    }

    private func sidebarSourceRow<Content: View>(
        isActive: Bool,
        leadingIndent: CGFloat = 0,
        action: @escaping () -> Void,
        @ViewBuilder content: () -> Content
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 8) {
                RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                    .fill(isActive ? palette.accent : Color.clear)
                    .frame(width: 3, height: 22)

                HStack(spacing: 8) {
                    content()
                }
                .padding(.leading, leadingIndent)
            }
            .padding(.vertical, 7)
            .padding(.trailing, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                isActive ? palette.accentSoft : Color.clear,
                in: RoundedRectangle(cornerRadius: 10, style: .continuous)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .hoverEffect(.automatic)
    }

    private func unreadBadge(_ count: UInt32, accented: Bool) -> some View {
        Text("\(count)")
            .font(.caption2.monospacedDigit().weight(.semibold))
            .padding(.horizontal, 7)
            .padding(.vertical, 2)
            .background(
                accented ? palette.accentSoft : Color.secondary.opacity(0.12),
                in: Capsule()
            )
            .foregroundStyle(accented ? palette.accent : .secondary)
    }

    // MARK: - Main Workspace (Collapsible Right Reader -> Full-Width List)

    @ViewBuilder
    private var mainWorkspaceView: some View {
        VStack(spacing: 0) {
            if let bootstrapError = store.bootstrapError {
                HStack(spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundStyle(.orange)
                    Text("核心存储初始化异常：\(bootstrapError)")
                        .font(.caption)
                        .foregroundStyle(.primary)
                        .lineLimit(2)
                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(Color.orange.opacity(0.14))
                Divider()
            }

            switch workspace {
            case .mail:
                mailWorkspaceView
            case .vault:
                VaultHubView(store: store)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .navigationTitle(WorkspaceMode.vault.label)
                    .navigationBarTitleDisplayMode(.inline)
            case .files:
                FilesHubView(store: store)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .navigationTitle(WorkspaceMode.files.label)
                    .navigationBarTitleDisplayMode(.inline)
            }
        }
        .background(palette.canvasBackground)
    }

    @ViewBuilder
    private var mailWorkspaceView: some View {
        if horizontalSizeClass == .regular {
            GeometryReader { geo in
                let hasDetailOpen = store.selectedMessageId != nil
                let splitWidth = splitListWidth(for: geo.size.width)

                HStack(spacing: 0) {
                    IPadMessageListView(
                        store: store,
                        isFullWidth: !hasDetailOpen,
                        searchFocusTrigger: searchFocusTrigger,
                        onCompose: { mode, accountId in
                            openCompose(mode, accountId: accountId)
                        },
                        onAddAccount: {
                            activeSheet = .addAccount(nil)
                        },
                        onOpenTransfer: {
                            activeSheet = .transfer
                        }
                    )
                    .frame(
                        width: hasDetailOpen ? splitWidth : geo.size.width,
                        height: geo.size.height
                    )

                    if hasDetailOpen {
                        Divider()

                        MessageDetailView(
                            store: store,
                            onReply: { detail in
                                openCompose(.reply(detail), accountId: detail.summary.accountId)
                            },
                            onReplyAll: { detail in
                                openCompose(.replyAll(detail), accountId: detail.summary.accountId)
                            },
                            onForward: { detail in
                                openCompose(.forward(detail), accountId: detail.summary.accountId)
                            },
                            onClose: {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    store.closeDetail()
                                }
                            }
                        )
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(palette.canvasBackground)
                        .transition(.move(edge: .trailing).combined(with: .opacity))
                    }
                }
                .animation(.easeInOut(duration: 0.22), value: hasDetailOpen)
            }
            .navigationBarTitleDisplayMode(.inline)
        } else {
            NavigationStack {
                IPadMessageListView(
                    store: store,
                    isFullWidth: true,
                    searchFocusTrigger: searchFocusTrigger,
                    onCompose: { mode, accountId in
                        openCompose(mode, accountId: accountId)
                    },
                    onAddAccount: {
                        activeSheet = .addAccount(nil)
                    },
                    onOpenTransfer: {
                        activeSheet = .transfer
                    }
                )
                .navigationBarTitleDisplayMode(.inline)
                .navigationDestination(isPresented: compactDetailPresented) {
                    MessageDetailView(
                        store: store,
                        onReply: { detail in
                            openCompose(.reply(detail), accountId: detail.summary.accountId)
                        },
                        onReplyAll: { detail in
                            openCompose(.replyAll(detail), accountId: detail.summary.accountId)
                        },
                        onForward: { detail in
                            openCompose(.forward(detail), accountId: detail.summary.accountId)
                        },
                        onClose: {
                            store.closeDetail()
                        }
                    )
                    .background(palette.canvasBackground)
                    .navigationBarTitleDisplayMode(.inline)
                }
            }
        }
    }

    private func splitListWidth(for totalWidth: CGFloat) -> CGFloat {
        if totalWidth >= 880 {
            return 372
        }
        return min(368, max(320, totalWidth * 0.43))
    }

    // MARK: - Sheets & Commands

    @ViewBuilder
    private func sheetContent(for sheet: IPadRootSheet) -> some View {
        switch sheet {
        case .compose(let mode, let accountId):
            ComposeSheetView(store: store, mode: mode, initialAccountId: accountId)
        case .addAccount(let preset):
            AccountEditorSheet(store: store, editingAccount: nil, initialPreset: preset)
        case .editAccount(let account):
            AccountEditorSheet(store: store, editingAccount: account, initialPreset: nil)
        case .transfer:
            IPadTransferSheetView(store: store) {
                activeSheet = nil
            }
        case .settings:
            IPadSettingsSheetView(
                store: store,
                coordinator: coordinator,
                onOpenTransfer: {
                    pendingSheetAfterDismiss = .transfer
                    activeSheet = nil
                },
                onClose: {
                    activeSheet = nil
                }
            )
        }
    }

    private func openCompose(_ mode: ComposeMode, accountId: String?) {
        activeSheet = .compose(mode, accountId)
    }

    private func handleCommandEvent(_ event: IPadCommandEvent) {
        commandBus.consume(event)
        switch event.action {
        case .composeNew:
            openCompose(.new, accountId: store.viewScope.queryAccountId)
        case .replyCurrent:
            if let detail = store.selectedDetail {
                openCompose(.reply(detail), accountId: detail.summary.accountId)
            }
        case .replyAllCurrent:
            if let detail = store.selectedDetail {
                openCompose(.replyAll(detail), accountId: detail.summary.accountId)
            }
        case .forwardCurrent:
            if let detail = store.selectedDetail {
                openCompose(.forward(detail), accountId: detail.summary.accountId)
            }
        case .focusSearch:
            workspace = .mail
            searchFocusTrigger += 1
        case .refreshNow:
            Task { await store.syncCurrentScope(silent: false) }
        case .copyCurrentOtp:
            if let code = store.selectedDetail?.summary.otpCode, !code.isEmpty {
                copyToSystemPasteboard(code)
                store.showToast("已复制验证码 \(code)")
            }
        case .closeDetail:
            if workspace == .mail && store.selectedMessageId != nil {
                withAnimation(.easeInOut(duration: 0.2)) {
                    store.closeDetail()
                }
            }
        case .switchWorkspace(let nextWorkspace):
            workspace = nextWorkspace
        }
    }

    private func toastPill(_ toast: ToastFeedback) -> some View {
        HStack(spacing: 8) {
            Image(systemName: toast.isError ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
                .foregroundStyle(toast.isError ? Color.red : palette.accent)
            Text(toast.message)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary)
                .lineLimit(2)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .mailDockGlass(cornerRadius: 20, tint: toast.isError ? .red : palette.accent)
    }
}

// MARK: - Transfer Sheet Wrapper (with Orientation-Aware iPad QR Scanner)

private struct IPadTransferSheetView: View {
    @ObservedObject var store: MailDockStore
    let onClose: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @State private var showQRScanner: Bool = false
    @State private var qrChunkHandler: ((String) -> Void)? = nil

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    var body: some View {
        NavigationStack {
            TransferHubView(store: store) { onScannedQrChunk in
                Button {
                    qrChunkHandler = onScannedQrChunk
                    showQRScanner = true
                } label: {
                    Label("使用 iPad 相机扫码导入", systemImage: "qrcode.viewfinder")
                        .font(.subheadline.weight(.medium))
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .tint(palette.accent)
            }
            .navigationTitle("扫码 / 跨端传输")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭", action: onClose)
                }
            }
        }
        .fullScreenCover(isPresented: $showQRScanner) {
            IPadQRScannerView(
                onScannedChunk: { chunk in
                    qrChunkHandler?(chunk)
                },
                onDismiss: {
                    showQRScanner = false
                }
            )
        }
    }
}

// MARK: - Settings Sheet Wrapper (with iPadOS System Status & Keyboard Shortcuts)

private struct IPadSettingsSheetView: View {
    @ObservedObject var store: MailDockStore
    @ObservedObject var coordinator: IPadAppCoordinator
    let onOpenTransfer: () -> Void
    let onClose: () -> Void

    @State private var notificationStatus: UNAuthorizationStatus = .notDetermined
    @State private var backgroundRefreshStatus: UIBackgroundRefreshStatus = .available

    var body: some View {
        NavigationStack {
            SettingsHubView(store: store, onOpenTransfer: onOpenTransfer) {
                Section("iPadOS 通知与后台刷新") {
                    HStack {
                        Text("系统通知权限")
                        Spacer()
                        Text(notificationStatusLabel)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(notificationStatusColor)
                    }

                    HStack {
                        Text("后台 App 刷新")
                        Spacer()
                        Text(backgroundRefreshLabel)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(backgroundRefreshStatus == .available ? .green : .orange)
                    }

                    if notificationStatus == .notDetermined {
                        Button("请求系统通知权限") {
                            Task {
                                _ = await coordinator.requestNotificationPermission()
                                await refreshSystemStatuses()
                            }
                        }
                    }

                    Button {
                        if let url = URL(string: UIApplication.openSettingsURLString) {
                            openExternalURL(url)
                        }
                    } label: {
                        Label("前往 iPadOS 系统设置", systemImage: "arrow.up.right.square")
                    }
                }

                Section("外接键盘快捷键") {
                    shortcutRow("写邮件", keys: "⌘ N")
                    shortcutRow("回复 / 回复全部", keys: "⌘ R / ⇧ ⌘ R")
                    shortcutRow("转发邮件", keys: "⇧ ⌘ F")
                    shortcutRow("聚焦搜索框", keys: "⌘ K")
                    shortcutRow("立即刷新同步", keys: "⌥ ⌘ R")
                    shortcutRow("复制当前验证码", keys: "⇧ ⌘ C")
                    shortcutRow("关闭右侧阅读栏", keys: "Esc")
                    shortcutRow("切换邮件 / 账号库 / 文件中心", keys: "⌘ 1 / ⌘ 2 / ⌘ 3")
                }
            }
            .navigationTitle("设置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("完成", action: onClose)
                }
            }
            .task {
                await refreshSystemStatuses()
            }
        }
    }

    private func shortcutRow(_ title: String, keys: String) -> some View {
        HStack {
            Text(title)
                .font(.subheadline)
            Spacer()
            Text(keys)
                .font(.caption.monospaced().weight(.medium))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(Color.secondary.opacity(0.12), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
        }
    }

    private var notificationStatusLabel: String {
        switch notificationStatus {
        case .authorized, .provisional, .ephemeral:
            return "已开启"
        case .denied:
            return "已关闭"
        case .notDetermined:
            return "未授权"
        @unknown default:
            return "未知"
        }
    }

    private var notificationStatusColor: Color {
        switch notificationStatus {
        case .authorized, .provisional, .ephemeral:
            return .green
        case .denied:
            return .orange
        default:
            return .secondary
        }
    }

    private var backgroundRefreshLabel: String {
        switch backgroundRefreshStatus {
        case .available:
            return "已启用"
        case .denied:
            return "已关闭"
        case .restricted:
            return "系统受限"
        @unknown default:
            return "未知"
        }
    }

    @MainActor
    private func refreshSystemStatuses() async {
        backgroundRefreshStatus = UIApplication.shared.backgroundRefreshStatus
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        notificationStatus = settings.authorizationStatus
    }
}
