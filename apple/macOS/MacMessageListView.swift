import Foundation
import SwiftUI

struct MacMessageListView: View {
    @ObservedObject var store: MailDockStore
    @ObservedObject var commandBus: MacCommandBus
    let isFullWidth: Bool
    let focusSearchToken: Int
    let onReply: (FfiMessageDetail) -> Void
    let onReplyAll: (FfiMessageDetail) -> Void
    let onForward: (FfiMessageDetail) -> Void
    let onAddAccount: (FfiProviderKind?) -> Void
    let onEditAccount: (FfiAccountSummary) -> Void
    let onOpenTransfer: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var isSearchFocused: Bool
    @FocusState private var isListFocused: Bool

    @State private var showEmptyTrashConfirm: Bool = false
    @State private var messagePendingPermanentDelete: FfiMessageSummary? = nil
    @State private var copiedOtpMessageId: String? = nil
    @State private var nowSec: Int64 = Int64(Date().timeIntervalSince1970)

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private var hasUnreadInList: Bool {
        store.messages.contains { !$0.isReadLocal }
    }

    private var hasActiveFilter: Bool {
        !store.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || store.activeCategory != nil
    }

    private var isTrashFolderView: Bool {
        store.quickView == .folder && store.activeFolder == .trash
    }

    private var scopedFailingAccounts: [(account: FfiAccountSummary, error: String)] {
        store.scopedAccounts.compactMap { account in
            let errorText = (store.syncErrors[account.id] ?? account.lastError ?? "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            guard !errorText.isEmpty else { return nil }
            return (account, errorText)
        }
    }

    private var selectedSummary: FfiMessageSummary? {
        guard let selectedId = store.selectedMessageId else { return nil }
        return store.messages.first { $0.id == selectedId }
    }

    private var searchBinding: Binding<String> {
        Binding(
            get: { store.searchQuery },
            set: { store.setSearchQuery($0) }
        )
    }

    var body: some View {
        VStack(spacing: 0) {
            headerBar
            Divider()
            searchAndCategoryBar
            Divider()

            if isTrashFolderView && !store.messages.isEmpty {
                trashBanner
                Divider()
            }

            if let firstFailure = scopedFailingAccounts.first {
                syncErrorBanner(
                    account: firstFailure.account,
                    errorMessage: firstFailure.error,
                    extraCount: max(0, scopedFailingAccounts.count - 1)
                )
                Divider()
            }

            contentArea
        }
        .background(palette.canvasBackground)
        .onChange(of: focusSearchToken) { _, _ in
            isSearchFocused = true
        }
        .onChange(of: isSearchFocused) { _, focused in
            commandBus.isSearchFieldFocused = focused
        }
        .onChange(of: showEmptyTrashConfirm || messagePendingPermanentDelete != nil) { _, dialogActive in
            commandBus.isListDialogPresented = dialogActive
        }
        .task {
            guard !MacTestEnvironment.isRunningTests else { return }
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 30_000_000_000)
                guard !Task.isCancelled else { break }
                nowSec = Int64(Date().timeIntervalSince1970)
            }
        }
        .confirmationDialog(
            "清空回收站？",
            isPresented: $showEmptyTrashConfirm,
            titleVisibility: .visible
        ) {
            Button("清空回收站", role: .destructive) {
                Task { await store.emptyTrashCurrentScope() }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("将彻底删除当前范围回收站中的所有邮件，操作不可恢复。")
        }
        .confirmationDialog(
            "彻底删除这封邮件？",
            isPresented: Binding(
                get: { messagePendingPermanentDelete != nil },
                set: { presented in
                    if !presented { messagePendingPermanentDelete = nil }
                }
            ),
            titleVisibility: .visible
        ) {
            Button("彻底删除", role: .destructive) {
                if let target = messagePendingPermanentDelete {
                    messagePendingPermanentDelete = nil
                    Task { await store.deleteMessage(target.id) }
                }
            }
            Button("取消", role: .cancel) {
                messagePendingPermanentDelete = nil
            }
        } message: {
            Text("彻底删除后无法从回收站恢复。")
        }
    }

    // MARK: - Header Bar

