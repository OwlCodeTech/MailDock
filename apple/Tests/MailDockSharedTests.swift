import Foundation
import XCTest
@testable import MailDock_macOS

final class MailDockSharedTests: XCTestCase {

    // MARK: - Formatters

    func testFormattersCanonicalLabelsAndOtpDisplay() {
        XCTAssertEqual(folderLabel(.inbox), "收件箱")
        XCTAssertEqual(folderLabel(.junk), "垃圾邮件")
        XCTAssertEqual(folderLabel(.sent), "已发送")
        XCTAssertEqual(folderLabel(.drafts), "草稿箱")
        XCTAssertEqual(folderLabel(.trash), "回收站")
        XCTAssertNotEqual(folderLabel(.trash), "已删除邮件")

        XCTAssertEqual(categoryLabel(nil), "全部")
        XCTAssertEqual(categoryLabel(.otp), "验证码")
        XCTAssertEqual(categoryLabel(.security), "安全")
        XCTAssertEqual(categoryLabel(.billing), "账单")
        XCTAssertEqual(categoryLabel(.order), "订单")
        XCTAssertEqual(categoryLabel(.promotion), "推广")

        XCTAssertEqual(formatOtpDisplay("482910"), "482 910")
        XCTAssertEqual(formatOtpDisplay("12345678"), "1234 5678")
        XCTAssertEqual(formatOtpDisplay("AB12"), "AB12")

        XCTAssertEqual(formatByteSize(0), "0 B")
        XCTAssertEqual(formatByteSize(512), "512 B")
        XCTAssertEqual(formatByteSize(2048), "2.0 KB")
    }

    // MARK: - Alias & Password Helpers

    func testAliasHelpersNormalizationExtractionAndGeneration() {
        XCTAssertEqual(normalizeAliasDomainInput("  @Mail.Example.COM "), "mail.example.com")
        XCTAssertEqual(normalizeAliasDomainInput("catchall.dev"), "catchall.dev")

        // Priority 1: configured custom alias domain
        let customAlias = extractRecipientAlias(
            toRaw: "GitHub <github-a1b2@alias.example.com>, me@gmail.com",
            accountEmail: "me@gmail.com",
            aliasDomains: ["alias.example.com"]
        )
        XCTAssertEqual(customAlias, "github-a1b2@alias.example.com")

        // Priority 2: +tag subaddress
        let plusAlias = extractRecipientAlias(
            toRaw: "me+shopping@gmail.com",
            accountEmail: "me@gmail.com",
            aliasDomains: []
        )
        XCTAssertEqual(plusAlias, "me+shopping@gmail.com")

        // Priority 3: single catch-all differing from account email
        let catchAll = extractRecipientAlias(
            toRaw: "service@mybox.io",
            accountEmail: "real@gmail.com",
            aliasDomains: []
        )
        XCTAssertEqual(catchAll, "service@mybox.io")

        // Same as account email -> nil
        XCTAssertNil(
            extractRecipientAlias(
                toRaw: "me@gmail.com",
                accountEmail: "me@gmail.com",
                aliasDomains: ["alias.example.com"]
            )
        )

        let slugAlias = generateAliasEmail(domain: "@MyAlias.IO", serviceTitle: "GitHub Pro")
        XCTAssertTrue(slugAlias.hasPrefix("github-pro-"))
        XCTAssertTrue(slugAlias.hasSuffix("@myalias.io"))

        let randomAlias = generateAliasEmail(domain: "myalias.io", serviceTitle: "中文服务")
        XCTAssertTrue(randomAlias.hasSuffix("@myalias.io"))
        XCTAssertEqual(randomAlias.split(separator: "@").first?.count, 8)

        let strong = generateStrongPassword(length: 16)
        XCTAssertEqual(strong.count, 16)
        XCTAssertTrue(strong.contains(where: \.isUppercase))
        XCTAssertTrue(strong.contains(where: \.isLowercase))
        XCTAssertTrue(strong.contains(where: \.isNumber))

        let passphrase = generateTransferPassphrase()
        XCTAssertEqual(passphrase.count, 14)
        XCTAssertEqual(passphrase.split(separator: "-").map(\.count), [4, 4, 4])

        // Multi-part QR collector out-of-order assembly
        let collector = QrChunkCollector()
        let first = collector.accept("MD1:2/2:ab12:cGF5bG9hZDI")
        if case .accepted(let p1) = first {
            XCTAssertFalse(p1.isComplete)
            XCTAssertEqual(p1.scannedCount, 1)
        } else {
            XCTFail("Expected accepted chunk")
        }
        let second = collector.accept("MD1:1/2:ab12:cGF5bG9hZDE")
        if case .accepted(let p2) = second {
            XCTAssertTrue(p2.isComplete)
            XCTAssertEqual(p2.chunks, ["MD1:1/2:ab12:cGF5bG9hZDE", "MD1:2/2:ab12:cGF5bG9hZDI"])
        } else {
            XCTFail("Expected completed chunks")
        }
    }

