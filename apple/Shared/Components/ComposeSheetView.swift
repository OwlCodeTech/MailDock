import Foundation
import SwiftUI
import UniformTypeIdentifiers

public struct ComposeSheetView: View {
    @ObservedObject public var store: MailDockStore
    public let mode: ComposeMode
    public let initialAccountId: String?

    @Environment(\.dismiss) private var dismiss

    @State private var selectedAccountId: String = ""
    @State private var toText: String = ""
    @State private var ccText: String = ""
    @State private var showCc: Bool = false
    @State private var subject: String = ""
    @State private var bodyText: String = ""
    @State private var inReplyTo: String? = nil
    @State private var references: String? = nil
    @State private var outgoingAttachments: [DraftOutgoingAttachment] = []
    @State private var showFileImporter: Bool = false
    @State private var isSending: Bool = false
    @State private var errorMessage: String? = nil

    private let maxAttachments = 10
    private let maxTotalBytes: UInt64 = 25 * 1024 * 1024

    public init(
        store: MailDockStore,
        mode: ComposeMode = .new,
        initialAccountId: String? = nil
    ) {
        self.store = store
        self.mode = mode
        self.initialAccountId = initialAccountId
    }

    private var totalAttachmentBytes: UInt64 {
        outgoingAttachments.reduce(0) { $0 + $1.sizeBytes }
    }

