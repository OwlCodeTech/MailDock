import Foundation
import SwiftUI

public struct VaultHubView: View {
    @ObservedObject public var store: MailDockStore
    @Environment(\.colorScheme) private var colorScheme

    @State private var selectedAccountFilter: String = ""
    @State private var searchText: String = ""
    @State private var revealedEntryIds: Set<String> = []
    @State private var showCreateSheet: Bool = false
    @State private var editingEntry: FfiAccountVaultEntry? = nil

    public init(store: MailDockStore) {
        self.store = store
    }

    private var palette: MailDockThemePalette {
        MailDockThemePalette(accentColor: store.settings?.accentColor, colorScheme: colorScheme)
    }

    public var body: some View {
        VStack(spacing: 0) {
            // Filter bar
            HStack(spacing: 10) {
                HStack(spacing: 6) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(.secondary)
                    TextField("搜索服务名、用户名或备注", text: $searchText)
                        .textFieldStyle(.plain)
                        .onChange(of: searchText) { _, _ in
                            Task { await reload() }
                        }
                    if !searchText.isEmpty {
                        Button {
                            searchText = ""
                            Task { await reload() }
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.borderless)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .strokeBorder(palette.subtleBorder, lineWidth: 0.75)
                }

                Picker("按邮箱筛选", selection: $selectedAccountFilter) {
                    Text("全部邮箱").tag("")
                    ForEach(store.accounts) { account in
                        Text(account.label).tag(account.id)
                    }
                }
                .labelsHidden()
                .onChange(of: selectedAccountFilter) { _, _ in
                    Task { await reload() }
                }

                Button {
                    showCreateSheet = true
                } label: {
                    Label("新建", systemImage: "plus")
                }
                .buttonStyle(.borderedProminent)
                .tint(palette.accent)
                .disabled(store.accounts.isEmpty)
            }
            .padding(12)

            Divider()

            if store.isLoadingVault && store.vaultEntries.isEmpty {
                ProgressView("正在加载账号库…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if store.vaultEntries.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "key.viewfinder")
                        .font(.system(size: 36))
                        .foregroundStyle(.tertiary)
                    Text(store.accounts.isEmpty ? "请先添加邮箱账号" : "暂无账号库记录")
                        .font(.headline)
                        .foregroundStyle(.secondary)
                    Text("记录每个邮箱注册的服务账号、随机别名、密码与备忘笔记，全量加密存储。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    if !store.accounts.isEmpty {
                        Button("新增记录") {
                            showCreateSheet = true
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(palette.accent)
                    }
                }
                .padding(28)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                List {
                    ForEach(store.vaultEntries) { entry in
                        vaultCard(entry)
                            .listRowInsets(EdgeInsets(top: 6, leading: 12, bottom: 6, trailing: 12))
                    }
                }
                .listStyle(.plain)
            }
        }
        .task {
            await reload()
        }
        .sheet(isPresented: $showCreateSheet) {
            VaultEntryEditorSheet(
                store: store,
                existing: nil,
                defaultAccountId: selectedAccountFilter.isEmpty ? store.accounts.first?.id : selectedAccountFilter
            ) {
                Task { await reload() }
            }
        }
        .sheet(item: $editingEntry) { entry in
            VaultEntryEditorSheet(
                store: store,
                existing: entry,
                defaultAccountId: entry.accountId
            ) {
                Task { await reload() }
            }
        }
    }

    private func reload() async {
        await store.loadVaultEntries(
            accountId: selectedAccountFilter.isEmpty ? nil : selectedAccountFilter,
            search: searchText.isEmpty ? nil : searchText
        )
    }

    @ViewBuilder
    private func vaultCard(_ entry: FfiAccountVaultEntry) -> some View {
        let isRevealed = revealedEntryIds.contains(entry.id)
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Text(entry.title)
                    .font(.headline)
                Text(vaultEntryKindLabel(entry.entryKind))
                    .font(.caption2.weight(.medium))
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(palette.accentSoft, in: Capsule())
                    .foregroundStyle(palette.accent)
                Spacer()
                Text(entry.accountLabel)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                Button {
                    editingEntry = entry
                } label: {
                    Image(systemName: "pencil")
                }
                .buttonStyle(.borderless)
                Button(role: .destructive) {
                    Task {
                        try? await store.deleteVaultEntry(entry.id)
                    }
                } label: {
                    Image(systemName: "trash")
                        .foregroundStyle(.red)
                }
                .buttonStyle(.borderless)
            }

            if let username = entry.username, !username.isEmpty {
                HStack(spacing: 8) {
                    Text("账号：\(username)")
                        .font(.subheadline)
                        .textSelection(.enabled)
                    Spacer()
                    Button {
                        copyToSystemPasteboard(username)
                        store.showToast("已复制账号")
                    } label: {
                        Image(systemName: "doc.on.doc")
                            .font(.caption)
                    }
                    .buttonStyle(.borderless)
                }
            }

            if let password = entry.password, !password.isEmpty {
                HStack(spacing: 8) {
                    Text("密码：\(isRevealed ? password : "••••••••••••")")
                        .font(.system(.subheadline, design: .monospaced))
                        .textSelection(.enabled)
                    Spacer()
                    Button {
                        if isRevealed {
                            revealedEntryIds.remove(entry.id)
                        } else {
                            revealedEntryIds.insert(entry.id)
                        }
                    } label: {
                        Image(systemName: isRevealed ? "eye.slash" : "eye")
                            .font(.caption)
                    }
                    .buttonStyle(.borderless)

                    Button {
                        copyToSystemPasteboard(password)
                        store.showToast("已复制密码")
                    } label: {
                        Image(systemName: "doc.on.doc")
                            .font(.caption)
                    }
                    .buttonStyle(.borderless)
                }
            }

            if let rawUrl = entry.url, !rawUrl.isEmpty {
                Button {
                    Task {
                        if let safe = await store.parseHttpsUrlSafe(rawUrl) {
                            openExternalURL(safe)
                        } else {
                            store.showToast("仅支持打开安全的 HTTPS 链接", isError: true)
                        }
                    }
                } label: {
                    Label(rawUrl, systemImage: "link")
                        .font(.caption)
                        .lineLimit(1)
                }
                .buttonStyle(.plain)
                .foregroundStyle(palette.accent)
            }

            if !entry.note.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Text(entry.note)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(3)
            }
        }
        .padding(12)
        .background(palette.cardSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(palette.subtleBorder, lineWidth: 0.75)
        }
    }
}

