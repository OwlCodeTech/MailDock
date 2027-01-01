import Foundation
import SwiftUI

public struct AccountEditorSheet: View {
    @ObservedObject public var store: MailDockStore
    public let editingAccount: FfiAccountSummary?
    public let initialPreset: FfiProviderKind?

    @Environment(\.dismiss) private var dismiss

    @State private var provider: FfiProviderKind = .gmail
    @State private var label: String = "Gmail"
    @State private var colorHex: String = "#EF4444"
    @State private var email: String = ""
    @State private var password: String = ""
    @State private var showPassword: Bool = false

    @State private var imapHost: String = "imap.gmail.com"
    @State private var imapPort: String = "993"
    @State private var smtpHost: String = ""
    @State private var smtpPort: String = ""
    @State private var useTls: Bool = true

    @State private var oauthClientId: String = ""
    @State private var oauthTenant: String = "consumers"
    @State private var oauthSessionId: String? = nil
    @State private var oauthConnected: Bool = false
    @State private var oauthBusy: Bool = false
    @State private var oauthCoordinator: OutlookOAuthCoordinator? = nil

    @State private var useProxy: Bool = false
    @State private var notifyEnabled: Bool = true
    @State private var enabled: Bool = true

    @State private var testing: Bool = false
    @State private var testStatusMessage: String? = nil
    @State private var testStatusOk: Bool = false
    @State private var saving: Bool = false
    @State private var errorMessage: String? = nil
    @State private var showDeleteConfirm: Bool = false

    public init(
        store: MailDockStore,
        editingAccount: FfiAccountSummary? = nil,
        initialPreset: FfiProviderKind? = nil
    ) {
        self.store = store
        self.editingAccount = editingAccount
        self.initialPreset = initialPreset
    }

    private var isEditing: Bool { editingAccount != nil }
    private var isOutlook: Bool { provider == .outlook }
    private var authType: FfiAuthType { isOutlook ? .oAuth2 : .password }