    public var body: some View {
        NavigationStack {
            Form {
                if store.accounts.isEmpty {
                    Section {
                        Text("尚未添加任何邮箱账号，请先在设置中添加邮箱。")
                            .foregroundStyle(.secondary)
                    }
                } else {
                    Section("发件账号") {
                        Picker("发件人", selection: $selectedAccountId) {
                            ForEach(store.accounts) { account in
                                Text("\(account.label) (\(account.email))")
                                    .tag(account.id)
                            }
                        }
                    }

                    Section("收件人与主题") {
                        TextField("收件人（多个地址用逗号分隔）", text: $toText)
                            #if os(iOS)
                            .keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never)
                            #endif
                            .autocorrectionDisabled()

                        if showCc || !ccText.isEmpty {
                            TextField("抄送 Cc（可选）", text: $ccText)
                                #if os(iOS)
                                .keyboardType(.emailAddress)
                                .textInputAutocapitalization(.never)
                                #endif
                                .autocorrectionDisabled()
                        } else {
                            Button("添加抄送 (Cc)") {
                                showCc = true
                            }
                            .font(.caption)
                        }

                        TextField("主题", text: $subject)
                    }

                    Section("正文") {
                        TextEditor(text: $bodyText)
                            .frame(minHeight: 200)
                    }

                    Section {
                        Button {
                            showFileImporter = true
                        } label: {
                            Label(
                                "添加附件（\(outgoingAttachments.count)/\(maxAttachments)）",
                                systemImage: "paperclip"
                            )
                        }
                        .disabled(outgoingAttachments.count >= maxAttachments)

                        ForEach(outgoingAttachments) { item in
                            HStack {
                                Image(systemName: "doc")
                                    .foregroundStyle(.secondary)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.filename)
                                        .font(.subheadline)
                                        .lineLimit(1)
                                    Text(formatByteSize(item.sizeBytes))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Button(role: .destructive) {
                                    removeAttachment(item)
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .foregroundStyle(.secondary)
                                }
                                .buttonStyle(.borderless)
                            }
                        }
                    } header: {
                        Text("附件（总大小 \(formatByteSize(totalAttachmentBytes)) / 25 MB）")
                    }

                    if let errorMessage {
                        Section {
                            Text(errorMessage)
                                .font(.caption)
                                .foregroundStyle(.red)
                        }
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle(mode.title)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        cleanupTempAttachments()
                        dismiss()
                    }
                    .disabled(isSending)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        Task { await send() }
                    } label: {
                        if isSending {
                            ProgressView()
                                .controlSize(.small)
                        } else {
                            Text("发送")
                        }
                    }
                    .disabled(isSending || store.accounts.isEmpty)
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 560, minHeight: 580)
        #endif
        .onAppear {
            applyInitialState()
        }
        .fileImporter(
            isPresented: $showFileImporter,
            allowedContentTypes: [.item],
            allowsMultipleSelection: true
        ) { result in
            handleImportedFiles(result)
        }
    }

    private func applyInitialState() {
        let defaultId: String
        switch mode {
        case .reply(let detail), .replyAll(let detail), .forward(let detail):
            defaultId = detail.summary.accountId
        case .new:
            defaultId = initialAccountId
                ?? store.viewScope.queryAccountId
                ?? store.accounts.first(where: \.enabled)?.id
                ?? store.accounts.first?.id
                ?? ""
        }
        selectedAccountId = defaultId

        let selfEmail = store.accounts.first(where: { $0.id == defaultId })?.email ?? ""
        switch mode {
        case .new:
            break
        case .reply(let detail):
            let sender = Self.extractAddresses(detail.summary.fromEmail).first ?? detail.summary.fromEmail
            toText = sender
            subject = Self.ensurePrefix(detail.summary.subject, prefix: "Re: ")
            inReplyTo = detail.messageId
            references = detail.messageId
            bodyText = Self.quotedReplyBody(detail: detail)
        case .replyAll(let detail):
            let sender = Self.extractAddresses(detail.summary.fromEmail).first ?? detail.summary.fromEmail
            toText = sender
            let excluded = Set([selfEmail.lowercased(), sender.lowercased()].filter { !$0.isEmpty })
            let ccList = Self.extractAddresses(detail.toRaw).filter { !excluded.contains($0.lowercased()) }
            ccText = ccList.joined(separator: ", ")
            showCc = !ccList.isEmpty
            subject = Self.ensurePrefix(detail.summary.subject, prefix: "Re: ")
            inReplyTo = detail.messageId
            references = detail.messageId
            bodyText = Self.quotedReplyBody(detail: detail)
        case .forward(let detail):
            subject = Self.ensurePrefix(detail.summary.subject, prefix: "Fwd: ")
            let senderDisplay = detail.summary.fromName.isEmpty ? detail.summary.fromEmail : detail.summary.fromName
            let sourceText = (detail.textBody?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
                ? detail.textBody!
                : detail.summary.snippet
            bodyText = """


            ---------- 转发邮件 ----------
            发件人：\(senderDisplay) <\(detail.summary.fromEmail)>
            时间：\(formatFullDateTime(detail.summary.dateTs))
            主题：\(detail.summary.subject.isEmpty ? "(无主题)" : detail.summary.subject)
            收件人：\(detail.toRaw)

            \(sourceText)
            """
        }
    }

    private func send() async {
        errorMessage = nil
        let toList = Self.extractAddresses(toText)
        let ccList = Self.extractAddresses(ccText)
        guard !selectedAccountId.isEmpty else {
            errorMessage = "请选择发件账号"
            return
        }
        guard !toList.isEmpty else {
            errorMessage = "请至少填写一位有效收件人"
            return
        }

        isSending = true
        defer { isSending = false }

        let ffiAttachments = outgoingAttachments.map { item in
            FfiOutgoingAttachment(
                filename: item.filename,
                mimeType: item.mimeType,
                filePath: item.filePath,
                contentBase64: nil
            )
        }

        let input = FfiSendMailInput(
            accountId: selectedAccountId,
            to: toList,
            cc: ccList,
            subject: subject.trimmingCharacters(in: .whitespacesAndNewlines),
            textBody: bodyText,
            inReplyTo: inReplyTo,
            references: references,
            attachments: ffiAttachments
        )

        do {
            _ = try await store.sendMail(input)
            cleanupTempAttachments()
            dismiss()
        } catch {
            errorMessage = friendlyError(error)
        }
    }

    private func handleImportedFiles(_ result: Result<[URL], Error>) {
        switch result {
        case .failure(let error):
            errorMessage = friendlyError(error)
        case .success(let urls):
            let tempDir = FileManager.default.temporaryDirectory
                .appendingPathComponent("maildock_outgoing", isDirectory: true)
            try? FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)

            for url in urls {
                guard outgoingAttachments.count < maxAttachments else {
                    errorMessage = "最多只能添加 \(maxAttachments) 个附件"
                    break
                }
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }

                do {
                    let data = try Data(contentsOf: url)
                    let size = UInt64(data.count)
                    if totalAttachmentBytes + size > maxTotalBytes {
                        errorMessage = "附件总大小不能超过 25 MB"
                        continue
                    }
                    let filename = url.lastPathComponent.isEmpty ? "attachment.bin" : url.lastPathComponent
                    let dest = tempDir.appendingPathComponent("\(UUID().uuidString.prefix(8))_\(filename)")
                    try data.write(to: dest, options: .atomic)
                    let mime = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType
                    outgoingAttachments.append(
                        DraftOutgoingAttachment(
                            filename: filename,
                            mimeType: mime,
                            filePath: dest.path,
                            sizeBytes: size
                        )
                    )
                } catch {
                    errorMessage = "读取附件失败：\(error.localizedDescription)"
                }
            }
        }
    }

    private func removeAttachment(_ item: DraftOutgoingAttachment) {
        outgoingAttachments.removeAll { $0.id == item.id }
        try? FileManager.default.removeItem(atPath: item.filePath)
    }

    private func cleanupTempAttachments() {
        for item in outgoingAttachments {
            try? FileManager.default.removeItem(atPath: item.filePath)
        }
        outgoingAttachments.removeAll()
    }

    private static func quotedReplyBody(detail: FfiMessageDetail) -> String {
        let senderDisplay = detail.summary.fromName.isEmpty ? detail.summary.fromEmail : detail.summary.fromName
        let source = (detail.textBody?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
            ? detail.textBody!
            : detail.summary.snippet
        let quoted = source.split(separator: "\n", omittingEmptySubsequences: false)
            .map { "> \($0)" }
            .joined(separator: "\n")
        return "\n\n---\n在 \(formatFullDateTime(detail.summary.dateTs))，\(senderDisplay) <\(detail.summary.fromEmail)> 写道：\n\(quoted)"
    }

    private static func ensurePrefix(_ subject: String, prefix: String) -> String {
        let clean = subject.trimmingCharacters(in: .whitespacesAndNewlines)
        let lower = clean.lowercased()
        if prefix.lowercased().hasPrefix("re:") {
            if lower.hasPrefix("re:") || clean.hasPrefix("回复:") || clean.hasPrefix("回复：") {
                return clean
            }
        } else if prefix.lowercased().hasPrefix("fwd:") {
            if lower.hasPrefix("fwd:") || lower.hasPrefix("fw:") || clean.hasPrefix("转发:") || clean.hasPrefix("转发：") {
                return clean
            }
        }
        return clean.isEmpty ? prefix.trimmingCharacters(in: .whitespaces) : "\(prefix)\(clean)"
    }

    private static func extractAddresses(_ raw: String) -> [String] {
        let parts = raw.split { $0 == "," || $0 == ";" || $0 == "\n" || $0 == "\r" }
        var out: [String] = []
        var seen = Set<String>()
        for part in parts {
            let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { continue }
            let candidate: String
            if let lt = trimmed.lastIndex(of: "<"),
               let gt = trimmed.lastIndex(of: ">"),
               lt < gt {
                candidate = String(trimmed[trimmed.index(after: lt)..<gt]).trimmingCharacters(in: .whitespacesAndNewlines)
            } else {
                candidate = trimmed.trimmingCharacters(in: CharacterSet(charactersIn: "\"'<> "))
            }
            guard candidate.contains("@"), !candidate.contains(where: \.isWhitespace) else { continue }
            let key = candidate.lowercased()
            if seen.insert(key).inserted {
                out.append(candidate)
            }
        }
        return out
    }
}