public struct VaultEntryEditorSheet: View {
    @ObservedObject public var store: MailDockStore
    public let existing: FfiAccountVaultEntry?
    public let defaultAccountId: String?
    public let onSaved: () -> Void

    @Environment(\.dismiss) private var dismiss

    @State private var accountId: String = ""
    @State private var entryKind: FfiVaultEntryKind = .credential
    @State private var title: String = ""
    @State private var username: String = ""
    @State private var password: String = ""
    @State private var url: String = ""
    @State private var note: String = ""
    @State private var selectedAliasDomain: String = ""
    @State private var saving: Bool = false
    @State private var errorMessage: String? = nil

    public init(
        store: MailDockStore,
        existing: FfiAccountVaultEntry? = nil,
        defaultAccountId: String? = nil,
        onSaved: @escaping () -> Void = {}
    ) {
        self.store = store
        self.existing = existing
        self.defaultAccountId = defaultAccountId
        self.onSaved = onSaved
    }

    private var aliasDomains: [String] {
        store.settings?.aliasDomains ?? []
    }

    public var body: some View {
        NavigationStack {
            Form {
                if existing == nil {
                    Section("所属邮箱") {
                        Picker("关联邮箱", selection: $accountId) {
                            ForEach(store.accounts) { account in
                                Text("\(account.label) (\(account.email))").tag(account.id)
                            }
                        }
                    }
                }

                Section("基本信息") {
                    Picker("记录类型", selection: $entryKind) {
                        ForEach(FfiVaultEntryKind.allCases) { kind in
                            Text(vaultEntryKindLabel(kind)).tag(kind)
                        }
                    }
                    .pickerStyle(.segmented)

                    TextField("服务或笔记标题（如 GitHub / OpenAI）", text: $title)
                }

                if entryKind == .credential {
                    Section("登录凭据") {
                        TextField("用户名 / 别名邮箱", text: $username)
                            #if os(iOS)
                            .textInputAutocapitalization(.never)
                            #endif
                            .autocorrectionDisabled()

                        if !aliasDomains.isEmpty {
                            HStack {
                                Picker("别名域名", selection: $selectedAliasDomain) {
                                    ForEach(aliasDomains, id: \.self) { domain in
                                        Text("@\(domain)").tag(domain)
                                    }
                                }
                                .labelsHidden()
                                Spacer()
                                Button {
                                    let domain = selectedAliasDomain.isEmpty ? aliasDomains[0] : selectedAliasDomain
                                    let alias = generateAliasEmail(domain: domain, serviceTitle: title)
                                    if !alias.isEmpty {
                                        username = alias
                                        copyToSystemPasteboard(alias)
                                        store.showToast("已生成并复制别名：\(alias)")
                                    }
                                } label: {
                                    Label("一键生成别名", systemImage: "wand.and.stars")
                                        .font(.caption.weight(.medium))
                                }
                                .buttonStyle(.bordered)
                            }
                        }

                        HStack {
                            TextField("密码", text: $password)
                                #if os(iOS)
                                .textInputAutocapitalization(.never)
                                #endif
                                .autocorrectionDisabled()
                            Button {
                                let generated = generateStrongPassword(length: 16)
                                password = generated
                                copyToSystemPasteboard(generated)
                                store.showToast("已生成并复制 16 位强密码")
                            } label: {
                                Label("生成密码", systemImage: "key.fill")
                                    .font(.caption.weight(.medium))
                            }
                            .buttonStyle(.bordered)
                        }

                        TextField("登录网址 (https://...)", text: $url)
                            #if os(iOS)
                            .keyboardType(.URL)
                            .textInputAutocapitalization(.never)
                            #endif
                            .autocorrectionDisabled()
                    }
                }

                Section("备注") {
                    TextEditor(text: $note)
                        .frame(minHeight: 110)
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle(existing == nil ? "新建账号库记录" : "编辑记录")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        Task { await save() }
                    }
                    .disabled(saving)
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 480, minHeight: 520)
        #endif
        .onAppear {
            if let existing {
                accountId = existing.accountId
                entryKind = existing.entryKind
                title = existing.title
                username = existing.username ?? ""
                password = existing.password ?? ""
                url = existing.url ?? ""
                note = existing.note
            } else {
                accountId = defaultAccountId ?? store.accounts.first?.id ?? ""
            }
            selectedAliasDomain = aliasDomains.first ?? ""
        }
    }

    private func save() async {
        errorMessage = nil
        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanTitle.isEmpty else {
            errorMessage = "请填写标题"
            return
        }
        guard !accountId.isEmpty else {
            errorMessage = "请选择关联邮箱"
            return
        }

        let cleanUser = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanPass = password.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanUrl = url.trimmingCharacters(in: .whitespacesAndNewlines)

        saving = true
        defer { saving = false }

        do {
            if let existing {
                _ = try await store.updateVaultEntry(
                    FfiUpdateVaultEntryInput(
                        id: existing.id,
                        entryKind: entryKind,
                        title: cleanTitle,
                        username: cleanUser.isEmpty ? nil : cleanUser,
                        password: cleanPass.isEmpty ? nil : cleanPass,
                        url: cleanUrl.isEmpty ? nil : cleanUrl,
                        note: note
                    )
                )
            } else {
                _ = try await store.createVaultEntry(
                    FfiCreateVaultEntryInput(
                        accountId: accountId,
                        entryKind: entryKind,
                        title: cleanTitle,
                        username: cleanUser.isEmpty ? nil : cleanUser,
                        password: cleanPass.isEmpty ? nil : cleanPass,
                        url: cleanUrl.isEmpty ? nil : cleanUrl,
                        note: note
                    )
                )
            }
            onSaved()
            dismiss()
        } catch {
            errorMessage = friendlyError(error)
        }
    }
}
