import CoreImage
import CoreImage.CIFilterBuiltins
import Foundation
import SwiftUI
import UniformTypeIdentifiers

private enum TransferTab: String, CaseIterable, Identifiable {
    case export = "导出配置"
    case `import` = "导入配置"
    var id: String { rawValue }
}

private enum QrImageRenderer {
    private static let context = CIContext()

    static func makeImage(from payload: String) -> Image? {
        guard let data = payload.data(using: .utf8) else { return nil }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = data
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return Image(decorative: cgImage, scale: 1.0, orientation: .up)
    }
}

public struct TransferHubView<ScannerButton: View>: View {
    @ObservedObject public var store: MailDockStore
    @Environment(\.colorScheme) private var colorScheme
    private let scannerButton: (@escaping (String) -> Void) -> ScannerButton

    @State private var activeTab: TransferTab = .export

    // Export state
    @State private var selectedAccountIds: Set<String> = []
    @State private var includeProxy: Bool = true
    @State private var includePushPairing: Bool = false
    @State private var exportPassphrase: String = generateTransferPassphrase()
    @State private var exportedJson: String = ""
    @State private var qrChunks: [String] = []
    @State private var qrPageIndex: Int = 0
    @State private var isExporting: Bool = false
    @State private var exportError: String? = nil

    // Import state
    @State private var importJsonText: String = ""
    @State private var importPassphrase: String = ""
    @State private var updateExisting: Bool = true
    @State private var isImporting: Bool = false
    @State private var importError: String? = nil
    @State private var importReport: FfiImportReport? = nil
    @State private var showFileImporter: Bool = false
    @State private var qrCollector = QrChunkCollector()
    @State private var qrProgress: QrScanProgress = QrChunkCollector().progress

    public init(
        store: MailDockStore,
        @ViewBuilder scannerButton: @escaping (_ onScannedQrChunk: @escaping (String) -> Void) -> ScannerButton
    ) {
        self.store = store
        self.scannerButton = scannerButton
    }

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    public var body: some View {
        VStack(spacing: 0) {
            Picker("传输模式", selection: $activeTab) {
                ForEach(TransferTab.allCases) { tab in
                    Text(tab.rawValue).tag(tab)
                }
            }
            .pickerStyle(.segmented)
            .padding(12)

            Divider()

            Form {
                if activeTab == .export {
                    exportSections
                } else {
                    importSections
                }
            }
            .formStyle(.grouped)
        }
        .onAppear {
            if selectedAccountIds.isEmpty {
                selectedAccountIds = Set(store.accounts.map(\.id))
            }
        }
        .fileImporter(
            isPresented: $showFileImporter,
            allowedContentTypes: [.json, .plainText, .data],
            allowsMultipleSelection: false
        ) { result in
            handleImportedFile(result)
        }
    }

