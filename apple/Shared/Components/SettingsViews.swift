import Foundation
import SwiftUI
#if os(macOS)
import AppKit
#elseif os(iOS)
import UIKit
#endif

private func colorToHexString(_ color: Color) -> String {
    #if os(macOS)
    guard let srgb = NSColor(color).usingColorSpace(.sRGB) else {
        return AccentPreset.graphite.lightHex
    }
    let r = Int(round(max(0, min(1, srgb.redComponent)) * 255))
    let g = Int(round(max(0, min(1, srgb.greenComponent)) * 255))
    let b = Int(round(max(0, min(1, srgb.blueComponent)) * 255))
    return String(format: "#%02x%02x%02x", r, g, b)
    #elseif os(iOS)
    var r: CGFloat = 0
    var g: CGFloat = 0
    var b: CGFloat = 0
    var a: CGFloat = 0
    guard UIColor(color).getRed(&r, green: &g, blue: &b, alpha: &a) else {
        return AccentPreset.graphite.lightHex
    }
    return String(
        format: "#%02x%02x%02x",
        Int(round(max(0, min(1, r)) * 255)),
        Int(round(max(0, min(1, g)) * 255)),
        Int(round(max(0, min(1, b)) * 255))
    )
    #else
    return AccentPreset.graphite.lightHex
    #endif
}

public struct ThemePalettePickerView: View {
    @ObservedObject public var store: MailDockStore
    @Environment(\.colorScheme) private var colorScheme

    @State private var customHexInput: String = ""
    @State private var pickerColor: Color = AccentPreset.graphite.swatchColor(isDark: false)

    public init(store: MailDockStore) {
        self.store = store
    }

    private var activeAccent: String {
        normalizeAccentColor(store.settings?.accentColor)
    }

    private var isDark: Bool { colorScheme == .dark }

    public var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            LazyVGrid(
                columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 4),
                spacing: 12
            ) {
                ForEach(AccentPreset.allCases) { preset in
                    let selected = activeAccent == preset.rawValue
                    Button {
                        Task {
                            let ok = await store.updateSettings(.patch(accentColor: preset.rawValue))
                            if ok {
                                store.showToast("主题色已切换为「\(preset.label)」")
                            }
                        }
                    } label: {
                        VStack(spacing: 5) {
                            Circle()
                                .fill(preset.swatchColor(isDark: isDark))
                                .frame(width: 28, height: 28)
                                .overlay {
                                    if selected {
                                        Image(systemName: "checkmark")
                                            .font(.caption2.weight(.bold))
                                            .foregroundStyle(isDark && preset == .graphite ? Color.black : Color.white)
                                    }
                                }
                                .overlay {
                                    if selected {
                                        Circle()
                                            .strokeBorder(Color.primary, lineWidth: 2)
                                            .padding(-3)
                                    }
                                }
                            Text(preset.label)
                                .font(.caption2)
                                .foregroundStyle(selected ? .primary : .secondary)
                                .lineLimit(1)
                        }
                    }
                    .buttonStyle(.plain)
                }
            }

            Divider()

            HStack(spacing: 10) {
                ColorPicker("调色盘", selection: $pickerColor, supportsOpacity: false)
                    .labelsHidden()
                    .onChange(of: pickerColor) { _, newColor in
                        customHexInput = colorToHexString(newColor)
                    }

                TextField("#RRGGBB", text: $customHexInput)
                    .font(.system(.subheadline, design: .monospaced))
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()
                    .textFieldStyle(.roundedBorder)

                Button("应用") {
                    let candidate = customHexInput.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                    guard isValidHexColor(candidate) else {
                        store.showToast("请输入有效的 #RRGGBB 十六进制颜色", isError: true)
                        return
                    }
                    Task {
                        let ok = await store.updateSettings(.patch(accentColor: candidate))
                        if ok {
                            store.showToast("已应用自定义主题色 \(candidate.uppercased())")
                        }
                    }
                }
                .buttonStyle(.bordered)
            }
        }
        .onAppear {
            let resolved = resolveAccentHex(activeAccent, isDark: isDark)
            customHexInput = resolved
            pickerColor = Color(mailDockHex: resolved)
        }
    }
}

public struct SettingsHubView<PlatformExtras: View>: View {
    @ObservedObject public var store: MailDockStore
    public let onOpenTransfer: (() -> Void)?
    private let platformExtras: () -> PlatformExtras

    @State private var showAddAccount: Bool = false
    @State private var editingAccount: FfiAccountSummary? = nil
    @State private var showTransferSheet: Bool = false

