import Foundation
import SwiftUI

public struct FilesHubView: View {
    @ObservedObject public var store: MailDockStore
    @Environment(\.colorScheme) private var colorScheme

    @State private var selectedKind: FfiAttachmentFileKind? = nil
    @State private var selectedAccountId: String = ""
    @State private var downloadedOnly: Bool = false
    @State private var searchText: String = ""
    @State private var showClearCacheConfirm: Bool = false

    public init(store: MailDockStore) {
        self.store = store
    }

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    private let kindChoices: [FfiAttachmentFileKind?] = [
        nil, .image, .document, .archive, .video, .audio, .other,
    ]

    public var body: some View {
        VStack(spacing: 0) {
            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass")
                            .foregroundStyle(.secondary)
                        TextField("搜索附件文件名", text: $searchText)
                            .textFieldStyle(.plain)
                            .onChange(of: searchText) { _, _ in
                                Task { await reload() }
                            }
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .strokeBorder(palette.subtleBorder, lineWidth: 0.75)
                    }

                    Picker("邮箱", selection: $selectedAccountId) {
                        Text("全部邮箱").tag("")
                        ForEach(store.accounts) { account in
                            Text(account.label).tag(account.id)
                        }
                    }
                    .labelsHidden()
                    .onChange(of: selectedAccountId) { _, _ in
                        Task { await reload() }
                    }

                    Toggle("仅已下载", isOn: $downloadedOnly)
                        .toggleStyle(.switch)
                        .labelsHidden()
                        .onChange(of: downloadedOnly) { _, _ in
                            Task { await reload() }
                        }
                    Text("已下载")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                // File-kind filter chips
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(Array(kindChoices.enumerated()), id: \.offset) { _, kind in
                            let selected = selectedKind == kind
                            Button {
                                selectedKind = kind
                                Task { await reload() }
                            } label: {
                                Text(attachmentKindLabel(kind))
                                    .font(.caption.weight(.medium))
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .background(
                                        selected ? palette.accent : palette.cardSurface,
                                        in: Capsule()
                                    )
                                    .foregroundStyle(selected ? palette.onAccent : .primary)
                                    .overlay {
                                        Capsule().strokeBorder(palette.subtleBorder, lineWidth: selected ? 0 : 0.75)
                                    }
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                // Cache stats bar
                HStack {
                    Text(
                        "已缓存 \(store.attachmentCacheStats.downloadedCount)/\(store.attachmentCacheStats.totalCount) 个文件 · \(formatByteSize(store.attachmentCacheStats.downloadedBytes))"
                    )
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    Spacer()
                    if store.attachmentCacheStats.downloadedCount > 0 {
                        Button("清理缓存", role: .destructive) {
                            showClearCacheConfirm = true
                        }
                        .font(.caption.weight(.medium))
                        .buttonStyle(.bordered)
                    }
                }
            }
            .padding(12)

            Divider()

            if store.isLoadingAttachments && store.attachments.isEmpty {
                ProgressView("正在加载附件…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if store.attachments.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "folder.badge.questionmark")
                        .font(.system(size: 36))
                        .foregroundStyle(.tertiary)
                    Text("暂无匹配的附件")
                        .font(.headline)
                        .foregroundStyle(.secondary)
                    Text("同步邮件后，所有邮件附件会自动索引到文件中心。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(24)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                List {
                    ForEach(store.attachments) { item in
                        attachmentRow(item)
                    }
                }
                .listStyle(.plain)
            }
        }
        .task {
            await reload()
        }
        .confirmationDialog(
            "清理本地附件缓存？",
            isPresented: $showClearCacheConfirm,
            titleVisibility: .visible
        ) {
            Button("确认清理", role: .destructive) {
                Task {
                    await store.clearLocalAttachmentCache(
                        accountId: selectedAccountId.isEmpty ? nil : selectedAccountId
                    )
                }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("仅删除本机已下载的附件文件，随时可从服务器重新下载。")
        }
    }

    private func reload() async {
        await store.loadAttachments(
            accountId: selectedAccountId.isEmpty ? nil : selectedAccountId,
            fileKind: selectedKind,
            downloadedOnly: downloadedOnly,
            search: searchText.isEmpty ? nil : searchText
        )
    }

    @ViewBuilder
    private func attachmentRow(_ item: FfiAttachmentSummary) -> some View {
        let isDownloading = store.downloadingAttachmentIds.contains(item.id)
        let localURL = item.localPath.flatMap {
            FileManager.default.fileExists(atPath: $0) ? URL(fileURLWithPath: $0) : nil
        }

        HStack(spacing: 12) {
            Image(systemName: attachmentKindSystemImage(item.fileKind))
                .font(.title3)
                .foregroundStyle(palette.accent)
                .frame(width: 28)

            VStack(alignment: .leading, spacing: 3) {
                Text(item.filename)
                    .font(.subheadline.weight(.medium))
                    .lineLimit(1)
                HStack(spacing: 6) {
                    Text(attachmentKindLabel(item.fileKind))
                    Text("·")
                    Text(formatByteSize(item.sizeBytes))
                    if let subject = item.messageSubject, !subject.isEmpty {
                        Text("·")
                        Text(subject).lineLimit(1)
                    }
                }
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
                Button(role: .destructive) {
                    Task { await store.deleteLocalAttachmentFile(item.id) }
                } label: {
                    Image(systemName: "trash")
                        .foregroundStyle(.red)
                }
                .buttonStyle(.borderless)
            } else {
                Button("下载") {
                    Task { _ = await store.downloadAttachment(item.id) }
                }
                .font(.caption.weight(.medium))
                .buttonStyle(.bordered)
            }
        }
        .padding(.vertical, 4)
    }
}
