import Foundation
import SwiftUI

/// Cross-platform full email reader.
/// Intentionally omits redundant `🟢 + account name` dot badges on reader headers.
public struct MessageDetailView: View {
    @ObservedObject public var store: MailDockStore
    @Environment(\.colorScheme) private var colorScheme

    public let onReply: (FfiMessageDetail) -> Void
    public let onReplyAll: (FfiMessageDetail) -> Void
    public let onForward: (FfiMessageDetail) -> Void
    public let onClose: (() -> Void)?

    @State private var htmlMode: Bool = true
    @State private var manualLoadRemoteImages: Bool = false
    @State private var darkReaderEnabled: Bool = true
    @State private var showPermanentDeleteConfirm: Bool = false

    public init(
        store: MailDockStore,
        onReply: @escaping (FfiMessageDetail) -> Void,
        onReplyAll: @escaping (FfiMessageDetail) -> Void,
        onForward: @escaping (FfiMessageDetail) -> Void,
        onClose: (() -> Void)? = nil
    ) {
        self.store = store
        self.onReply = onReply
        self.onReplyAll = onReplyAll
        self.onForward = onForward
        self.onClose = onClose
    }

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private var shouldLoadRemoteImages: Bool {
        (store.settings?.autoLoadRemoteImages ?? true) || manualLoadRemoteImages
    }