    private var headerBar: some View {
        HStack(spacing: 10) {
            HStack(spacing: 8) {
                Text(store.activeScopeTitle)
                    .font(.headline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                Text("\(store.messages.count)")
                    .font(.caption.monospacedDigit().weight(.medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Color.primary.opacity(0.06), in: Capsule())
            }

            Spacer(minLength: 8)

            Button {
                Task { await store.markAllReadCurrentScope() }
            } label: {
                Label("全部已读", systemImage: "checkmark.circle")
                    .font(.caption.weight(.medium))
            }
            .buttonStyle(.borderless)
            .foregroundStyle(hasUnreadInList ? palette.accent : Color.secondary)
            .disabled(!hasUnreadInList || store.accounts.isEmpty)
            .help("将当前视图的邮件全部标记为已读")
        }
        .padding(.horizontal, isFullWidth ? 20 : 14)
        .frame(height: 48)
        .background(palette.cardSurface.opacity(colorScheme == .dark ? 0.65 : 0.9))
    }

    // MARK: - Search & 6 Category Filter Pills

    @ViewBuilder
    private var searchAndCategoryBar: some View {
        if isFullWidth {
            HStack(spacing: 12) {
                searchField
                    .frame(minWidth: 220, maxWidth: 420)
                Spacer(minLength: 8)
                categoryPillsStrip
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 10)
            .background(palette.cardSurface.opacity(colorScheme == .dark ? 0.45 : 0.72))
        } else {
            VStack(spacing: 8) {
                searchField
                ScrollView(.horizontal, showsIndicators: false) {
                    categoryPillsStrip
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .background(palette.cardSurface.opacity(colorScheme == .dark ? 0.45 : 0.72))
        }
    }

    private var searchField: some View {
        HStack(spacing: 7) {
            Image(systemName: "magnifyingglass")
                .font(.caption)
                .foregroundStyle(.secondary)

            TextField("搜索发件人、别名、主题、正文或验证码…", text: searchBinding)
                .textFieldStyle(.plain)
                .font(.subheadline)
                .focused($isSearchFocused)
                .onKeyPress(.escape) {
                    if !store.searchQuery.isEmpty {
                        store.setSearchQuery("")
                        return .handled
                    }
                    isSearchFocused = false
                    return .handled
                }

            if !store.searchQuery.isEmpty {
                Button {
                    store.setSearchQuery("")
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.borderless)
                .help("清空搜索")
            } else {
                Text("⌘K")
                    .font(.system(size: 10, weight: .medium, design: .monospaced))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 5)
                    .padding(.vertical, 2)
                    .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .strokeBorder(
                    isSearchFocused ? palette.accent : palette.subtleBorder,
                    lineWidth: isSearchFocused ? 1.25 : 0.75
                )
        }
    }

    private var categoryPillsStrip: some View {
        HStack(spacing: 6) {
            ForEach(Array(categoryFilterChoices.enumerated()), id: \.offset) { _, choice in
                let isSelected = store.activeCategory == choice
                Button {
                    store.setCategory(choice)
                } label: {
                    Text(categoryLabel(choice))
                        .font(.caption.weight(isSelected ? .semibold : .medium))
                        .padding(.horizontal, 9)
                        .padding(.vertical, 4)
                        .background(
                            isSelected ? palette.accent : Color.primary.opacity(0.05),
                            in: Capsule()
                        )
                        .foregroundStyle(isSelected ? palette.onAccent : Color.secondary)
                }
                .buttonStyle(.plain)
            }
        }
    }

    // MARK: - Trash-Only Banner

    private var trashBanner: some View {
        let trashTotal = store.folderCounts.trash > 0 ? Int(store.folderCounts.trash) : store.messages.count
        return HStack(spacing: 10) {
            Image(systemName: "trash")
                .font(.subheadline)
                .foregroundStyle(.red)

            Text("当前范围回收站共有 \(trashTotal) 封邮件，可单封放回原处或一键清空。")
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(2)

            Spacer(minLength: 8)

            Button(role: .destructive) {
                showEmptyTrashConfirm = true
            } label: {
                HStack(spacing: 5) {
                    if store.isEmptyingTrash {
                        ProgressView()
                            .controlSize(.mini)
                    } else {
                        Image(systemName: "trash")
                            .font(.caption)
                    }
                    Text(store.isEmptyingTrash ? "清空中…" : "清空回收站")
                        .font(.caption.weight(.semibold))
                }
            }
            .buttonStyle(.bordered)
            .tint(.red)
            .controlSize(.small)
            .disabled(store.isEmptyingTrash)
        }
        .padding(.horizontal, isFullWidth ? 20 : 14)
        .padding(.vertical, 9)
        .background(Color.red.opacity(colorScheme == .dark ? 0.12 : 0.06))
    }

    // MARK: - Sync Error Banner

    private func syncErrorBanner(
        account: FfiAccountSummary,
        errorMessage: String,
        extraCount: Int
    ) -> some View {
        let isRetrying = store.syncingAccountIds.contains(account.id)
        return HStack(alignment: .top, spacing: 10) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.caption)
                .foregroundStyle(.orange)
                .padding(.top, 2)

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text("\(account.label) 同步失败")
                        .font(.caption.weight(.semibold))
                    if extraCount > 0 {
                        Text("+\(extraCount) 个邮箱异常")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                Text(errorMessage)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }

            Spacer(minLength: 8)

            HStack(spacing: 6) {
                Button {
                    Task { await store.syncAccount(account.id, folder: store.effectiveSyncFolder) }
                } label: {
                    Text(isRetrying ? "重试中…" : "立即重试")
                        .font(.caption2.weight(.medium))
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .disabled(isRetrying || !account.enabled)

                Button {
                    onEditAccount(account)
                } label: {
                    Text("修改配置")
                        .font(.caption2.weight(.medium))
                }
                .buttonStyle(.borderless)
                .controlSize(.small)
            }
        }
        .padding(.horizontal, isFullWidth ? 20 : 14)
        .padding(.vertical, 9)
        .background(Color.orange.opacity(colorScheme == .dark ? 0.12 : 0.07))
    }

    // MARK: - Content Area

    @ViewBuilder
    private var contentArea: some View {
        if store.accounts.isEmpty {
            onboardingEmptyState
        } else if store.isLoadingMessages && store.messages.isEmpty {
            VStack(spacing: 12) {
                ProgressView()
                Text("正在加载邮件…")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if store.messages.isEmpty {
            zeroMessagesEmptyState
        } else {
            ScrollViewReader { scrollProxy in
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(store.messages) { message in
                            let alias = extractRecipientAlias(
                                toRaw: message.toRaw,
                                accountEmail: message.accountEmail,
                                aliasDomains: store.settings?.aliasDomains ?? []
                            )
                            MacMessageRowView(
                                message: message,
                                recipientAlias: alias,
                                isFullWidth: isFullWidth,
                                isSelected: store.selectedMessageId == message.id,
                                isOtpCopied: copiedOtpMessageId == message.id,
                                isOtpFreshNow: message.otpCode.map { _ in
                                    isOtpFresh(dateTs: message.dateTs, nowSec: nowSec)
                                } ?? false,
                                palette: palette,
                                onSelect: {
                                    isSearchFocused = false
                                    isListFocused = true
                                    store.selectMessage(message.id, darkMode: colorScheme == .dark)
                                },
                                onToggleStar: {
                                    Task {
                                        await store.toggleStar(
                                            messageId: message.id,
                                            isStarred: !message.isStarred
                                        )
                                    }
                                },
                                onCopyOtp: { code in
                                    copyOtpCode(code, messageId: message.id)
                                },
                                onCopyAlias: { resolvedAlias in
                                    copyToSystemPasteboard(resolvedAlias)
                                    store.showToast("已复制收件别名：\(resolvedAlias)")
                                }
                            )
                            .id(message.id)
                            .contextMenu {
                                messageContextMenu(for: message, recipientAlias: alias)
                            }

                            Divider()
                                .opacity(0.55)
                        }

                        if store.hasMoreMessages {
                            HStack(spacing: 8) {
                                if store.isLoadingMoreMessages {
                                    ProgressView()
                                        .controlSize(.small)
                                    Text("正在加载更多邮件…")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                } else {
                                    Button("加载更多邮件") {
                                        Task { await store.loadMoreMessages() }
                                    }
                                    .font(.caption.weight(.medium))
                                    .buttonStyle(.borderless)
                                    .foregroundStyle(.secondary)
                                }
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 14)
                            .onAppear {
                                Task { await store.loadMoreMessages() }
                            }
                        }
                    }
                }
                .focusable()
                .focusEffectDisabled()
                .focused($isListFocused)
                .onKeyPress(.upArrow) {
                    guard !isSearchFocused else { return .ignored }
                    moveSelection(offset: -1, scrollProxy: scrollProxy)
                    return .handled
                }
                .onKeyPress(.downArrow) {
                    guard !isSearchFocused else { return .ignored }
                    moveSelection(offset: 1, scrollProxy: scrollProxy)
                    return .handled
                }
                .onKeyPress(.escape) {
                    if store.selectedMessageId != nil {
                        store.closeDetail()
                        return .handled
                    }
                    return .ignored
                }
                .onKeyPress(.delete) {
                    handleKeyboardDelete()
                }
                .onKeyPress(.deleteForward) {
                    handleKeyboardDelete()
                }
            }
        }
    }

    // MARK: - Context Menu

    @ViewBuilder
    private func messageContextMenu(
        for message: FfiMessageSummary,
        recipientAlias: String?
    ) -> some View {
        let senderState = resolveSenderNotificationState(
            fromEmail: message.fromEmail,
            vipSenders: store.settings?.vipSenders ?? [],
            mutedSenders: store.settings?.mutedSenders ?? []
        )

        Button {
            performComposeAction(for: message, action: onReply)
        } label: {
            Label("回复", systemImage: "arrowshape.turn.up.left")
        }

        Button {
            performComposeAction(for: message, action: onReplyAll)
        } label: {
            Label("回复全部", systemImage: "arrowshape.turn.up.left.2")
        }

        Button {
            performComposeAction(for: message, action: onForward)
        } label: {
            Label("转发", systemImage: "arrowshape.turn.up.right")
        }

        if let otp = message.otpCode, !otp.isEmpty {
            Button {
                copyOtpCode(otp, messageId: message.id)
            } label: {
                Label("复制验证码", systemImage: "key.fill")
            }
        }

        if let recipientAlias {
            Button {
                copyToSystemPasteboard(recipientAlias)
                store.showToast("已复制收件别名：\(recipientAlias)")
            } label: {
                Label("复制收件别名", systemImage: "at.badge.plus")
            }
        }

        Divider()

        Button {
            let nextRead = !message.isReadLocal
            Task {
                await store.toggleRead(messageId: message.id, isRead: nextRead)
                store.showToast(nextRead ? "已标为已读" : "已标为未读")
            }
        } label: {
            Label(
                message.isReadLocal ? "标为未读" : "标为已读",
                systemImage: message.isReadLocal ? "envelope.badge" : "envelope.open"
            )
        }

        Button {
            Task {
                await store.toggleStar(messageId: message.id, isStarred: !message.isStarred)
            }
        } label: {
            Label(
                message.isStarred ? "取消星标" : "加星标",
                systemImage: message.isStarred ? "star.slash" : "star"
            )
        }

        if message.folder == .trash {
            Button {
                Task { await store.restoreMessage(message.id) }
            } label: {
                Label("放回原处", systemImage: "arrow.uturn.backward")
            }
        }

        if !message.fromEmail.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            Divider()

            Button {
                Task { await store.toggleVipSender(message.fromEmail) }
            } label: {
                Label(
                    senderState == .vip ? "取消重要发件人" : "设为重要发件人 (VIP)",
                    systemImage: senderState == .vip ? "bell.badge.fill" : "bell.badge"
                )
            }

            Button {
                Task { await store.toggleMutedSender(message.fromEmail) }
            } label: {
                Label(
                    senderState == .muted ? "取消静音此发件人" : "静音此发件人",
                    systemImage: senderState == .muted ? "bell" : "bell.slash"
                )
            }
        }

        Divider()

        if message.folder == .trash {
            Button(role: .destructive) {
                messagePendingPermanentDelete = message
            } label: {
                Label("彻底删除", systemImage: "trash")
            }
        } else {
            Button(role: .destructive) {
                Task { await store.deleteMessage(message.id) }
            } label: {
                Label("移至回收站", systemImage: "trash")
            }
        }
    }

    // MARK: - Empty States

    private var onboardingEmptyState: some View {
        VStack(spacing: 16) {
            ZStack {
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(palette.accentSoft)
                    .frame(width: 56, height: 56)
                Image(systemName: "tray.and.arrow.down.fill")
                    .font(.title2)
                    .foregroundStyle(palette.accent)
            }

            VStack(spacing: 6) {
                Text("开始聚合你的邮箱")
                    .font(.title3.weight(.semibold))
                Text("统一收发多邮箱、自动识别验证码并支持右下角无打扰悬浮提醒。")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: 360)
            }

            HStack(spacing: 10) {
                Button {
                    onAddAccount(nil)
                } label: {
                    Label("添加邮箱账号", systemImage: "plus")
                        .font(.subheadline.weight(.medium))
                }
                .buttonStyle(.borderedProminent)
                .tint(palette.accent)

                Button {
                    onOpenTransfer()
                } label: {
                    Label("导入加密配置", systemImage: "qrcode")
                        .font(.subheadline.weight(.medium))
                }
                .buttonStyle(.bordered)
            }

            Divider()
                .frame(maxWidth: 340)
                .padding(.top, 4)

            VStack(spacing: 8) {
                Text("快速添加常用服务商")
                    .font(.caption)
                    .foregroundStyle(.secondary)

                HStack(spacing: 8) {
                    ForEach(ProviderGroupId.allCases) { group in
                        Button {
                            onAddAccount(group.defaultPreset)
                        } label: {
                            HStack(spacing: 5) {
                                Circle()
                                    .fill(group.tint)
                                    .frame(width: 7, height: 7)
                                Text(group.label)
                                    .font(.caption.weight(.medium))
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(palette.cardSurface, in: Capsule())
                            .overlay {
                                Capsule().strokeBorder(palette.subtleBorder, lineWidth: 0.75)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var zeroMessagesEmptyState: some View {
        let iconName: String = {
            if hasActiveFilter && store.activeCategory == .otp {
                return "key"
            }
            switch store.quickView {
            case .starred: return "star"
            case .unread: return "checkmark.circle"
            case .folder: return folderSystemImage(store.activeFolder)
            }
        }()

        let titleText: String = {
            if hasActiveFilter {
                return "没有匹配的邮件"
            }
            switch store.quickView {
            case .starred: return "暂无星标邮件"
            case .unread: return "所有邮件均已阅读"
            case .folder: return "\(folderLabel(store.activeFolder))暂时为空"
            }
        }()

        let subtitleText: String = {
            if hasActiveFilter {
                return "尝试更换搜索关键词或清除分类筛选"
            }
            switch store.quickView {
            case .starred: return "给重要邮件加星标后将永久保留在本地，免受自动清理"
            case .unread: return "当前筛选范围内没有未读邮件"
            case .folder: return "点击下方按钮立即拉取最新邮件"
            }
        }()

        return VStack(spacing: 12) {
            Image(systemName: iconName)
                .font(.system(size: 32))
                .foregroundStyle(.tertiary)

            Text(titleText)
                .font(.headline)
                .foregroundStyle(.primary)

            Text(subtitleText)
                .font(.caption)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 300)

            HStack(spacing: 10) {
                if hasActiveFilter {
                    Button("清除筛选") {
                        store.setSearchQuery("")
                        store.setCategory(nil)
                    }
                    .buttonStyle(.bordered)
                }

                if hasActiveFilter || store.quickView != .starred {
                    Button {
                        Task { await store.syncCurrentScope(silent: false) }
                    } label: {
                        Label("立即刷新", systemImage: "arrow.clockwise")
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(palette.accent)
                    .disabled(store.isSyncing || !store.hasEnabledAccounts)
                }
            }
            .padding(.top, 4)
        }
        .padding(28)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Actions & Keyboard Navigation

    private func copyOtpCode(_ code: String, messageId: String) {
        copyToSystemPasteboard(code)
        copiedOtpMessageId = messageId
        store.showToast("已复制验证码 \(code)")
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 1_800_000_000)
            if copiedOtpMessageId == messageId {
                copiedOtpMessageId = nil
            }
        }
    }

    private func performComposeAction(
        for message: FfiMessageSummary,
        action: @escaping (FfiMessageDetail) -> Void
    ) {
        if let loaded = store.selectedDetail, loaded.summary.id == message.id {
            action(loaded)
            return
        }
        Task {
            guard let client = store.client else { return }
            do {
                let detail = try await client.getMessageDetail(
                    messageId: message.id,
                    loadRemoteImages: store.settings?.autoLoadRemoteImages ?? true,
                    darkMode: colorScheme == .dark,
                    preserveUnread: !message.isReadLocal
                )
                action(detail)
            } catch {
                store.showToast(friendlyError(error), isError: true)
            }
        }
    }

    private func moveSelection(offset: Int, scrollProxy: ScrollViewProxy) {
        guard !store.messages.isEmpty else { return }
        let targetIndex: Int
        if let currentId = store.selectedMessageId,
           let currentIndex = store.messages.firstIndex(where: { $0.id == currentId }) {
            targetIndex = min(max(currentIndex + offset, 0), store.messages.count - 1)
        } else {
            targetIndex = offset > 0 ? 0 : store.messages.count - 1
        }
        let target = store.messages[targetIndex]
        store.selectMessage(target.id, darkMode: colorScheme == .dark)
        withAnimation(.easeOut(duration: 0.12)) {
            scrollProxy.scrollTo(target.id, anchor: .center)
        }
    }

    private func handleKeyboardDelete() -> KeyPress.Result {
        guard !isSearchFocused, let target = selectedSummary else {
            return .ignored
        }
        if target.folder == .trash {
            messagePendingPermanentDelete = target
        } else {
            Task { await store.deleteMessage(target.id) }
        }
        return .handled
    }
}

// MARK: - Dual-Layout Message Row

private struct MacMessageRowView: View {
    let message: FfiMessageSummary
    let recipientAlias: String?
    let isFullWidth: Bool
    let isSelected: Bool
    let isOtpCopied: Bool
    let isOtpFreshNow: Bool
    let palette: MailDockThemePalette
    let onSelect: () -> Void
    let onToggleStar: () -> Void
    let onCopyOtp: (String) -> Void
    let onCopyAlias: (String) -> Void

    @State private var isHovered: Bool = false

    private var isUnread: Bool { !message.isReadLocal }

    private var senderDisplay: String {
        let trimmed = message.fromName.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? message.fromEmail : trimmed
    }

    private var subjectDisplay: String {
        let trimmed = message.subject.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "(无主题)" : trimmed
    }

    private var snippetDisplay: String {
        message.snippet.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var showCategoryBadge: Bool {
        switch message.category {
        case .security, .billing, .order, .promotion:
            return true
        case .otp, .general:
            return false
        }
    }

    private var hasAnyPill: Bool {
        recipientAlias != nil || showCategoryBadge || (message.otpCode?.isEmpty == false)
    }

    private var rowBackground: Color {
        if isSelected {
            return palette.accentSoft
        }
        if isHovered {
            return Color.primary.opacity(palette.isDark ? 0.06 : 0.04)
        }
        if isUnread {
            return palette.accentSoft.opacity(palette.isDark ? 0.35 : 0.42)
        }
        return Color.clear
    }

    var body: some View {
        ZStack(alignment: .leading) {
            rowBackground

            if isUnread {
                Rectangle()
                    .fill(palette.accent)
                    .frame(width: 3)
            }

            if isFullWidth {
                fullWidthRowContent
            } else {
                compactCardContent
            }
        }
        .contentShape(Rectangle())
        .onTapGesture {
            onSelect()
        }
        .onHover { hovering in
            isHovered = hovering
        }
    }

    // MARK: - Full-Width Horizontal Table Row

    private var fullWidthRowContent: some View {
        HStack(spacing: 12) {
            starButton

            Text(senderDisplay)
                .font(.subheadline.weight(isUnread ? .bold : .medium))
                .foregroundStyle(isUnread ? Color.primary : Color.secondary)
                .lineLimit(1)
                .frame(width: 175, alignment: .leading)

            HStack(spacing: 6) {
                Text(subjectDisplay)
                    .font(.subheadline.weight(isUnread ? .semibold : .regular))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .layoutPriority(1)

                if !snippetDisplay.isEmpty {
                    Text("— \(snippetDisplay)")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if hasAnyPill {
                HStack(spacing: 6) {
                    if let alias = recipientAlias {
                        aliasPill(alias)
                    }
                    if showCategoryBadge {
                        categoryPill(message.category)
                    }
                    if let otp = message.otpCode, !otp.isEmpty {
                        otpQuickCopyPill(otp)
                    }
                }
            }

            Text(formatRelativeTime(message.dateTs))
                .font(.caption.monospacedDigit())
                .foregroundStyle(isUnread ? palette.accent : Color.secondary)
                .frame(minWidth: 64, alignment: .trailing)
        }
        .padding(.leading, 14)
        .padding(.trailing, 20)
        .padding(.vertical, 11)
    }

    // MARK: - Split-Pane Vertical 3-Level Card

    private var compactCardContent: some View {
        VStack(alignment: .leading, spacing: 5) {
            // Level 1: Bold Sender + Star + Relative Time
            HStack(spacing: 6) {
                Text(senderDisplay)
                    .font(.subheadline.weight(isUnread ? .bold : .semibold))
                    .foregroundStyle(isUnread ? Color.primary : Color.secondary)
                    .lineLimit(1)

                Spacer(minLength: 4)

                starButton

                Text(formatRelativeTime(message.dateTs))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(isUnread ? palette.accent : Color.secondary)
            }

            // Level 2: Subject
            Text(subjectDisplay)
                .font(.callout.weight(isUnread ? .semibold : .medium))
                .foregroundStyle(.primary)
                .lineLimit(1)

            // Level 3: Muted Snippet
            if !snippetDisplay.isEmpty {
                Text(snippetDisplay)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }

            // Compact Pills (No account dot / account name)
            if hasAnyPill {
                HStack(spacing: 6) {
                    if let otp = message.otpCode, !otp.isEmpty {
                        otpQuickCopyPill(otp)
                    }
                    if showCategoryBadge {
                        categoryPill(message.category)
                    }
                    if let alias = recipientAlias {
                        aliasPill(alias)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.top, 2)
            }
        }
        .padding(.leading, 14)
        .padding(.trailing, 12)
        .padding(.vertical, 10)
    }

    // MARK: - Row Micro Controls

    private var starButton: some View {
        Button(action: onToggleStar) {
            Image(systemName: message.isStarred ? "star.fill" : "star")
                .font(.caption)
                .foregroundStyle(message.isStarred ? Color.orange : Color.secondary.opacity(0.65))
                .frame(width: 18, height: 18)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .opacity(message.isStarred || isHovered ? 1 : 0)
        .help(message.isStarred ? "取消星标" : "加星标")
    }

    private func aliasPill(_ alias: String) -> some View {
        Button {
            onCopyAlias(alias)
        } label: {
            Text("→ \(alias)")
                .font(.system(size: 10, weight: .medium, design: .monospaced))
                .lineLimit(1)
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
                .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                .foregroundStyle(.secondary)
        }
        .buttonStyle(.plain)
        .frame(maxWidth: 160)
        .help("点击复制收件别名：\(alias)")
    }

    private func categoryPill(_ category: FfiMailCategory) -> some View {
        let tint = categoryTintColor(category)
        return Text(categoryLabel(category))
            .font(.system(size: 10, weight: .semibold))
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(tint.opacity(0.14), in: Capsule())
            .foregroundStyle(tint)
            .fixedSize()
    }

    private func otpQuickCopyPill(_ code: String) -> some View {
        Button {
            onCopyOtp(code)
        } label: {
            HStack(spacing: 4) {
                Text(formatOtpDisplay(code))
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                Image(systemName: isOtpCopied ? "checkmark" : "doc.on.doc")
                    .font(.system(size: 9, weight: .semibold))
            }
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(
                isOtpFreshNow ? palette.accentSoft : Color.primary.opacity(0.06),
                in: RoundedRectangle(cornerRadius: 6, style: .continuous)
            )
            .foregroundStyle(isOtpFreshNow ? palette.accent : Color.secondary)
            .overlay {
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .strokeBorder(
                        isOtpFreshNow ? palette.accentBorder : palette.subtleBorder,
                        lineWidth: 0.75
                    )
            }
        }
        .buttonStyle(.plain)
        .fixedSize()
        .help("点击复制验证码 \(code)")
    }
}