    @ViewBuilder
    private var exportSections: some View {
        Section {
            if store.accounts.isEmpty {
                Text("当前没有可导出的邮箱账号。")
                    .foregroundStyle(.secondary)
            } else {
                HStack {
                    Text("已选 \(selectedAccountIds.count) / \(store.accounts.count) 个邮箱")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button(selectedAccountIds.count == store.accounts.count ? "取消全选" : "全选") {
                        if selectedAccountIds.count == store.accounts.count {
                            selectedAccountIds.removeAll()
                        } else {
                            selectedAccountIds = Set(store.accounts.map(\.id))
                        }
                    }
                    .font(.caption)
                }

                ForEach(store.accounts) { account in
                    let isSelected = selectedAccountIds.contains(account.id)
                    Button {
                        if isSelected {
                            selectedAccountIds.remove(account.id)
                        } else {
                            selectedAccountIds.insert(account.id)
                        }
                    } label: {
                        HStack {
                            Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(isSelected ? palette.accent : .secondary)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(account.label)
                                    .foregroundStyle(.primary)
                                Text(account.email)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
        } header: {
            Text("选择导出邮箱")
        }

        Section("加密传输选项") {
            Toggle("包含全局代理配置", isOn: $includeProxy)
            Toggle("包含推送加密配对密钥", isOn: $includePushPairing)

            HStack {
                TextField("传输口令（至少 6 位）", text: $exportPassphrase)
                    .font(.system(.body, design: .monospaced))
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()

                Button("随机") {
                    exportPassphrase = generateTransferPassphrase()
                }
                .buttonStyle(.bordered)

                Button {
                    copyToSystemPasteboard(exportPassphrase)
                    store.showToast("已复制传输口令")
                } label: {
                    Image(systemName: "doc.on.doc")
                }
                .buttonStyle(.borderless)
            }

            Button {
                Task { await runExport() }
            } label: {
                HStack {
                    if isExporting { ProgressView().controlSize(.small) }
                    Text("生成加密配置与二维码")
                }
            }
            .disabled(isExporting || selectedAccountIds.isEmpty)

            if let exportError {
                Text(exportError)
                    .font(.caption)
                    .foregroundStyle(.red)
            }
        }

        if !qrChunks.isEmpty {
            Section("扫码导入（多片加密二维码）") {
                VStack(spacing: 12) {
                    if qrPageIndex < qrChunks.count,
                       let qrImage = QrImageRenderer.makeImage(from: qrChunks[qrPageIndex]) {
                        qrImage
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(maxWidth: 240, maxHeight: 240)
                            .padding(12)
                            .background(Color.white, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }

                    if qrChunks.count > 1 {
                        HStack(spacing: 16) {
                            Button("上一片") {
                                qrPageIndex = max(0, qrPageIndex - 1)
                            }
                            .buttonStyle(.bordered)
                            .disabled(qrPageIndex == 0)

                            Text("第 \(qrPageIndex + 1) / \(qrChunks.count) 片")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)

                            Button("下一片") {
                                qrPageIndex = min(qrChunks.count - 1, qrPageIndex + 1)
                            }
                            .buttonStyle(.bordered)
                            .disabled(qrPageIndex >= qrChunks.count - 1)
                        }
                    }

                    HStack(spacing: 10) {
                        Button {
                            copyToSystemPasteboard(exportedJson)
                            store.showToast("已复制加密 .mdock JSON")
                        } label: {
                            Label("复制 .mdock 内容", systemImage: "doc.on.doc")
                        }
                        .buttonStyle(.bordered)

                        ShareLink(item: exportedJson) {
                            Label("分享", systemImage: "square.and.arrow.up")
                        }
                        .buttonStyle(.bordered)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 6)
            }
        }
    }

    @ViewBuilder
    private var importSections: some View {
        Section("来源导入") {
            scannerButton { payload in
                handleScannedQrChunk(payload)
            }

            if qrProgress.totalCount > 0 {
                HStack {
                    Text("二维码扫描进度：\(qrProgress.scannedCount) / \(qrProgress.totalCount) 片")
                        .font(.caption)
                        .foregroundStyle(qrProgress.isComplete ? .green : .secondary)
                    Spacer()
                    Button("重置") {
                        qrProgress = qrCollector.reset()
                    }
                    .font(.caption)
                }
            }

            HStack(spacing: 10) {
                Button {
                    showFileImporter = true
                } label: {
                    Label("选择 .mdock 文件", systemImage: "doc.badge.plus")
                }
                .buttonStyle(.bordered)

                Button {
                    if let text = readFromSystemPasteboard(), !text.isEmpty {
                        importJsonText = text
                        store.showToast("已从剪贴板粘贴")
                    } else {
                        store.showToast("剪贴板为空", isError: true)
                    }
                } label: {
                    Label("粘贴 JSON", systemImage: "doc.on.clipboard")
                }
                .buttonStyle(.bordered)
            }

            TextEditor(text: $importJsonText)
                .font(.system(.caption, design: .monospaced))
                .frame(minHeight: 120)
        }

        Section("解密口令与导入选项") {
            SecureField("输入导出设备显示的传输口令", text: $importPassphrase)
            Toggle("覆盖更新已存在的同名邮箱", isOn: $updateExisting)

            Button {
                Task { await runImport() }
            } label: {
                HStack {
                    if isImporting { ProgressView().controlSize(.small) }
                    Text("解密并导入配置")
                }
            }
            .disabled(isImporting)

            if let importError {
                Text(importError)
                    .font(.caption)
                    .foregroundStyle(.red)
            }

            if let report = importReport {
                Text("导入成功：新增 \(report.added) 个，更新 \(report.updated) 个，跳过 \(report.skipped) 个。")
                    .font(.caption)
                    .foregroundStyle(.green)
            }
        }
    }

    private func runExport() async {
        exportError = nil
        let pass = exportPassphrase.trimmingCharacters(in: .whitespacesAndNewlines)
        guard pass.count >= 6 else {
            exportError = "传输口令至少需要 6 个字符"
            return
        }
        isExporting = true
        defer { isExporting = false }

        do {
            let input = FfiExportConfigInput(
                accountIds: Array(selectedAccountIds),
                includeProxy: includeProxy,
                includePushPairing: includePushPairing,
                passphrase: pass
            )
            let sealed = try await store.exportEncryptedConfig(input)
            let chunks = try await store.encodeTransferQrChunks(sealedJson: sealed, maxChunkChars: 900)
            exportedJson = sealed
            qrChunks = chunks
            qrPageIndex = 0
            store.showToast("已生成 \(chunks.count) 片加密二维码")
        } catch {
            exportError = friendlyError(error)
        }
    }

    private func handleScannedQrChunk(_ raw: String) {
        let result = qrCollector.accept(raw)
        switch result {
        case .accepted(let progress), .resetAndAccepted(let progress):
            qrProgress = progress
            if progress.isComplete {
                Task {
                    do {
                        let decoded = try await store.decodeTransferQrChunks(progress.chunks)
                        importJsonText = decoded
                        store.showToast("所有二维码分片扫描完成，请输入口令导入")
                    } catch {
                        importError = friendlyError(error)
                    }
                }
            }
        case .duplicate(let progress):
            qrProgress = progress
        case .invalid(let reason, let progress):
            qrProgress = progress
            importError = reason
        }
    }

    private func handleImportedFile(_ result: Result<[URL], Error>) {
        switch result {
        case .failure(let error):
            importError = friendlyError(error)
        case .success(let urls):
            guard let url = urls.first else { return }
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            do {
                let data = try Data(contentsOf: url)
                guard let content = String(data: data, encoding: .utf8) else {
                    importError = "无法按 UTF-8 读取该 .mdock 文件"
                    return
                }
                importJsonText = content
                importError = nil
                store.showToast("已载入文件：\(url.lastPathComponent)")
            } catch {
                importError = "读取文件失败：\(error.localizedDescription)"
            }
        }
    }

    private func runImport() async {
        importError = nil
        importReport = nil
        let validated = validatePastedSealedJson(importJsonText)
        let sealedJson: String
        switch validated {
        case .success(let json):
            sealedJson = json
        case .failure(let err):
            importError = friendlyError(err)
            return
        }

        let pass = importPassphrase.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !pass.isEmpty else {
            importError = "请输入解密传输口令"
            return
        }

        isImporting = true
        defer { isImporting = false }

        do {
            let report = try await store.importEncryptedConfig(
                sealedJson: sealedJson,
                passphrase: pass,
                updateExisting: updateExisting
            )
            importReport = report
        } catch {
            importError = friendlyError(error)
        }
    }
}

extension TransferHubView where ScannerButton == EmptyView {
    public init(store: MailDockStore) {
        self.init(store: store) { _ in EmptyView() }
    }
}