    public var body: some View {
        Group {
            if let detail = store.selectedDetail {
                detailBody(detail)
            } else if store.isLoadingDetail {
                VStack(spacing: 12) {
                    ProgressView()
                    Text("正在加载邮件…")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let error = store.detailError {
                VStack(spacing: 12) {
                    Image(systemName: "exclamationmark.triangle")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(error)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    if let messageId = store.selectedMessageId {
                        Button("重试") {
                            Task {
                                await store.loadDetail(
                                    messageId: messageId,
                                    loadRemoteImages: shouldLoadRemoteImages,
                                    darkMode: colorScheme == .dark && darkReaderEnabled
                                )
                            }
                        }
                        .buttonStyle(.borderedProminent)
                    }
                }
                .padding(24)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                VStack(spacing: 10) {
                    Image(systemName: "envelope.open")
                        .font(.system(size: 36))
                        .foregroundStyle(.tertiary)
                    Text("选择一封邮件开始阅读")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .onChange(of: store.selectedMessageId) { _, _ in
            manualLoadRemoteImages = false
            darkReaderEnabled = colorScheme == .dark
        }
        .confirmationDialog(
            "彻底删除这封邮件？",
            isPresented: $showPermanentDeleteConfirm,
            titleVisibility: .visible
        ) {
            Button("彻底删除", role: .destructive) {
                if let id = store.selectedDetail?.summary.id {
                    Task { await store.deleteMessage(id) }
                }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("彻底删除后无法从回收站恢复。")
        }
    }

    @ViewBuilder
    private func detailBody(_ detail: FfiMessageDetail) -> some View {
        let summary = detail.summary
        let canRenderHtml = summary.hasHtml && !(detail.sanitizedHtml ?? "").isEmpty
        let recipientAlias = extractRecipientAlias(
            toRaw: detail.toRaw,
            accountEmail: summary.accountEmail,
            aliasDomains: store.settings?.aliasDomains ?? []
        )
        let senderState = resolveSenderNotificationState(
            fromEmail: summary.fromEmail,
            vipSenders: store.settings?.vipSenders ?? [],
            mutedSenders: store.settings?.mutedSenders ?? []
        )

        VStack(spacing: 0) {
            headerToolbar(detail: detail, canRenderHtml: canRenderHtml)
            Divider()

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    // Subject + folder/category pills (no redundant account dot)
                    VStack(alignment: .leading, spacing: 8) {
                        Text(summary.subject.isEmpty ? "(无主题)" : summary.subject)
                            .font(.title3.weight(.semibold))
                            .textSelection(.enabled)

                        HStack(spacing: 8) {
                            Label(folderLabel(summary.folder), systemImage: folderSystemImage(summary.folder))
                                .font(.caption.weight(.medium))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(palette.accentSoft, in: Capsule())
                                .foregroundStyle(palette.accent)

                            if summary.category != .general {
                                Text(categoryLabel(summary.category))
                                    .font(.caption.weight(.medium))
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 3)
                                    .background(categoryTintColor(summary.category).opacity(0.14), in: Capsule())
                                    .foregroundStyle(categoryTintColor(summary.category))
                            }

                            Spacer()

                            Text(formatFullDateTime(summary.dateTs))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }

                    // Sender metadata + VIP/Mute quick controls
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Text(summary.fromName.isEmpty ? summary.fromEmail : summary.fromName)
                                .font(.subheadline.weight(.semibold))
                                .textSelection(.enabled)
                            if !summary.fromEmail.isEmpty && summary.fromEmail != summary.fromName {
                                Text("<\(summary.fromEmail)>")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                                    .textSelection(.enabled)
                            }
                            Spacer()
                            if !summary.fromEmail.isEmpty {
                                HStack(spacing: 6) {
                                    Button {
                                        Task { await store.toggleVipSender(summary.fromEmail) }
                                    } label: {
                                        Label(
                                            senderState == .vip ? "VIP" : "设VIP",
                                            systemImage: senderState == .vip ? "bell.badge.fill" : "bell.badge"
                                        )
                                        .font(.caption)
                                    }
                                    .buttonStyle(.bordered)
                                    .tint(senderState == .vip ? palette.accent : .secondary)

                                    Button {
                                        Task { await store.toggleMutedSender(summary.fromEmail) }
                                    } label: {
                                        Label(
                                            senderState == .muted ? "已静音" : "静音",
                                            systemImage: senderState == .muted ? "bell.slash.fill" : "bell.slash"
                                        )
                                        .font(.caption)
                                    }
                                    .buttonStyle(.bordered)
                                    .tint(senderState == .muted ? .orange : .secondary)
                                }
                            }
                        }

                        if !detail.toRaw.isEmpty {
                            Text("收件人：\(detail.toRaw)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(2)
                                .textSelection(.enabled)
                        }

                        if let alias = recipientAlias {
                            Button {
                                copyToSystemPasteboard(alias)
                                store.showToast("已复制收件别名：\(alias)")
                            } label: {
                                HStack(spacing: 6) {
                                    Image(systemName: "at.badge.plus")
                                    Text("收件别名：\(alias)")
                                        .lineLimit(1)
                                    Image(systemName: "doc.on.doc")
                                        .font(.caption2)
                                }
                                .font(.caption.weight(.medium))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(palette.accentSoft, in: Capsule())
                                .foregroundStyle(palette.accent)
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    // Pinned OTP hero card
                    if let otp = summary.otpCode, !otp.isEmpty {
                        otpHeroCard(code: otp, dateTs: summary.dateTs)
                    }

                    // Action links
                    if !detail.actionLinks.isEmpty {
                        actionLinksSection(detail.actionLinks)
                    }

                    // Remote image banner
                    if detail.hasRemoteImages && !detail.remoteImagesLoaded {
                        HStack(spacing: 10) {
                            Image(systemName: "photo.badge.exclamationmark")
                                .foregroundStyle(.orange)
                            Text("已拦截远程图片以保护隐私")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Spacer()
                            Button("加载图片") {
                                manualLoadRemoteImages = true
                                Task {
                                    await store.loadDetail(
                                        messageId: summary.id,
                                        loadRemoteImages: true,
                                        darkMode: colorScheme == .dark && darkReaderEnabled
                                    )
                                }
                            }
                            .font(.caption.weight(.medium))
                            .buttonStyle(.bordered)
                        }
                        .padding(10)
                        .mailDockGlass(cornerRadius: 10)
                    }

                    // Body content
                    if htmlMode && canRenderHtml, let html = detail.sanitizedHtml {
                        MessageBodyWebView(
                            sanitizedHTML: html,
                            allowRemoteImages: detail.remoteImagesLoaded,
                            darkMode: colorScheme == .dark && darkReaderEnabled
                        ) { url in
                            Task {
                                if let safe = await store.parseHttpsUrlSafe(url.absoluteString) {
                                    openExternalURL(safe)
                                } else if url.scheme?.lowercased() == "mailto" {
                                    openExternalURL(url)
                                } else {
                                    store.showToast("已阻止不安全的外部链接", isError: true)
                                }
                            }
                        }
                        .frame(minHeight: 360)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .overlay {
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .strokeBorder(palette.subtleBorder, lineWidth: 0.75)
                        }
                    } else {
                        let bodyText = detail.textBody?.trimmingCharacters(in: .whitespacesAndNewlines)
                        Text((bodyText?.isEmpty == false ? bodyText! : summary.snippet))
                            .font(.body)
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(14)
                            .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                            .overlay {
                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    .strokeBorder(palette.subtleBorder, lineWidth: 0.75)
                            }
                    }

                    // Attachments
                    if !detail.attachments.isEmpty {
                        attachmentsSection(detail.attachments)
                    }
                }
                .padding(16)
            }

            Divider()
            bottomActionBar(detail: detail)
        }
    }

    @ViewBuilder
    private func headerToolbar(detail: FfiMessageDetail, canRenderHtml: Bool) -> some View {
        let summary = detail.summary
        HStack(spacing: 10) {
            if let onClose {
                Button(action: onClose) {
                    Image(systemName: "xmark")
                        .font(.subheadline.weight(.semibold))
                        .frame(width: 28, height: 28)
                }
                .buttonStyle(.borderless)
                .help("关闭阅读栏")
            }

            Spacer()

            Button {
                Task { await store.toggleStar(messageId: summary.id, isStarred: !summary.isStarred) }
            } label: {
                Image(systemName: summary.isStarred ? "star.fill" : "star")
                    .foregroundStyle(summary.isStarred ? Color.orange : Color.secondary)
            }
            .buttonStyle(.borderless)
            .help(summary.isStarred ? "取消星标" : "加星标")

            Button {
                let nextRead = !summary.isReadLocal
                Task {
                    await store.toggleRead(messageId: summary.id, isRead: nextRead)
                    store.showToast(nextRead ? "已标为已读" : "已标为未读")
                }
            } label: {
                Image(systemName: summary.isReadLocal ? "envelope.badge" : "envelope.open")
            }
            .buttonStyle(.borderless)
            .help(summary.isReadLocal ? "标为未读" : "标为已读")

            if canRenderHtml {
                Button {
                    htmlMode.toggle()
                } label: {
                    Image(systemName: htmlMode ? "text.alignleft" : "chevron.left.forwardslash.chevron.right")
                }
                .buttonStyle(.borderless)
                .help(htmlMode ? "切换纯文本" : "切换 HTML")

                if htmlMode && colorScheme == .dark {
                    Button {
                        darkReaderEnabled.toggle()
                        Task {
                            await store.loadDetail(
                                messageId: summary.id,
                                loadRemoteImages: shouldLoadRemoteImages,
                                darkMode: darkReaderEnabled
                            )
                        }
                    } label: {
                        Image(systemName: darkReaderEnabled ? "sun.max" : "moon")
                    }
                    .buttonStyle(.borderless)
                    .help(darkReaderEnabled ? "使用原始浅色正文" : "启用深色阅读")
                }
            }

            if summary.folder == .trash {
                Button {
                    Task { await store.restoreMessage(summary.id) }
                } label: {
                    Label("放回原处", systemImage: "arrow.uturn.backward")
                        .font(.caption.weight(.medium))
                }
                .buttonStyle(.bordered)
                .tint(palette.accent)
            }

            Button(role: .destructive) {
                if summary.folder == .trash {
                    showPermanentDeleteConfirm = true
                } else {
                    Task { await store.deleteMessage(summary.id) }
                }
            } label: {
                Image(systemName: "trash")
                    .foregroundStyle(.red)
            }
            .buttonStyle(.borderless)
            .help(summary.folder == .trash ? "彻底删除" : "移至回收站")
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }

    @ViewBuilder
    private func otpHeroCard(code: String, dateTs: Int64) -> some View {
        let fresh = isOtpFresh(dateTs: dateTs)
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text("验证码")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(fresh ? palette.accent : .secondary)
                    Text(fresh ? "15 分钟内有效" : "可能已过期")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                Text(formatOtpDisplay(code))
                    .font(.system(.title2, design: .monospaced).weight(.bold))
                    .foregroundStyle(fresh ? palette.accent : .secondary)
                    .textSelection(.enabled)
            }
            Spacer()
            Button {
                copyToSystemPasteboard(code)
                store.showToast("已复制验证码 \(code)")
            } label: {
                Label("复制验证码", systemImage: "doc.on.doc")
                    .font(.subheadline.weight(.medium))
            }
            .buttonStyle(.borderedProminent)
            .tint(palette.accent)
        }
        .padding(14)
        .mailDockGlass(cornerRadius: 12, tint: fresh ? palette.accent : nil)
    }

    @ViewBuilder
    private func actionLinksSection(_ links: [FfiActionLink]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("快捷操作链接")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
            ForEach(Array(links.enumerated()), id: \.offset) { _, link in
                Button {
                    Task {
                        if let safe = await store.parseHttpsUrlSafe(link.url) {
                            openExternalURL(safe)
                        } else {
                            store.showToast("已拦截非 HTTPS 链接", isError: true)
                        }
                    }
                } label: {
                    HStack {
                        Image(systemName: "arrow.up.right.square")
                        VStack(alignment: .leading, spacing: 2) {
                            Text(link.label)
                                .font(.subheadline.weight(.medium))
                            Text(link.domain)
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                    }
                    .padding(10)
                    .background(palette.accentSoft, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func attachmentsSection(_ attachments: [FfiAttachmentSummary]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("附件（\(attachments.count)）")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
            ForEach(attachments) { item in
                let isDownloading = store.downloadingAttachmentIds.contains(item.id)
                let localURL = item.localPath.flatMap { FileManager.default.fileExists(atPath: $0) ? URL(fileURLWithPath: $0) : nil }
                HStack(spacing: 10) {
                    Image(systemName: attachmentKindSystemImage(item.fileKind))
                        .foregroundStyle(palette.accent)
                        .frame(width: 24)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.filename)
                            .font(.subheadline.weight(.medium))
                            .lineLimit(1)
                        Text("\(attachmentKindLabel(item.fileKind)) · \(formatByteSize(item.sizeBytes))")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    if isDownloading {
                        ProgressView()
                            .controlSize(.small)
                    } else if let localURL {
                        ShareLink(item: localURL) {
                            Image(systemName: "square.and.arrow.up")
                        }
                        .buttonStyle(.borderless)
                        #if os(macOS)
                        Button {
                            openExternalURL(localURL)
                        } label: {
                            Image(systemName: "arrow.up.forward.app")
                        }
                        .buttonStyle(.borderless)
                        #endif
                    } else {
                        Button("下载") {
                            Task { _ = await store.downloadAttachment(item.id) }
                        }
                        .font(.caption.weight(.medium))
                        .buttonStyle(.bordered)
                    }
                }
                .padding(10)
                .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .strokeBorder(palette.subtleBorder, lineWidth: 0.75)
                }
            }
        }
    }

    @ViewBuilder
    private func bottomActionBar(detail: FfiMessageDetail) -> some View {
        HStack(spacing: 10) {
            Button {
                onReply(detail)
            } label: {
                Label("回复", systemImage: "arrowshape.turn.up.left")
            }
            .buttonStyle(.bordered)

            Button {
                onReplyAll(detail)
            } label: {
                Label("回复全部", systemImage: "arrowshape.turn.up.left.2")
            }
            .buttonStyle(.bordered)

            Button {
                onForward(detail)
            } label: {
                Label("转发", systemImage: "arrowshape.turn.up.right")
            }
            .buttonStyle(.bordered)

            Spacer()
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }
}