    // MARK: - Notification Rule Helpers

    func testNotificationRuleHelpersPrecedenceAndDnsBoundary() {
        XCTAssertEqual(normalizeSenderRuleInput("  Boss@Corp.COM "), "boss@corp.com")
        XCTAssertEqual(normalizeSenderRuleInput("bank.com"), "@bank.com")
        XCTAssertEqual(normalizeSenderRuleInput("@BANK.COM"), "@bank.com")
        XCTAssertEqual(normalizeSenderRuleInput("not a domain"), "")

        // DNS boundary protection: evilbank.com MUST NOT match @bank.com
        let spoofed = senderMatchesRuleList("alerts@evilbank.com", rules: ["@bank.com"])
        XCTAssertFalse(spoofed.exact)
        XCTAssertFalse(spoofed.domain)

        // Subdomain match: sub.bank.com DOES match @bank.com
        let subdomain = senderMatchesRuleList("alerts@sub.bank.com", rules: ["@bank.com"])
        XCTAssertFalse(subdomain.exact)
        XCTAssertTrue(subdomain.domain)

        // Exact VIP beats domain mute
        let exactVipOverDomainMute = resolveSenderNotificationState(
            fromEmail: "ceo@corp.com",
            vipSenders: ["ceo@corp.com"],
            mutedSenders: ["@corp.com"]
        )
        XCTAssertEqual(exactVipOverDomainMute, .vip)

        // Exact mute beats exact VIP
        let exactMuteOverExactVip = resolveSenderNotificationState(
            fromEmail: "bot@corp.com",
            vipSenders: ["bot@corp.com"],
            mutedSenders: ["bot@corp.com"]
        )
        XCTAssertEqual(exactMuteOverExactVip, .muted)

        // Domain mute beats domain VIP
        let domainMuteOverDomainVip = resolveSenderNotificationState(
            fromEmail: "news@shop.com",
            vipSenders: ["@shop.com"],
            mutedSenders: ["@shop.com"]
        )
        XCTAssertEqual(domainMuteOverDomainVip, .muted)

        // Toggle helpers keep VIP and Mute mutually exclusive for exact address
        let toggledVip = toggleVipSenderLists(
            fromEmail: "Alice <alice@example.com>",
            vipSenders: [],
            mutedSenders: ["alice@example.com"]
        )
        XCTAssertTrue(toggledVip.active)
        XCTAssertEqual(toggledVip.vipSenders, ["alice@example.com"])
        XCTAssertTrue(toggledVip.mutedSenders.isEmpty)
    }

    // MARK: - Theme Palette

    func testThemePalettePresetsAndCustomHex() {
        let expectedIds = [
            "graphite", "ocean", "sage", "amber", "terracotta", "indigo", "plum", "slate",
        ]
        XCTAssertEqual(AccentPreset.allCases.map(\.rawValue), expectedIds)

        XCTAssertTrue(isValidHexColor("#225cc7"))
        XCTAssertTrue(isValidHexColor("#ABCDEF"))
        XCTAssertFalse(isValidHexColor("225cc7"))
        XCTAssertFalse(isValidHexColor("#12345"))

        XCTAssertEqual(normalizeAccentColor("  OCEAN "), "ocean")
        XCTAssertEqual(normalizeAccentColor("#11AA22"), "#11aa22")
        XCTAssertEqual(normalizeAccentColor("invalid"), "graphite")

        XCTAssertEqual(resolveAccentHex("graphite", isDark: false), "#3f444d")
        XCTAssertEqual(resolveAccentHex("graphite", isDark: true), "#c8cdd6")
        XCTAssertEqual(resolveAccentHex("#123456", isDark: true), "#123456")

        let darkPalette = MailDockThemePalette(accentColor: "ocean", colorScheme: .dark)
        XCTAssertTrue(darkPalette.isDark)
        XCTAssertEqual(darkPalette.accentHex, "#6998f2")
    }

