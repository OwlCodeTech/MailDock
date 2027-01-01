import Foundation
import SwiftUI

struct IPadMessageListView: View {
    @ObservedObject var store: MailDockStore
    let isFullWidth: Bool
    let searchFocusTrigger: Int
    let onCompose: (ComposeMode, String?) -> Void
    let onAddAccount: () -> Void
    let onOpenTransfer: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @FocusState private var isSearchFocused: Bool
    @State private var showEmptyTrashConfirm: Bool = false
    @State private var pendingPermanentDeleteMessage: FfiMessageSummary? = nil

    private enum ContextComposeKind {
        case reply
        case replyAll
        case forward
    }

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private var useWideMultiColumnRow: Bool {
        isFullWidth && horizontalSizeClass == .regular
    }

    private var isTrashFolderActive: Bool {
        store.quickView == .folder && store.activeFolder == .trash
    }

    private var searchBinding: Binding<String> {
        Binding(
            get: { store.searchQuery },
            set: { store.setSearchQuery($0) }
        )
    }

    var body: some View {
        VStack(spacing: 0) {
            headerSection
            Divider()

            if isTrashFolderActive && !store.messages.isEmpty {
                trashBanner
                Divider()
            }

            contentSection
        }
        .background(palette.canvasBackground)
        .onChange(of: searchFocusTrigger) { _, _ in
            isSearchFocused = true
        }
        .confirmationDialog(
            "清空当前范围回收站？",
            isPresented: $showEmptyTrashConfirm,
            titleVisibility: .visible
        ) {
            Button("彻底清空回收站", role: .destructive) {
                Task { await store.emptyTrashCurrentScope() }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("回收站中的邮件将被永久删除且无法恢复。")
        }
        .confirmationDialog(
            "彻底删除这封邮件？",
            isPresented: Binding(
                get: { pendingPermanentDeleteMessage != nil },
                set: { shown in
                    if !shown { pendingPermanentDeleteMessage = nil }
                }
            ),
            titleVisibility: .visible
        ) {
            Button("彻底删除", role: .destructive) {
                if let target = pendingPermanentDeleteMessage {
                    pendingPermanentDeleteMessage = nil
                    Task { await store.deleteMessage(target.id) }
                }
            }
            Button("取消", role: .cancel) {
                pendingPermanentDeleteMessage = nil
            }
        } message: {
            if let target = pendingPermanentDeleteMessage {
                let title = target.subject.isEmpty ? "(无主题)" : target.subject
                Text("「\(title)」将被永久删除，无法从回收站恢复。")
            }
        }
    }

    // MARK: - Header (Title, Actions, Search, 6 Category Filter Pills)

    private var headerSection: some View {
        VStack(spacing: 10) {
            HStack(spacing: 10) {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(store.activeScopeTitle)
                        .font(.title3.weight(.bold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    Text("\(store.messages.count)\(store.hasMoreMessages ? "+" : "")")
                        .font(.caption.monospacedDigit().weight(.semibold))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(palette.accentSoft, in: Capsule())
                        .foregroundStyle(palette.accent)
                }

                Spacer(minLength: 8)

                Button {
                    Task { await store.markAllReadCurrentScope() }
                } label: {
                    Label("全部已读", systemImage: "checkmark.circle")
                        .font(.caption.weight(.medium))
                }
                .buttonStyle(.bordered)
                .disabled(store.messages.isEmpty)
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
                        }
                    }
                    .frame(width: 28, height: 28)
                }
                .buttonStyle(.bordered)
                .disabled(store.isSyncing)
                .hoverEffect(.automatic)
                .accessibilityLabel("刷新")

                Button {
                    onCompose(.new, store.viewScope.queryAccountId)
                } label: {
                    Image(systemName: "square.and.pencil")
                        .frame(width: 28, height: 28)
                }
                .buttonStyle(.borderedProminent)
                .tint(palette.accent)
                .hoverEffect(.automatic)
                .accessibilityLabel("写邮件")
            }

            // Focusable search bar (⌘K)
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)