    @State private var newVipRule: String = ""
    @State private var newMutedRule: String = ""
    @State private var newAliasDomain: String = ""

    @State private var proxyEnabled: Bool = false
    @State private var proxyProtocol: FfiProxyProtocol = .http
    @State private var proxyHost: String = "127.0.0.1"
    @State private var proxyPort: String = "7890"
    @State private var proxyUsername: String = ""
    @State private var proxyPassword: String = ""
    @State private var outlookClientId: String = ""
    @State private var hydratedSettings: Bool = false

    public init(
        store: MailDockStore,
        onOpenTransfer: (() -> Void)? = nil,
        @ViewBuilder platformExtras: @escaping () -> PlatformExtras
    ) {
        self.store = store
        self.onOpenTransfer = onOpenTransfer
        self.platformExtras = platformExtras
    }

    private var currentSettings: FfiAppSettingsView? { store.settings }

    public var body: some View {
        Form {
            accountsSection
            notificationsSection
            appearanceSection
            aliasDomainsSection
            proxySection
            syncAndCacheSection
            transferSection
            platformExtras()
        }
        .formStyle(.grouped)
        .onAppear { hydrateLocalFields() }
        .onChange(of: store.settings) { _, _ in
            if !hydratedSettings { hydrateLocalFields() }
        }
        .sheet(isPresented: $showAddAccount) {
            AccountEditorSheet(store: store)
        }
        .sheet(item: $editingAccount) { account in
            AccountEditorSheet(store: store, editingAccount: account)
        }
        .sheet(isPresented: $showTransferSheet) {
            NavigationStack {
                TransferHubView(store: store)
                    .navigationTitle("加密跨端传输")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("关闭") { showTransferSheet = false }
                        }
                    }
            }
            #if os(macOS)
            .frame(minWidth: 520, minHeight: 580)
            #endif
        }
    }

    // MARK: - Sections

    private var accountsSection: some View {
        Section("邮箱账号管理") {
            if store.accounts.isEmpty {
                Text("尚未绑定任何邮箱账号")
                    .foregroundStyle(.secondary)
            } else {
                ForEach(store.accounts) { account in
                    Button {
                        editingAccount = account
                    } label: {
                        HStack(spacing: 10) {
                            Circle()
                                .fill(Color(mailDockHex: account.color))
                                .frame(width: 10, height: 10)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(account.label)
                                    .foregroundStyle(.primary)
                                Text(account.email)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if !account.enabled {
                                Text("已停用")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            } else if account.lastError != nil {
                                Image(systemName: "exclamationmark.triangle.fill")
                                    .foregroundStyle(.orange)
                            }
                            Image(systemName: "chevron.right")
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                        }
                    }
                    .buttonStyle(.plain)
                }
            }

            Button {
                showAddAccount = true
            } label: {
                Label("添加邮箱账号", systemImage: "plus.circle")
            }
        }
    }

    private var notificationsSection: some View {
        let mode = currentSettings?.notificationMode ?? .smartImportant
        let vipRules = currentSettings?.vipSenders ?? []
        let mutedRules = currentSettings?.mutedSenders ?? []

        return Section {
            Picker(
                "智能通知模式",
                selection: Binding(
                    get: { mode },
                    set: { next in Task { await store.updateNotificationMode(next) } }
                )
            ) {
                ForEach(FfiNotificationMode.allCases) { item in
                    Text(notificationModeLabel(item)).tag(item)
                }
            }
            .pickerStyle(.segmented)

            Text(notificationModeSummary(mode))
                .font(.caption)
                .foregroundStyle(.secondary)

            Toggle(
                "验证码弹窗提醒",
                isOn: Binding(
                    get: { currentSettings?.notifyOnOtp ?? true },
                    set: { val in Task { _ = await store.updateSettings(.patch(notifyOnOtp: val)) } }
                )
            )

            Toggle(
                "收到新验证码自动复制到剪贴板",
                isOn: Binding(
                    get: { currentSettings?.autoCopyOtp ?? false },
                    set: { val in Task { _ = await store.updateSettings(.patch(autoCopyOtp: val)) } }
                )
            )

            Toggle(
                "自动加载邮件远程图片",
                isOn: Binding(
                    get: { currentSettings?.autoLoadRemoteImages ?? true },
                    set: { val in Task { _ = await store.updateSettings(.patch(autoLoadRemoteImages: val)) } }
                )
            )

            // VIP Senders
            VStack(alignment: .leading, spacing: 8) {
                Text("VIP 重要发件人（始终放行提醒，精确邮箱优先于域名）")
                    .font(.caption.weight(.medium))
                HStack {
                    TextField("boss@company.com 或 @bank.com", text: $newVipRule)
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        #endif
                        .autocorrectionDisabled()
                    Button("添加") {
                        addSenderRule(isVip: true)
                    }
                    .buttonStyle(.bordered)
                }
                if !vipRules.isEmpty {
                    ruleChipsList(rules: vipRules, tint: .green) { rule in
                        let next = vipRules.filter { $0 != rule }
                        Task { _ = await store.updateNotificationSenderRules(vipSenders: next) }
                    }
                }
            }
            .padding(.vertical, 4)

            // Muted Senders
            VStack(alignment: .leading, spacing: 8) {
                Text("已静音发件人（静音普通邮件，验证码仍自动放行）")
                    .font(.caption.weight(.medium))
                HStack {
                    TextField("promo@shop.com 或 @marketing.com", text: $newMutedRule)
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        #endif
                        .autocorrectionDisabled()
                    Button("添加") {
                        addSenderRule(isVip: false)
                    }
                    .buttonStyle(.bordered)
                }
                if !mutedRules.isEmpty {
                    ruleChipsList(rules: mutedRules, tint: .orange) { rule in
                        let next = mutedRules.filter { $0 != rule }
                        Task { _ = await store.updateNotificationSenderRules(mutedSenders: next) }
                    }
                }
            }
            .padding(.vertical, 4)
        } header: {
            Text("三层智能通知")
        }
    }

    private var appearanceSection: some View {
        Section("外观与主题调色板") {
            Picker(
                "外观模式",
                selection: Binding(
                    get: { currentSettings?.theme ?? .system },
                    set: { mode in Task { _ = await store.updateSettings(.patch(theme: mode)) } }
                )
            ) {
                ForEach(FfiThemeMode.allCases) { mode in
                    Text(themeModeLabel(mode)).tag(mode)
                }
            }
            .pickerStyle(.segmented)

            ThemePalettePickerView(store: store)
                .padding(.vertical, 4)
        }
    }

    private var aliasDomainsSection: some View {
        let domains = currentSettings?.aliasDomains ?? []
        return Section {
            HStack {
                TextField("添加自定义别名域名（如 mail.mydomain.com）", text: $newAliasDomain)
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()
                Button("添加") {
                    let normalized = normalizeAliasDomainInput(newAliasDomain)
                    guard !normalized.isEmpty else {
                        store.showToast("请输入有效的域名", isError: true)
                        return
                    }
                    var updated = domains
                    if !updated.contains(normalized) {
                        updated.append(normalized)
                    }
                    newAliasDomain = ""
                    Task {
                        let ok = await store.updateSettings(.patch(aliasDomains: updated))
                        if ok { store.showToast("已添加别名域名 @\(normalized)") }
                    }
                }
                .buttonStyle(.bordered)
            }

            if !domains.isEmpty {
                ruleChipsList(rules: domains.map { "@\($0)" }, tint: .blue) { display in
                    let rawDomain = normalizeAliasDomainInput(display)
                    let updated = domains.filter { $0 != rawDomain }
                    Task { _ = await store.updateSettings(.patch(aliasDomains: updated)) }
                }
            }
        } header: {
            Text("自定义别名域名（Cloudflare Email Routing / Catch-all）")
        }
    }

    private var proxySection: some View {
        Section("全局网络代理") {
            Toggle("启用全局代理", isOn: $proxyEnabled)
            if proxyEnabled {
                Picker("代理协议", selection: $proxyProtocol) {
                    Text("HTTP").tag(FfiProxyProtocol.http)
                    Text("SOCKS5").tag(FfiProxyProtocol.socks5)
                }
                .pickerStyle(.segmented)

                TextField("代理主机 (如 127.0.0.1)", text: $proxyHost)
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()

                TextField("代理端口 (如 7890)", text: $proxyPort)
                    #if os(iOS)
                    .keyboardType(.numberPad)
                    #endif

                TextField("用户名（可选）", text: $proxyUsername)
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()

                SecureField(
                    currentSettings?.proxyHasPassword == true ? "密码（留空保持不变）" : "密码（可选）",
                    text: $proxyPassword
                )
            }

            Button("保存代理配置") {
                let portVal = UInt16(proxyPort.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 7890
                let cleanHost = proxyHost.trimmingCharacters(in: .whitespacesAndNewlines)
                let cleanUser = proxyUsername.trimmingCharacters(in: .whitespacesAndNewlines)
                let cleanPass = proxyPassword.trimmingCharacters(in: .whitespacesAndNewlines)
                Task {
                    let ok = await store.updateSettings(
                        .patch(
                            proxyEnabled: proxyEnabled,
                            proxyProtocol: proxyProtocol,
                            proxyHost: cleanHost,
                            proxyPort: portVal,
                            proxyUsername: cleanUser.isEmpty ? "" : cleanUser,
                            proxyPassword: cleanPass.isEmpty ? nil : cleanPass
                        )
                    )
                    if ok {
                        proxyPassword = ""
                        store.showToast("代理配置已保存")
                    }
                }
            }
        }
    }

    private var syncAndCacheSection: some View {
        Section("同步频率与缓存") {
            Picker(
                "轮询同步间隔",
                selection: Binding(
                    get: { currentSettings?.pollIntervalSec ?? 30 },
                    set: { sec in Task { _ = await store.updateSettings(.patch(pollIntervalSec: sec)) } }
                )
            ) {
                Text("15 秒").tag(UInt64(15))
                Text("30 秒").tag(UInt64(30))
                Text("1 分钟").tag(UInt64(60))
                Text("2 分钟").tag(UInt64(120))
                Text("5 分钟").tag(UInt64(300))
            }

            Picker(
                "每邮箱最大本地缓存封数",
                selection: Binding(
                    get: { currentSettings?.maxMessagesPerAccount ?? 200 },
                    set: { count in Task { _ = await store.updateSettings(.patch(maxMessagesPerAccount: count)) } }
                )
            ) {
                Text("100 封").tag(UInt32(100))
                Text("200 封").tag(UInt32(200))
                Text("500 封").tag(UInt32(500))
                Text("1000 封").tag(UInt32(1000))
            }

            HStack {
                TextField("Outlook 默认 Azure Client ID（可选）", text: $outlookClientId)
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()
                Button("保存") {
                    let trimmed = outlookClientId.trimmingCharacters(in: .whitespacesAndNewlines)
                    Task {
                        let ok = await store.updateSettings(.patch(outlookDefaultClientId: trimmed))
                        if ok { store.showToast("Outlook Client ID 已保存") }
                    }
                }
                .buttonStyle(.bordered)
            }
        }
    }

    private var transferSection: some View {
        Section("跨设备加密同步") {
            Button {
                if let onOpenTransfer {
                    onOpenTransfer()
                } else {
                    showTransferSheet = true
                }
            } label: {
                Label("导出 / 导入加密 .mdock 与二维码", systemImage: "qrcode")
            }
        }
    }

    // MARK: - Helpers

    @ViewBuilder
    private func ruleChipsList(
        rules: [String],
        tint: Color,
        onRemove: @escaping (String) -> Void
    ) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(rules, id: \.self) { rule in
                    HStack(spacing: 4) {
                        Text(rule)
                            .font(.caption)
                        Button {
                            onRemove(rule)
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.caption2)
                        }
                        .buttonStyle(.borderless)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(tint.opacity(0.14), in: Capsule())
                    .foregroundStyle(tint)
                }
            }
        }
    }

    private func addSenderRule(isVip: Bool) {
        let raw = isVip ? newVipRule : newMutedRule
        let normalized = normalizeSenderRuleInput(raw)
        guard !normalized.isEmpty else {
            store.showToast("请输入合法的邮箱地址或 @域名", isError: true)
            return
        }
        var vip = currentSettings?.vipSenders ?? []
        var muted = currentSettings?.mutedSenders ?? []
        if isVip {
            if !vip.contains(normalized) { vip.append(normalized) }
            muted.removeAll { $0 == normalized }
            newVipRule = ""
        } else {
            if !muted.contains(normalized) { muted.append(normalized) }
            vip.removeAll { $0 == normalized }
            newMutedRule = ""
        }
        Task {
            let ok = await store.updateNotificationSenderRules(vipSenders: vip, mutedSenders: muted)
            if ok {
                store.showToast(isVip ? "已添加 VIP 规则：\(normalized)" : "已添加静音规则：\(normalized)")
            }
        }
    }

    private func hydrateLocalFields() {
        guard let s = store.settings else { return }
        proxyEnabled = s.proxyEnabled
        proxyProtocol = s.proxyProtocol
        proxyHost = s.proxyHost
        proxyPort = String(s.proxyPort)
        proxyUsername = s.proxyUsername ?? ""
        outlookClientId = s.outlookDefaultClientId ?? ""
        hydratedSettings = true
    }
}

extension SettingsHubView where PlatformExtras == EmptyView {
    public init(store: MailDockStore, onOpenTransfer: (() -> Void)? = nil) {
        self.init(store: store, onOpenTransfer: onOpenTransfer) { EmptyView() }
    }
}