    public var body: some View {
        NavigationStack {
            Form {
                if !isEditing {
                    Section("邮箱服务商") {
                        Picker("服务商预设", selection: $provider) {
                            ForEach(FfiProviderKind.allCases) { kind in
                                Text(providerPresetInfo(kind).displayName).tag(kind)
                            }
                        }
                        .onChange(of: provider) { oldValue, newValue in
                            applyPresetChange(from: oldValue, to: newValue)
                        }
                    }
                }

                Section {
                    Text(providerPresetInfo(provider).setupHint)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                if isOutlook {
                    Section("Microsoft OAuth2 PKCE 授权") {
                        HStack {
                            Text("授权状态")
                            Spacer()
                            Text(oauthConnected ? "已授权" : "未授权")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(oauthConnected ? .green : .secondary)
                        }
                        TextField("Azure Application (Client) ID", text: $oauthClientId)
                            #if os(iOS)
                            .textInputAutocapitalization(.never)
                            #endif
                            .autocorrectionDisabled()
                        Picker("租户类型", selection: $oauthTenant) {
                            Text("个人账号 (consumers)").tag("consumers")
                            Text("通用 (common)").tag("common")
                        }
                        Button {
                            Task { await performOutlookOAuth() }
                        } label: {
                            HStack {
                                if oauthBusy {
                                    ProgressView().controlSize(.small)
                                }
                                Text(oauthConnected ? "重新使用 Microsoft 账号登录" : "使用 Microsoft 账号登录")
                            }
                        }
                        .disabled(oauthBusy)
                    }
                }

                Section("账号信息") {
                    TextField("备注名称", text: $label)

                    HStack(spacing: 10) {
                        Text("标识颜色")
                        Spacer()
                        ForEach(accountColorSwatches, id: \.self) { hex in
                            let selected = hex.caseInsensitiveCompare(colorHex) == .orderedSame
                            Button {
                                colorHex = hex
                            } label: {
                                Circle()
                                    .fill(Color(mailDockHex: hex))
                                    .frame(width: 22, height: 22)
                                    .overlay {
                                        if selected {
                                            Circle()
                                                .strokeBorder(Color.primary, lineWidth: 2)
                                                .padding(-3)
                                        }
                                    }
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    TextField("邮箱地址 (name@example.com)", text: $email)
                        .disabled(isEditing)
                        #if os(iOS)
                        .keyboardType(.emailAddress)
                        .textInputAutocapitalization(.never)
                        #endif
                        .autocorrectionDisabled()

                    if !isOutlook {
                        HStack {
                            if showPassword {
                                TextField(
                                    isEditing ? "应用专用密码 / 授权码（留空保持不变）" : "应用专用密码 / 授权码",
                                    text: $password
                                )
                                #if os(iOS)
                                .textInputAutocapitalization(.never)
                                #endif
                                .autocorrectionDisabled()
                            } else {
                                SecureField(
                                    isEditing ? "应用专用密码 / 授权码（留空保持不变）" : "应用专用密码 / 授权码",
                                    text: $password
                                )
                            }
                            Button {
                                showPassword.toggle()
                            } label: {
                                Image(systemName: showPassword ? "eye.slash" : "eye")
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.borderless)
                        }
                    }
                }

                if provider == .custom || isEditing {
                    Section("IMAP / SMTP 服务器") {
                        TextField("IMAP 主机地址", text: $imapHost)
                            #if os(iOS)
                            .textInputAutocapitalization(.never)
                            #endif
                            .autocorrectionDisabled()
                        TextField("IMAP 端口 (默认 993)", text: $imapPort)
                            #if os(iOS)
                            .keyboardType(.numberPad)
                            #endif
                        Toggle("使用 TLS 加密连接", isOn: $useTls)
                        TextField("SMTP 主机（可选，留空自动推断）", text: $smtpHost)
                            #if os(iOS)
                            .textInputAutocapitalization(.never)
                            #endif
                            .autocorrectionDisabled()
                        TextField("SMTP 端口（可选，如 465 / 587）", text: $smtpPort)
                            #if os(iOS)
                            .keyboardType(.numberPad)
                            #endif
                    }
                }

                Section("同步与通知") {
                    Toggle("为此邮箱启用全局代理", isOn: $useProxy)
                    Toggle("接收新邮件与验证码通知", isOn: $notifyEnabled)
                    if isEditing {
                        Toggle("启用同步", isOn: $enabled)
                    }
                }

                Section {
                    Button {
                        Task { await runConnectionTest() }
                    } label: {
                        HStack {
                            if testing {
                                ProgressView().controlSize(.small)
                            }
                            Text("测试 IMAP 连接")
                        }
                    }
                    .disabled(testing || saving)

                    if let testStatusMessage {
                        Text(testStatusMessage)
                            .font(.caption)
                            .foregroundStyle(testStatusOk ? .green : .red)
                    }

                    if let errorMessage {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }

                if isEditing {
                    Section {
                        Button("删除此邮箱账号", role: .destructive) {
                            showDeleteConfirm = true
                        }
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle(isEditing ? "编辑邮箱" : "添加邮箱")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        Task { await saveAccount() }
                    } label: {
                        if saving {
                            ProgressView().controlSize(.small)
                        } else {
                            Text("保存")
                        }
                    }
                    .disabled(saving || testing)
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 520, minHeight: 580)
        #endif
        .onAppear {
            loadInitialFields()
        }
        .confirmationDialog(
            "删除邮箱「\(editingAccount?.label ?? "")」？",
            isPresented: $showDeleteConfirm,
            titleVisibility: .visible
        ) {
            Button("确认删除", role: .destructive) {
                guard let id = editingAccount?.id else { return }
                Task {
                    do {
                        try await store.deleteAccount(id)
                        dismiss()
                    } catch {
                        errorMessage = friendlyError(error)
                    }
                }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("仅移除本机缓存邮件与密钥，不会影响服务器邮件。")
        }
    }

    private func loadInitialFields() {
        if let existing = editingAccount {
            provider = existing.provider
            label = existing.label
            colorHex = existing.color
            email = existing.email
            imapHost = existing.imapHost
            imapPort = String(existing.imapPort)
            smtpHost = existing.smtpHost ?? ""
            smtpPort = existing.smtpPort.map(String.init) ?? ""
            useTls = existing.useTls
            oauthClientId = existing.oauthClientId ?? store.settings?.outlookDefaultClientId ?? ""
            oauthConnected = existing.oauthConnected
            useProxy = existing.useProxy
            notifyEnabled = existing.notifyEnabled
            enabled = existing.enabled
        } else {
            let presetKind = initialPreset ?? .gmail
            let info = providerPresetInfo(presetKind)
            provider = presetKind
            label = info.shortName
            colorHex = info.defaultColorHex
            imapHost = info.imapHost
            imapPort = String(info.imapPort)
            useTls = info.useTls
            useProxy = info.preferProxy && (store.settings?.proxyEnabled ?? false)
            oauthClientId = store.settings?.outlookDefaultClientId ?? ""
        }
    }

    private func applyPresetChange(from oldKind: FfiProviderKind, to newKind: FfiProviderKind) {
        guard !isEditing else { return }
        let oldInfo = providerPresetInfo(oldKind)
        let newInfo = providerPresetInfo(newKind)
        if label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || label == oldInfo.shortName {
            label = newInfo.shortName
        }
        colorHex = newInfo.defaultColorHex
        imapHost = newInfo.imapHost
        imapPort = String(newInfo.imapPort)
        smtpHost = ""
        smtpPort = ""
        useTls = newInfo.useTls
        testStatusMessage = nil
    }

    private func performOutlookOAuth() async {
        errorMessage = nil
        let cid = oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cid.isEmpty else {
            errorMessage = "请先填写 Azure Application (Client) ID"
            return
        }
        oauthBusy = true
        defer { oauthBusy = false }

        do {
            let coordinator = oauthCoordinator ?? OutlookOAuthCoordinator()
            oauthCoordinator = coordinator
            let request = try await store.beginOutlookOauth(clientId: cid, tenant: oauthTenant)
            let callbackUrl = try await coordinator.authenticate(authorizeURLString: request.authorizeUrl)
            let completed = try await store.completeOutlookOauth(
                request: request,
                callbackUrl: callbackUrl,
                useProxy: useProxy
            )
            oauthSessionId = completed.sessionId
            oauthConnected = true
            if email.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
               let hint = completed.emailHint, !hint.isEmpty {
                email = hint
            }
            store.showToast("Microsoft 账号授权成功")
        } catch {
            errorMessage = friendlyError(error)
        }
    }

    private func runConnectionTest() async {
        errorMessage = nil
        testStatusMessage = nil
        let trimmedEmail = email.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedEmail.isEmpty else {
            errorMessage = "请先填写邮箱地址"
            return
        }
        testing = true
        defer { testing = false }

        let portVal = UInt16(imapPort.trimmingCharacters(in: .whitespacesAndNewlines))
        let trimmedHost = imapHost.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedPass = password.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? nil
            : normalizePasswordForProvider(provider, raw: password)

        let input = FfiTestConnectionInput(
            provider: provider,
            email: trimmedEmail,
            imapHost: trimmedHost.isEmpty ? nil : trimmedHost,
            imapPort: portVal,
            useTls: useTls,
            authType: authType,
            password: normalizedPass,
            oauthSessionId: oauthSessionId,
            existingAccountId: editingAccount?.id,
            useProxy: useProxy
        )

        do {
            let result = try await store.testConnection(input)
            testStatusOk = result.ok
            if result.ok {
                let inboxPart = result.inboxTotal.map { " · 收件箱 \($0) 封" } ?? ""
                testStatusMessage = "连接成功 · 延迟 \(result.latencyMs)ms\(inboxPart)"
            } else {
                testStatusMessage = "连接失败：\(result.message)"
            }
        } catch {
            testStatusOk = false
            testStatusMessage = "测试异常：\(friendlyError(error))"
        }
    }

    private func saveAccount() async {
        errorMessage = nil
        let trimmedEmail = email.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedLabel = label.trimmingCharacters(in: .whitespacesAndNewlines)
        let finalLabel = trimmedLabel.isEmpty ? providerPresetInfo(provider).shortName : trimmedLabel

        guard !trimmedEmail.isEmpty else {
            errorMessage = "请填写邮箱地址"
            return
        }

        let trimmedImapHost = imapHost.trimmingCharacters(in: .whitespacesAndNewlines)
        let parsedImapPort = UInt16(imapPort.trimmingCharacters(in: .whitespacesAndNewlines))
        let trimmedSmtpHost = smtpHost.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedSmtpPort = smtpPort.trimmingCharacters(in: .whitespacesAndNewlines)
        var parsedSmtpPort: UInt16? = nil
        if !trimmedSmtpPort.isEmpty {
            guard let port = UInt16(trimmedSmtpPort), port > 0 else {
                errorMessage = "请填写有效的 SMTP 端口（1~65535）"
                return
            }
            parsedSmtpPort = port
        }

        let normalizedPass = password.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? nil
            : normalizePasswordForProvider(provider, raw: password)

        if !isEditing && !isOutlook && normalizedPass == nil {
            errorMessage = "请填写应用专用密码或授权码"
            return
        }
        if !isEditing && isOutlook && oauthSessionId == nil {
            errorMessage = "请先完成 Microsoft 账号登录授权"
            return
        }

        saving = true
        defer { saving = false }

        do {
            if let existing = editingAccount {
                let input = FfiUpdateAccountInput(
                    id: existing.id,
                    label: finalLabel,
                    color: colorHex,
                    imapHost: trimmedImapHost.isEmpty ? nil : trimmedImapHost,
                    imapPort: parsedImapPort,
                    smtpHost: trimmedSmtpHost.isEmpty ? nil : trimmedSmtpHost,
                    smtpPort: parsedSmtpPort,
                    useTls: useTls,
                    password: normalizedPass,
                    oauthSessionId: oauthSessionId,
                    oauthClientId: oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        ? nil
                        : oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines),
                    useProxy: useProxy,
                    enabled: enabled,
                    notifyEnabled: notifyEnabled
                )
                _ = try await store.updateAccount(input)
            } else {
                let input = FfiCreateAccountInput(
                    provider: provider,
                    label: finalLabel,
                    color: colorHex,
                    email: trimmedEmail,
                    imapHost: trimmedImapHost.isEmpty ? nil : trimmedImapHost,
                    imapPort: parsedImapPort,
                    smtpHost: trimmedSmtpHost.isEmpty ? nil : trimmedSmtpHost,
                    smtpPort: parsedSmtpPort,
                    useTls: useTls,
                    authType: authType,
                    password: normalizedPass,
                    oauthSessionId: oauthSessionId,
                    oauthClientId: oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        ? nil
                        : oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines),
                    useProxy: useProxy,
                    notifyEnabled: notifyEnabled
                )
                _ = try await store.createAccount(input)
            }
            dismiss()
        } catch {
            errorMessage = friendlyError(error)
        }
    }
}