    // MARK: - Secret Vault

    func testInMemorySecretVaultRoundTrip() throws {
        let vault = InMemorySecretVault()
        let plaintext = Data("maildock-secret-token-42".utf8)

        let sealed = try vault.seal(plaintext: plaintext)
        XCTAssertTrue(sealed.hasPrefix("v1:"))

        let unsealed = try vault.unseal(sealed: sealed)
        XCTAssertEqual(unsealed, plaintext)

        XCTAssertThrowsError(try vault.unseal(sealed: "bad-prefix:abc")) { error in
            guard case FfiError.Vault = error else {
                XCTFail("Expected FfiError.Vault, got \(error)")
                return
            }
        }
    }

    // MARK: - Rust Core Client Smoke Test (:memory: SQLite)

    func testMailDockCoreClientInMemorySmoke() async throws {
        let client = try MailDockCoreClient(dbPath: ":memory:", vault: InMemorySecretVault())

        let initialSettings = try await client.getSettings()
        XCTAssertEqual(initialSettings.notificationMode, .smartImportant)
        XCTAssertTrue(initialSettings.autoLoadRemoteImages)
        XCTAssertTrue(initialSettings.notifyOnNewMail)
        XCTAssertTrue(initialSettings.vipSenders.isEmpty)
        XCTAssertTrue(initialSettings.mutedSenders.isEmpty)

        let updatedSettings = try await client.updateSettings(
            .patch(
                notificationMode: .otpOnly,
                vipSenders: ["boss@corp.com"],
                mutedSenders: ["promo.example.com"],
                aliasDomains: ["alias.example.com"]
            )
        )
        XCTAssertEqual(updatedSettings.notificationMode, .otpOnly)
        XCTAssertFalse(updatedSettings.notifyOnNewMail)
        XCTAssertEqual(updatedSettings.vipSenders, ["boss@corp.com"])
        XCTAssertEqual(updatedSettings.mutedSenders, ["@promo.example.com"])
        XCTAssertEqual(updatedSettings.aliasDomains, ["alias.example.com"])

        // Restore missing message must fail cleanly
        do {
            _ = try await client.restoreMessage(messageId: "missing-message-id")
            XCTFail("Expected restoreMessage to throw for nonexistent ID")
        } catch {
            XCTAssertFalse(friendlyError(error).isEmpty)
        }

        // Empty trash on clean database succeeds with 0 deleted
        let emptied = try await client.emptyTrash(accountId: nil, providers: nil)
        XCTAssertEqual(emptied.deletedCount, 0)
        XCTAssertEqual(emptied.affectedAccounts, 0)
        XCTAssertTrue(emptied.failedAccounts.isEmpty)

        // Safe URL filter
        let blocked = await client.parseHttpsUrlSafe(raw: "javascript:alert(1)")
        XCTAssertNil(blocked)
        let allowed = await client.parseHttpsUrlSafe(raw: "https://example.com/verify")
        XCTAssertEqual(allowed, "https://example.com/verify")

        // Create account + vault entry round-trip using InMemorySecretVault
        let createdAccount = try await client.createAccount(
            FfiCreateAccountInput(
                provider: .custom,
                label: "Work",
                color: "#3B82F6",
                email: "alice@example.org",
                imapHost: "imap.example.org",
                imapPort: 993,
                smtpHost: "smtp.example.org",
                smtpPort: 587,
                useTls: true,
                authType: .password,
                password: "app-password-1234",
                oauthSessionId: nil,
                oauthClientId: nil,
                useProxy: false,
                notifyEnabled: true
            )
        )
        XCTAssertEqual(createdAccount.email, "alice@example.org")
        XCTAssertEqual(createdAccount.smtpHost, "smtp.example.org")
        XCTAssertEqual(createdAccount.smtpPort, 587)

        let entry = try await client.createVaultEntry(
            FfiCreateVaultEntryInput(
                accountId: createdAccount.id,
                entryKind: .credential,
                title: "GitHub",
                username: "github-a1b2@alias.example.com",
                password: generateStrongPassword(),
                url: "https://github.com",
                note: "Primary dev account"
            )
        )
        XCTAssertEqual(entry.title, "GitHub")
        let entries = try await client.listVaultEntries(accountId: createdAccount.id, search: "GitHub")
        XCTAssertEqual(entries.count, 1)
    }
}
