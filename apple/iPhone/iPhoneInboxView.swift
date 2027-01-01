import Foundation
import SwiftUI
import UIKit

private enum ContextComposeAction {
    case reply
    case replyAll
    case forward
}

struct IPhoneInboxView: View {
    @ObservedObject var store: MailDockStore
    @ObservedObject var coordinator: IPhoneAppCoordinator
    let onAddAccount: () -> Void
    let onOpenTransfer: () -> Void
    let onCompose: (ComposeMode) -> Void

    @Environment(\.colorScheme) private var colorScheme

    @State private var showEmptyTrashConfirm: Bool = false
    @State private var pendingPermanentDeleteId: String? = nil

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private var isViewingTrashFolder: Bool {
        store.quickView == .folder && store.activeFolder == .trash
    }

    private var hasActiveFilters: Bool {
        store.activeCategory != nil || !store.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        Group {
            if store.accounts.isEmpty {
                onboardingEmptyState
            } else {
                VStack(spacing: 0) {
                    searchAndCategoryHeader

                    if isViewingTrashFolder && !store.messages.isEmpty {
                        trashEmptyBanner
                    }

                    Divider()

                    messageListArea
                }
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
            Text("将永久删除当前范围下服务器 IMAP 回收站及本地缓存中的所有邮件，此操作不可恢复。")
        }
        .confirmationDialog(
            "彻底删除这封邮件？",
            isPresented: Binding(
                get: { pendingPermanentDeleteId != nil },
                set: { presented in
                    if !presented { pendingPermanentDeleteId = nil }
                }
            ),
            titleVisibility: .visible
        ) {
            Button("彻底删除", role: .destructive) {
                if let id = pendingPermanentDeleteId {
                    pendingPermanentDeleteId = nil
                    Task { await store.deleteMessage(id) }
                }
            }
            Button("取消", role: .cancel) {
                pendingPermanentDeleteId = nil
            }
        } message: {
            Text("将从服务器 IMAP 回收站与本地彻底删除，无法恢复。")
        }
    }

    // MARK: - Search Bar & 6 Category Filter Pills

    private var searchAndCategoryHeader: some View {
        VStack(spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)

                TextField(
                    "搜索主题、发件人或验证码",
                    text: Binding(
                        get: { store.searchQuery },
                        set: { store.setSearchQuery($0) }
                    )
                )
                .textFieldStyle(.plain)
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
            .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(palette.subtleBorder, lineWidth: 0.75)
            }
            .padding(.horizontal, 14)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(categoryFilterChoices.enumerated()), id: \.offset) { _, category in
                        let isSelected = store.activeCategory == category
                        Button {
                            store.setCategory(category)
                        } label: {
                            HStack(spacing: 5) {
                                if let category {
                                    Circle()
                                        .fill(isSelected ? palette.onAccent : categoryTintColor(category))
                                        .frame(width: 6, height: 6)
                                }
                                Text(categoryLabel(category))
                                    .font(.caption.weight(isSelected ? .semibold : .medium))
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(
                                isSelected ? palette.accent : palette.cardSurface,
                                in: Capsule()
                            )
                            .foregroundStyle(isSelected ? palette.onAccent : .primary)
                            .overlay {
                                Capsule()
                                    .strokeBorder(palette.subtleBorder, lineWidth: isSelected ? 0 : 0.75)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
            }
        }
        .padding(.top, 8)
        .padding(.bottom, 10)
    }

    // MARK: - Trash-Only Empty Banner

    private var trashEmptyBanner: some View {
        let count = max(Int(store.folderCounts.trash), store.messages.count)
        return HStack(spacing: 10) {
            Image(systemName: "trash")
                .font(.subheadline)
                .foregroundStyle(.red)

            VStack(alignment: .leading, spacing: 2) {
                Text("回收站共 \(count) 封邮件")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary)
                Text("右滑可放回原处，左滑或清空将永久删除")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }

            Spacer(minLength: 8)

            Button(role: .destructive) {
                showEmptyTrashConfirm = true
            } label: {
                if store.isEmptyingTrash {
                    ProgressView()
                        .controlSize(.small)
                        .padding(.horizontal, 8)
                } else {
                    Text("清空回收站")
                        .font(.caption.weight(.semibold))
                }
            }
            .buttonStyle(.bordered)
            .tint(.red)
            .disabled(store.isEmptyingTrash)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(Color.red.opacity(palette.isDark ? 0.14 : 0.08))
    }

    // MARK: - Message List & Empty States

    @ViewBuilder
    private var messageListArea: some View {
        if store.isLoadingMessages && store.messages.isEmpty {
            VStack(spacing: 12) {
                ProgressView()
                Text("正在加载邮件…")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .padding(.bottom, 84)
        } else if store.messages.isEmpty {
            ScrollView {
                VStack(spacing: 12) {
                    Image(systemName: isViewingTrashFolder ? "trash" : "tray")
                        .font(.system(size: 38))
                        .foregroundStyle(.tertiary)
                    Text(emptyListTitle)
                        .font(.headline)
                        .foregroundStyle(.secondary)
                    Text(emptyListSubtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    if hasActiveFilters {
                        Button("清除筛选条件") {
                            store.setCategory(nil)
                            store.setSearchQuery("")
                        }
                        .font(.caption.weight(.medium))
                        .buttonStyle(.bordered)
                    }
                }
                .padding(.horizontal, 28)
                .padding(.top, 90)
                .padding(.bottom, 120)
                .frame(maxWidth: .infinity)
            }
            .refreshable {
                await store.syncCurrentScope()
            }
        } else {
            List {
                ForEach(store.messages) { msg in
                    IPhoneMessageRow(
                        message: msg,
                        palette: palette,
                        aliasDomains: store.settings?.aliasDomains ?? [],
                        onCopyOtp: { otp in
                            copyToSystemPasteboard(otp)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            store.showToast("已复制验证码 \(otp)")
                        },
                        onCopyAlias: { alias in
                            copyToSystemPasteboard(alias)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            store.showToast("已复制收件别名：\(alias)")
                        }
                    )
                    .contentShape(Rectangle())
                    .onTapGesture {
                        store.selectMessage(msg.id, darkMode: colorScheme == .dark)
                        coordinator.activeDetailMessageId = msg.id
                    }
                    .accessibilityAddTraits(.isButton)
                    .listRowInsets(EdgeInsets(top: 10, leading: 14, bottom: 10, trailing: 14))
                    .listRowBackground(Color.clear)
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        if msg.folder == .trash {
                            Button(role: .destructive) {
                                pendingPermanentDeleteId = msg.id
                            } label: {
                                Label("彻底删除", systemImage: "trash.slash")
                            }
                        } else {
                            Button(role: .destructive) {
                                Task { await store.deleteMessage(msg.id) }
                            } label: {
                                Label("删除", systemImage: "trash")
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
                                let nextRead = !msg.isReadLocal
                                Task {
                                    await store.toggleRead(messageId: msg.id, isRead: nextRead)
                                    store.showToast(nextRead ? "已标为已读" : "已标为未读")
                                }
                            } label: {
                                Label(
                                    msg.isReadLocal ? "标为未读" : "标为已读",
                                    systemImage: msg.isReadLocal ? "envelope.badge" : "envelope.open"
                                )
                            }
                            .tint(palette.accent)

                            Button {
                                Task { await store.toggleStar(messageId: msg.id, isStarred: !msg.isStarred) }
                            } label: {
                                Label(
                                    msg.isStarred ? "取消星标" : "加星标",
                                    systemImage: msg.isStarred ? "star" : "star.fill"
                                )
                            }
                            .tint(.orange)
                        }
                    }
                    .contextMenu {
                        messageContextMenu(for: msg)
                    }
                    .onAppear {
                        if msg.id == store.messages.last?.id,
                           store.hasMoreMessages,
                           !store.isLoadingMoreMessages {
                            Task { await store.loadMoreMessages() }
                        }
                    }
                }

                if store.isLoadingMoreMessages {
                    HStack {
                        Spacer()
                        ProgressView()
                            .controlSize(.small)
                        Spacer()
                    }
                    .listRowSeparator(.hidden)
                    .listRowBackground(Color.clear)
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .contentMargins(.bottom, 108, for: .scrollContent)
            .refreshable {
                await store.syncCurrentScope()
            }
        }
    }

    // MARK: - Long-Press Context Menu

    @ViewBuilder
    private func messageContextMenu(for msg: FfiMessageSummary) -> some View {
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
        let hasSenderEmail = !msg.fromEmail.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty

        Button {
            Task { await openCompose(for: msg, action: .reply) }
        } label: {
            Label("回复", systemImage: "arrowshape.turn.up.left")
        }

        Button {
            Task { await openCompose(for: msg, action: .replyAll) }
        } label: {
            Label("回复全部", systemImage: "arrowshape.turn.up.left.2")
        }

        Button {
            Task { await openCompose(for: msg, action: .forward) }
        } label: {
            Label("转发", systemImage: "arrowshape.turn.up.right")
        }

        if let otp = msg.otpCode, !otp.isEmpty {
            Button {
                copyToSystemPasteboard(otp)
                store.showToast("已复制验证码 \(otp)")
            } label: {
                Label("复制验证码", systemImage: "doc.on.doc")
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
            let nextRead = !msg.isReadLocal
            Task {
                await store.toggleRead(messageId: msg.id, isRead: nextRead)
                store.showToast(nextRead ? "已标为已读" : "已标为未读")
            }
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
                systemImage: msg.isStarred ? "star" : "star.fill"
            )
        }

        if msg.folder == .trash {
            Button {
                Task { await store.restoreMessage(msg.id) }
            } label: {
                Label("放回原处", systemImage: "arrow.uturn.backward")
            }
        }

        if hasSenderEmail {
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

        if msg.folder == .trash {
            Button(role: .destructive) {
                pendingPermanentDeleteId = msg.id
            } label: {
                Label("彻底删除", systemImage: "trash.slash")
            }
        } else {
            Button(role: .destructive) {
                Task { await store.deleteMessage(msg.id) }
            } label: {
                Label("移至回收站", systemImage: "trash")
            }
        }
    }

    private func openCompose(for msg: FfiMessageSummary, action: ContextComposeAction) async {
        let detail: FfiMessageDetail
        if let loaded = store.selectedDetail, loaded.summary.id == msg.id {
            detail = loaded
        } else {
            guard let client = store.client else {
                store.showToast("核心服务尚未就绪", isError: true)
                return
            }
            do {
                detail = try await client.getMessageDetail(
                    messageId: msg.id,
                    loadRemoteImages: store.settings?.autoLoadRemoteImages ?? true,
                    darkMode: colorScheme == .dark,
                    preserveUnread: !msg.isReadLocal
                )
            } catch {
                store.showToast(friendlyError(error), isError: true)
                return
            }
        }

        switch action {
        case .reply:
            onCompose(.reply(detail))
        case .replyAll:
            onCompose(.replyAll(detail))
        case .forward:
            onCompose(.forward(detail))
        }
    }

    // MARK: - Onboarding Empty State

    private var onboardingEmptyState: some View {
        ScrollView {
            VStack(spacing: 18) {
                Image(systemName: "envelope.badge.shield.half.filled")
                    .font(.system(size: 52))
                    .foregroundStyle(palette.accent)
                    .padding(.top, 48)

                VStack(spacing: 8) {
                    Text("欢迎使用 MailDock")
                        .font(.title2.weight(.bold))
                    Text("多邮箱聚合收件、智能验证码提取、回收站安全管理与端到端加密跨端同步。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }

                VStack(spacing: 12) {
                    Button {
                        onAddAccount()
                    } label: {
                        Label("添加邮箱账号", systemImage: "plus.circle.fill")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(palette.accent)

                    Button {
                        onOpenTransfer()
                    } label: {
                        Label("扫码导入配置", systemImage: "qrcode.viewfinder")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                    }
                    .buttonStyle(.bordered)
                }
                .padding(.top, 8)
            }
            .padding(.horizontal, 28)
            .padding(.bottom, 120)
            .frame(maxWidth: .infinity)
        }
    }

    private var emptyListTitle: String {
        if hasActiveFilters {
            return "没有匹配的邮件"
        }
        if isViewingTrashFolder {
            return "回收站为空"
        }
        return "暂无邮件"
    }

    private var emptyListSubtitle: String {
        if hasActiveFilters {
            return "尝试更换搜索关键词或切换到「全部」分类。"
        }
        if isViewingTrashFolder {
            return "已删除的邮件会暂存在回收站中，方便随时放回原处。"
        }
        return "下拉刷新即可从服务器同步最新邮件。"
    }
}

// MARK: - iPhone Message Row (Zero Redundant Account Dot)

private struct IPhoneMessageRow: View {
    let message: FfiMessageSummary
    let palette: MailDockThemePalette
    let aliasDomains: [String]
    let onCopyOtp: (String) -> Void
    let onCopyAlias: (String) -> Void

    private var isUnread: Bool { !message.isReadLocal }

    private var senderTitle: String {
        let name = message.fromName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !name.isEmpty { return name }
        let email = message.fromEmail.trimmingCharacters(in: .whitespacesAndNewlines)
        return email.isEmpty ? "未知发件人" : email
    }

    private var subjectTitle: String {
        let cleaned = message.subject.trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? "(无主题)" : cleaned
    }

    private var trimmedSnippet: String {
        message.snippet.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var trimmedOtp: String? {
        guard let raw = message.otpCode?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else {
            return nil
        }
        return raw
    }

    private var recipientAlias: String? {
        extractRecipientAlias(
            toRaw: message.toRaw,
            accountEmail: message.accountEmail,
            aliasDomains: aliasDomains
        )
    }

    private var hasMetaPills: Bool {
        trimmedOtp != nil || message.category != .general || recipientAlias != nil
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            // Level 1: Unread dot + Sender + Star + Relative Time
            HStack(alignment: .center, spacing: 6) {
                if isUnread {
                    Circle()
                        .fill(palette.accent)
                        .frame(width: 6, height: 6)
                }

                Text(senderTitle)
                    .font(.subheadline.weight(isUnread ? .bold : .semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                Spacer(minLength: 8)

                if message.isStarred {
                    Image(systemName: "star.fill")
                        .font(.caption2)
                        .foregroundStyle(.orange)
                }

                Text(formatRelativeTime(message.dateTs))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }

            // Level 2: Subject
            Text(subjectTitle)
                .font(.subheadline.weight(isUnread ? .semibold : .regular))
                .foregroundStyle(isUnread ? Color.primary : Color.primary.opacity(0.88))
                .lineLimit(1)

            // Level 3: Snippet
            if !trimmedSnippet.isEmpty {
                Text(trimmedSnippet)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }

            // Optional Compact Pill Row (OTP / Category / Recipient Alias)
            if hasMetaPills {
                HStack(spacing: 6) {
                    if let otp = trimmedOtp {
                        let fresh = isOtpFresh(dateTs: message.dateTs)
                        Button {
                            onCopyOtp(otp)
                        } label: {
                            HStack(spacing: 4) {
                                Text(formatOtpDisplay(otp))
                                    .font(.system(.caption, design: .monospaced).weight(.semibold))
                                Image(systemName: "doc.on.doc")
                                    .font(.system(size: 10, weight: .semibold))
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3.5)
                            .background(
                                fresh ? palette.accentSoft : Color.secondary.opacity(0.12),
                                in: Capsule()
                            )
                            .foregroundStyle(fresh ? palette.accent : .secondary)
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel("复制验证码 \(otp)")
                    }

                    if message.category != .general {
                        let tint = categoryTintColor(message.category)
                        Text(categoryLabel(message.category))
                            .font(.caption2.weight(.medium))
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(tint.opacity(0.14), in: Capsule())
                            .foregroundStyle(tint)
                    }

                    if let alias = recipientAlias {
                        Button {
                            onCopyAlias(alias)
                        } label: {
                            HStack(spacing: 3) {
                                Image(systemName: "at.badge.plus")
                                    .font(.system(size: 9, weight: .semibold))
                                Text(alias)
                                    .font(.caption2.weight(.medium))
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(palette.accentSoft, in: Capsule())
                            .foregroundStyle(palette.accent)
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel("复制收件别名 \(alias)")
                    }
                }
                .padding(.top, 2)
            }
        }
    }
}