                TextField("搜索发件人、主题、正文或验证码 (⌘K)", text: searchBinding)
                    .textFieldStyle(.plain)
                    .font(.subheadline)
                    .focused($isSearchFocused)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.search)

                if !store.searchQuery.isEmpty {
                    Button {
                        store.setSearchQuery("")
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.borderless)
                    .accessibilityLabel("清除搜索")
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(
                        isSearchFocused ? palette.accent : palette.subtleBorder,
                        lineWidth: isSearchFocused ? 1.25 : 0.75
                    )
            }

            // 6 category filter pills
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(categoryFilterChoices.enumerated()), id: \.offset) { _, category in
                        let selected = store.activeCategory == category
                        let activeTint = category.map(categoryTintColor) ?? palette.accent

                        Button {
                            store.setCategory(category)
                        } label: {
                            Text(categoryLabel(category))
                                .font(.caption.weight(.semibold))
                                .padding(.horizontal, 11)
                                .padding(.vertical, 5)
                                .background(
                                    selected ? activeTint : palette.cardSurface,
                                    in: Capsule()
                                )
                                .foregroundStyle(
                                    selected
                                        ? (category == nil ? palette.onAccent : Color.white)
                                        : .primary
                                )
                                .overlay {
                                    Capsule()
                                        .strokeBorder(
                                            selected ? Color.clear : palette.subtleBorder,
                                            lineWidth: 0.75
                                        )
                                }
                        }
                        .buttonStyle(.plain)
                        .hoverEffect(.automatic)
                    }
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }

    // MARK: - Trash-Only Empty Banner

    private var trashBanner: some View {
        let count = max(Int(store.folderCounts.trash), store.messages.count)
        return HStack(spacing: 12) {
            Image(systemName: "trash")
                .foregroundStyle(.red)

            VStack(alignment: .leading, spacing: 2) {
                Text("回收站共 \(count) 封邮件")
                    .font(.subheadline.weight(.semibold))
                Text("右滑可单步放回原处，左滑或清空将彻底删除。")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }

            Spacer()

            Button(role: .destructive) {
                showEmptyTrashConfirm = true
            } label: {
                HStack(spacing: 6) {
                    if store.isEmptyingTrash {
                        ProgressView()
                            .controlSize(.small)
                    }
                    Text("清空回收站")
                        .font(.caption.weight(.semibold))
                }
            }
            .buttonStyle(.borderedProminent)
            .tint(.red)
            .disabled(store.isEmptyingTrash)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(Color.red.opacity(colorScheme == .dark ? 0.14 : 0.07))
    }

    // MARK: - List & Empty States

    @ViewBuilder
    private var contentSection: some View {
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
            emptyMessagesState
        } else {
            List {
                ForEach(store.messages) { msg in
                    messageRowContainer(msg)
                        .listRowInsets(EdgeInsets(top: 5, leading: 10, bottom: 5, trailing: 12))
                        .listRowBackground(
                            store.selectedMessageId == msg.id
                                ? palette.accentSoft
                                : Color.clear
                        )
                        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                            if msg.folder == .trash {
                                Button {
                                    pendingPermanentDeleteMessage = msg
                                } label: {
                                    Label("彻底删除", systemImage: "trash.fill")
                                }
                                .tint(.red)
                            } else {
                                Button(role: .destructive) {
                                    Task { await store.deleteMessage(msg.id) }
                                } label: {
                                    Label("回收站", systemImage: "trash")
                                }
                            }
                        }
                        .swipeActions(edge: .leading, allowsFullSwipe: true) {
                            if msg.folder == .trash {
                                Button {
                                    Task { await store.restoreMessage(msg.id) }
                                } label: {
                                    Label("放回原处", systemImage: "arrow.uturn.backward")
                                }
                                .tint(palette.accent)
                            } else {
                                Button {
                                    Task {
                                        await store.toggleRead(
                                            messageId: msg.id,
                                            isRead: !msg.isReadLocal
                                        )
                                    }
                                } label: {
                                    Label(
                                        msg.isReadLocal ? "标为未读" : "标为已读",
                                        systemImage: msg.isReadLocal ? "envelope.badge" : "envelope.open"
                                    )
                                }
                                .tint(palette.accent)

                                Button {
                                    Task {
                                        await store.toggleStar(
                                            messageId: msg.id,
                                            isStarred: !msg.isStarred
                                        )
                                    }
                                } label: {
                                    Label(
                                        msg.isStarred ? "取消星标" : "加星标",
                                        systemImage: msg.isStarred ? "star.slash" : "star.fill"
                                    )
                                }
                                .tint(.orange)
                            }
                        }
                        .contextMenu {
                            messageContextMenu(msg)
                        }
                }

                if store.hasMoreMessages {
                    HStack(spacing: 8) {
                        Spacer()
                        if store.isLoadingMoreMessages {
                            ProgressView()
                                .controlSize(.small)
                            Text("正在加载更多…")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        } else {
                            Button("加载更多邮件") {
                                Task { await store.loadMoreMessages() }
                            }
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        }
                        Spacer()
                    }
                    .padding(.vertical, 10)
                    .listRowSeparator(.hidden)
                    .listRowBackground(Color.clear)
                    .onAppear {
                        Task { await store.loadMoreMessages() }
                    }
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .refreshable {
                await store.syncCurrentScope(silent: false)
            }
        }
    }

    // MARK: - Dual Adaptive Message Rows (ZERO Account Dot Under Cards)

    @ViewBuilder
    private func messageRowContainer(_ msg: FfiMessageSummary) -> some View {
        let isSelected = store.selectedMessageId == msg.id
        let alias = extractRecipientAlias(
            toRaw: msg.toRaw,
            accountEmail: msg.accountEmail,
            aliasDomains: store.settings?.aliasDomains ?? []
        )

        Group {
            if useWideMultiColumnRow {
                fullWidthHorizontalRow(msg: msg, isSelected: isSelected, alias: alias)
            } else {
                splitPaneVerticalCard(msg: msg, isSelected: isSelected, alias: alias)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture {
            store.selectMessage(msg.id, darkMode: colorScheme == .dark)
        }
    }

    /// Full-width multi-column row (reader closed on regular width):
    /// 3px unread/selected left bar + 160pt bold Sender + Subject & inline Snippet + pills + timestamp.
    private func fullWidthHorizontalRow(
        msg: FfiMessageSummary,
        isSelected: Bool,
        alias: String?
    ) -> some View {
        let sender = msg.fromName.isEmpty ? msg.fromEmail : msg.fromName
        let subject = msg.subject.isEmpty ? "(无主题)" : msg.subject
        let snippet = msg.snippet.trimmingCharacters(in: .whitespacesAndNewlines)

        return HStack(alignment: .center, spacing: 12) {
            leftAccentBar(isSelected: isSelected, isUnread: !msg.isReadLocal)
                .frame(height: 30)

            HStack(spacing: 5) {
                if msg.isStarred {
                    Image(systemName: "star.fill")
                        .font(.caption2)
                        .foregroundStyle(.orange)
                }
                Text(sender)
                    .font(.subheadline.weight(msg.isReadLocal ? .medium : .bold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
            }
            .frame(width: 160, alignment: .leading)

            HStack(spacing: 6) {
                Text(subject)
                    .font(.subheadline.weight(msg.isReadLocal ? .regular : .semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .layoutPriority(1)

                if !snippet.isEmpty {
                    Text("— \(snippet)")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            HStack(spacing: 6) {
                if let otp = msg.otpCode, !otp.isEmpty {
                    otpQuickCopyPill(code: otp, dateTs: msg.dateTs)
                }
                if msg.category != .general {
                    categoryPill(msg.category)
                }
                if let alias {
                    aliasPill(alias, maxWidth: 132)
                }
            }
            .fixedSize(horizontal: true, vertical: false)

            Text(formatRelativeTime(msg.dateTs))
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
                .frame(minWidth: 56, alignment: .trailing)
        }
        .padding(.vertical, 6)
        .padding(.horizontal, 4)
    }

    /// Crisp 3-level vertical card (split-pane open or compact width):
    /// Sender bold -> Subject semibold -> Snippet secondary + compact OTP/category/alias pills.
    private func splitPaneVerticalCard(
        msg: FfiMessageSummary,
        isSelected: Bool,
        alias: String?
    ) -> some View {
        let sender = msg.fromName.isEmpty ? msg.fromEmail : msg.fromName
        let subject = msg.subject.isEmpty ? "(无主题)" : msg.subject
        let snippet = msg.snippet.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasOtp = !(msg.otpCode ?? "").isEmpty
        let hasPills = hasOtp || msg.category != .general || alias != nil

        return HStack(alignment: .top, spacing: 10) {
            leftAccentBar(isSelected: isSelected, isUnread: !msg.isReadLocal)
                .frame(minHeight: hasPills ? 62 : 48)

            VStack(alignment: .leading, spacing: 4) {
                // Level 1: Bold Sender + Star + Relative Time
                HStack(spacing: 6) {
                    Text(sender)
                        .font(.subheadline.weight(msg.isReadLocal ? .semibold : .bold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    if msg.isStarred {
                        Image(systemName: "star.fill")
                            .font(.caption2)
                            .foregroundStyle(.orange)
                    }

                    Spacer(minLength: 6)

                    Text(formatRelativeTime(msg.dateTs))
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                }

                // Level 2: Semibold Subject
                Text(subject)
                    .font(.subheadline.weight(msg.isReadLocal ? .regular : .semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                // Level 3: Secondary Snippet
                if !snippet.isEmpty {
                    Text(snippet)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }

                // Compact OTP / Category / Recipient Alias pills (NO account dot)
                if hasPills {
                    HStack(spacing: 6) {
                        if let otp = msg.otpCode, !otp.isEmpty {
                            otpQuickCopyPill(code: otp, dateTs: msg.dateTs)
                        }
                        if msg.category != .general {
                            categoryPill(msg.category)
                        }
                        if let alias {
                            aliasPill(alias, maxWidth: 140)
                        }
                    }
                    .padding(.top, 2)
                }
            }
        }
        .padding(.vertical, 5)
        .padding(.horizontal, 4)
    }

    private func leftAccentBar(isSelected: Bool, isUnread: Bool) -> some View {
        RoundedRectangle(cornerRadius: 1.5, style: .continuous)
            .fill(
                isSelected
                    ? palette.accent
                    : (isUnread ? palette.accent.opacity(0.85) : Color.clear)
            )
            .frame(width: 3)
    }

    private func otpQuickCopyPill(code: String, dateTs: Int64) -> some View {
        let fresh = isOtpFresh(dateTs: dateTs)
        let tint = fresh ? categoryTintColor(.otp) : Color.secondary

        return Button {
            copyToSystemPasteboard(code)
            store.showToast("已复制验证码 \(code)")
        } label: {
            HStack(spacing: 4) {
                Text(formatOtpDisplay(code))
                    .font(.caption2.monospaced().weight(.bold))
                Image(systemName: "doc.on.doc")
                    .font(.system(size: 9, weight: .semibold))
            }
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(tint.opacity(0.14), in: Capsule())
            .foregroundStyle(tint)
        }
        .buttonStyle(.borderless)
        .accessibilityLabel("复制验证码 \(code)")
    }

    private func categoryPill(_ category: FfiMailCategory) -> some View {
        let tint = categoryTintColor(category)
        return Text(categoryLabel(category))
            .font(.caption2.weight(.semibold))
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(tint.opacity(0.13), in: Capsule())
            .foregroundStyle(tint)
    }

    private func aliasPill(_ alias: String, maxWidth: CGFloat) -> some View {
        Button {
            copyToSystemPasteboard(alias)
            store.showToast("已复制收件别名：\(alias)")
        } label: {
            HStack(spacing: 3) {
                Image(systemName: "at")
                    .font(.system(size: 9, weight: .semibold))
                Text(alias)
                    .font(.caption2.weight(.medium))
                    .lineLimit(1)
            }
            .frame(maxWidth: maxWidth, alignment: .leading)
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(palette.accentSoft, in: Capsule())
            .foregroundStyle(palette.accent)
        }
        .buttonStyle(.borderless)
        .accessibilityLabel("复制收件别名 \(alias)")
    }

    // MARK: - Trackpad Right-Click & Long-Press Context Menu

    @ViewBuilder
    private func messageContextMenu(_ msg: FfiMessageSummary) -> some View {
        let alias = extractRecipientAlias(
            toRaw: msg.toRaw,
            accountEmail: msg.accountEmail,
            aliasDomains: store.settings?.aliasDomains ?? []
        )
        let senderState = resolveSenderNotificationState(
            fromEmail: msg.fromEmail,
            vipSenders: store.settings?.vipSenders ?? [],
            mutedSenders: store.settings?.mutedSenders ?? []
        )

        Button {
            openComposeFromContextMenu(for: msg, kind: .reply)
        } label: {
            Label("回复", systemImage: "arrowshape.turn.up.left")
        }

        Button {
            openComposeFromContextMenu(for: msg, kind: .replyAll)
        } label: {
            Label("回复全部", systemImage: "arrowshape.turn.up.left.2")
        }

        Button {
            openComposeFromContextMenu(for: msg, kind: .forward)
        } label: {
            Label("转发", systemImage: "arrowshape.turn.up.right")
        }

        if let otp = msg.otpCode, !otp.isEmpty {
            Divider()
            Button {
                copyToSystemPasteboard(otp)
                store.showToast("已复制验证码 \(otp)")
            } label: {
                Label("复制验证码 \(formatOtpDisplay(otp))", systemImage: "doc.on.doc")
            }
        }

        if let alias {
            Button {
                copyToSystemPasteboard(alias)
                store.showToast("已复制收件别名：\(alias)")
            } label: {
                Label("复制收件别名", systemImage: "at.badge.plus")
            }
        }

        Divider()

        Button {
            Task { await store.toggleRead(messageId: msg.id, isRead: !msg.isReadLocal) }
        } label: {
            Label(
                msg.isReadLocal ? "标为未读" : "标为已读",
                systemImage: msg.isReadLocal ? "envelope.badge" : "envelope.open"
            )
        }

        Button {
            Task { await store.toggleStar(messageId: msg.id, isStarred: !msg.isStarred) }
        } label: {
            Label(
                msg.isStarred ? "取消星标" : "加星标",
                systemImage: msg.isStarred ? "star.slash" : "star.fill"
            )
        }

        if msg.folder == .trash {
            Button {
                Task { await store.restoreMessage(msg.id) }
            } label: {
                Label("放回原处", systemImage: "arrow.uturn.backward")
            }
        }

        if !msg.fromEmail.isEmpty {
            Divider()

            Button {
                Task { await store.toggleVipSender(msg.fromEmail) }
            } label: {
                Label(
                    senderState == .vip ? "取消重要发件人" : "设为重要发件人 (VIP)",
                    systemImage: senderState == .vip ? "bell.badge.fill" : "bell.badge"
                )
            }

            Button {
                Task { await store.toggleMutedSender(msg.fromEmail) }
            } label: {
                Label(
                    senderState == .muted ? "取消静音此发件人" : "静音此发件人",
                    systemImage: senderState == .muted ? "bell" : "bell.slash"
                )
            }
        }

        Divider()

        Button(role: .destructive) {
            if msg.folder == .trash {
                pendingPermanentDeleteMessage = msg
            } else {
                Task { await store.deleteMessage(msg.id) }
            }
        } label: {
            Label(
                msg.folder == .trash ? "彻底删除" : "移至回收站",
                systemImage: "trash"
            )
        }
    }

    private func openComposeFromContextMenu(for msg: FfiMessageSummary, kind: ContextComposeKind) {
        if let loaded = store.selectedDetail, loaded.summary.id == msg.id {
            dispatchCompose(detail: loaded, kind: kind)
            return
        }
        guard let client = store.client else {
            store.showToast("核心服务未就绪", isError: true)
            return
        }
        let loadRemoteImages = store.settings?.autoLoadRemoteImages ?? true
        let darkMode = colorScheme == .dark
        let preserveUnread = !msg.isReadLocal

        Task { @MainActor in
            do {
                let detail = try await client.getMessageDetail(
                    messageId: msg.id,
                    loadRemoteImages: loadRemoteImages,
                    darkMode: darkMode,
                    preserveUnread: preserveUnread
                )
                dispatchCompose(detail: detail, kind: kind)
            } catch {
                store.showToast(friendlyError(error), isError: true)
            }
        }
    }

    private func dispatchCompose(detail: FfiMessageDetail, kind: ContextComposeKind) {
        switch kind {
        case .reply:
            onCompose(.reply(detail), detail.summary.accountId)
        case .replyAll:
            onCompose(.replyAll(detail), detail.summary.accountId)
        case .forward:
            onCompose(.forward(detail), detail.summary.accountId)
        }
    }

    // MARK: - Empty States

    private var onboardingEmptyState: some View {
        VStack(spacing: 16) {
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .fill(palette.accentSoft)
                .frame(width: 68, height: 68)
                .overlay {
                    Image(systemName: "envelope.badge.shield.half.filled")
                        .font(.system(size: 30, weight: .semibold))
                        .foregroundStyle(palette.accent)
                }

            Text("欢迎使用 MailDock")
                .font(.title2.weight(.bold))

            Text("添加您的邮箱账号，或从桌面端 / 手机端扫码加密导入配置，即刻享受多邮箱聚合、验证码识别与账号库管理。")
                .font(.callout)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 420)

            HStack(spacing: 12) {
                Button {
                    onAddAccount()
                } label: {
                    Label("添加邮箱账号", systemImage: "plus.circle.fill")
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 6)
                }
                .buttonStyle(.borderedProminent)
                .tint(palette.accent)

                Button {
                    onOpenTransfer()
                } label: {
                    Label("扫码导入配置", systemImage: "qrcode.viewfinder")
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 6)
                }
                .buttonStyle(.bordered)
            }
            .padding(.top, 4)
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var emptyMessagesState: some View {
        let hasActiveFilter = !store.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || store.activeCategory != nil

        return VStack(spacing: 12) {
            Image(systemName: hasActiveFilter ? "line.3.horizontal.decrease.circle" : "tray")
                .font(.system(size: 38))
                .foregroundStyle(.tertiary)

            Text(hasActiveFilter ? "没有匹配的邮件" : "当前列表为空")
                .font(.headline)
                .foregroundStyle(.secondary)

            Text(hasActiveFilter ? "尝试切换分类筛选或清除搜索关键字。" : "下拉列表或点击右上角刷新以同步最新邮件。")
                .font(.caption)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            if hasActiveFilter {
                Button("清除筛选") {
                    store.setCategory(nil)
                    store.setSearchQuery("")
                }
                .buttonStyle(.bordered)
            } else {
                Button {
                    Task { await store.syncCurrentScope(silent: false) }
                } label: {
                    Label("立即同步", systemImage: "arrow.clockwise")
                }
                .buttonStyle(.bordered)
                .disabled(store.isSyncing)
            }
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
