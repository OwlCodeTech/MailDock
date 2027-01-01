import Foundation

public let maxNotificationSenderRules = 200

public enum SenderNotificationState: Equatable, Hashable {
    case vip
    case muted
    case none
}

public struct SenderRuleMatch: Equatable, Hashable {
    public let exact: Bool
    public let domain: Bool

    public init(exact: Bool, domain: Bool) {
        self.exact = exact
        self.domain = domain
    }
}

public struct SenderRuleToggleResult: Equatable, Hashable {
    public let vipSenders: [String]
    public let mutedSenders: [String]
    public let active: Bool
    public let normalizedEmail: String

    public init(
        vipSenders: [String],
        mutedSenders: [String],
        active: Bool,
        normalizedEmail: String
    ) {
        self.vipSenders = vipSenders
        self.mutedSenders = mutedSenders
        self.active = active
        self.normalizedEmail = normalizedEmail
    }
}

public func notificationModeLabel(_ mode: FfiNotificationMode) -> String {
    switch mode {
    case .otpOnly: return "仅验证码"
    case .smartImportant: return "智能重要"
    case .all: return "全部新邮件"
    }
}

public func notificationModeSummary(_ mode: FfiNotificationMode) -> String {
    switch mode {
    case .otpOnly:
        return "只弹验证码与 VIP 重要发件人，其余静默入箱。"
    case .smartImportant:
        return "验证码、安全、账单、订单与真人直发邮件弹窗；推广与垃圾箱非验证码自动静默。"
    case .all:
        return "除已静音发件人与垃圾箱非验证码外，所有收件箱新邮件均弹窗。"
    }
}

private func isValidDnsDomain(_ domain: String) -> Bool {
    guard domain.count >= 3, domain.count <= 253, domain.contains(".") else {
        return false
    }
    let labels = domain.split(separator: ".", omittingEmptySubsequences: false)
    guard labels.count >= 2 else { return false }
    for label in labels {
        guard !label.isEmpty, label.count <= 63,
              !label.hasPrefix("-"), !label.hasSuffix("-") else {
            return false
        }
        let validChars = label.unicodeScalars.allSatisfy { s in
            (s.value >= 97 && s.value <= 122) ||
            (s.value >= 48 && s.value <= 57) ||
            s.value == 45
        }
        if !validChars { return false }
    }
    guard let tld = labels.last else { return false }
    let isAlphaTld = tld.count >= 2 && tld.unicodeScalars.allSatisfy { $0.value >= 97 && $0.value <= 122 }
    let isPunycodeTld = tld.hasPrefix("xn--") && tld.count > 4
    return isAlphaTld || isPunycodeTld
}

private let validLocalScalars: Set<UInt32> = {
    var set = Set<UInt32>()
    for v in UInt32(97)...122 { set.insert(v) }
    for v in UInt32(48)...57 { set.insert(v) }
    for ch in "!#$%&'*+-/=?^_`{|}~.".unicodeScalars { set.insert(ch.value) }
    return set
}()

private func isValidRuleEmail(_ email: String) -> Bool {
    guard let atIdx = email.firstIndex(of: "@"), atIdx > email.startIndex else {
        return false
    }
    let local = String(email[..<atIdx])
    let host = String(email[email.index(after: atIdx)...])
    guard !local.isEmpty, local.count <= 64, email.count <= 254,
          !host.contains("@"), isValidDnsDomain(host),
          !local.hasPrefix("."), !local.hasSuffix("."), !local.contains("..") else {
        return false
    }
    return local.unicodeScalars.allSatisfy { validLocalScalars.contains($0.value) }
}

/// Normalizes a raw `From` header or email address into lowercase `local@host`.
public func normalizeSenderEmail(_ raw: String) -> String? {
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty else { return nil }

    let quoteTrim = CharacterSet(charactersIn: "\"'<>").union(.whitespacesAndNewlines)
    let candidate: String
    if let lt = trimmed.lastIndex(of: "<"),
       let gt = trimmed.lastIndex(of: ">"),
       lt < gt {
        candidate = trimmed[trimmed.index(after: lt)..<gt].trimmingCharacters(in: .whitespacesAndNewlines)
    } else {
        candidate = trimmed.trimmingCharacters(in: quoteTrim)
    }

    guard let atIdx = candidate.firstIndex(of: "@"), atIdx > candidate.startIndex else {
        return nil
    }
    let local = candidate[..<atIdx]
    let host = candidate[candidate.index(after: atIdx)...]
    if local.isEmpty || host.isEmpty || host.contains("@") || candidate.contains(where: { $0.isWhitespace }) {
        return nil
    }
    return candidate.lowercased()
}

/// Normalizes a user-entered VIP / Mute sender rule (`user@domain.tld`, `@domain.tld`, or `domain.tld` -> `@domain.tld`).
/// Returns `""` when empty or invalid.
public func normalizeSenderRuleInput(_ raw: String) -> String {
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty else { return "" }
    let lower = trimmed.lowercased()
    if lower.hasPrefix("@") {
        let domain = String(lower.dropFirst())
        return isValidDnsDomain(domain) ? "@\(domain)" : ""
    }
    if lower.contains("@") {
        return isValidRuleEmail(lower) ? lower : ""
    }
    if isValidDnsDomain(lower) {
        return "@\(lower)"
    }
    return ""
}

public func normalizeSenderRuleList(_ rules: [String]) -> [String] {
    var out: [String] = []
    var seen = Set<String>()
    for raw in rules {
        let normalized = normalizeSenderRuleInput(raw)
        if !normalized.isEmpty && seen.insert(normalized).inserted {
            out.append(normalized)
            if out.count >= maxNotificationSenderRules {
                break
            }
        }
    }
    return out
}

/// Checks whether `fromEmail` matches any exact-email or `@domain` entry in `rules`.
/// Domain rules enforce DNS label boundaries (`host == domain || host.hasSuffix("." + domain)`),
/// so `evilbank.com` never matches `@bank.com`.
public func senderMatchesRuleList(_ fromEmail: String, rules: [String]) -> SenderRuleMatch {
    guard let sender = normalizeSenderEmail(fromEmail),
          let atIdx = sender.firstIndex(of: "@") else {
        return SenderRuleMatch(exact: false, domain: false)
    }
    let host = String(sender[sender.index(after: atIdx)...])
    var exact = false
    var domain = false

    for rawRule in rules {
        let rule = rawRule.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !rule.isEmpty else { continue }
        if !rule.hasPrefix("@") && rule.contains("@") {
            if rule.lowercased() == sender {
                exact = true
            }
            continue
        }
        let ruleDomain = (rule.hasPrefix("@") ? String(rule.dropFirst()) : rule)
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
        guard !ruleDomain.isEmpty, !host.isEmpty else { continue }
        if host == ruleDomain || host.hasSuffix(".\(ruleDomain)") {
            domain = true
        }
    }
    return SenderRuleMatch(exact: exact, domain: domain)
}

/// Evaluates effective notification override state for a sender.
/// Exact email rules beat domain rules; within the same specificity, Mute beats VIP.
public func resolveSenderNotificationState(
    fromEmail: String,
    vipSenders: [String],
    mutedSenders: [String]
) -> SenderNotificationState {
    let mutedMatch = senderMatchesRuleList(fromEmail, rules: mutedSenders)
    let vipMatch = senderMatchesRuleList(fromEmail, rules: vipSenders)

    if mutedMatch.exact { return .muted }
    if vipMatch.exact { return .vip }
    if mutedMatch.domain { return .muted }
    if vipMatch.domain { return .vip }
    return .none
}

/// Toggles an exact sender address in `vipSenders`; enabling VIP removes the exact address from `mutedSenders`.
public func toggleVipSenderLists(
    fromEmail: String,
    vipSenders: [String],
    mutedSenders: [String]
) -> SenderRuleToggleResult {
    guard let normalized = normalizeSenderEmail(fromEmail) else {
        return SenderRuleToggleResult(
            vipSenders: vipSenders,
            mutedSenders: mutedSenders,
            active: false,
            normalizedEmail: ""
        )
    }
    let alreadyExactVip = vipSenders.contains {
        $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == normalized
    }
    if alreadyExactVip {
        return SenderRuleToggleResult(
            vipSenders: vipSenders.filter {
                $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() != normalized
            },
            mutedSenders: mutedSenders,
            active: false,
            normalizedEmail: normalized
        )
    }
    return SenderRuleToggleResult(
        vipSenders: vipSenders + [normalized],
        mutedSenders: mutedSenders.filter {
            $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() != normalized
        },
        active: true,
        normalizedEmail: normalized
    )
}

/// Toggles an exact sender address in `mutedSenders`; enabling mute removes the exact address from `vipSenders`.
public func toggleMutedSenderLists(
    fromEmail: String,
    vipSenders: [String],
    mutedSenders: [String]
) -> SenderRuleToggleResult {
    guard let normalized = normalizeSenderEmail(fromEmail) else {
        return SenderRuleToggleResult(
            vipSenders: vipSenders,
            mutedSenders: mutedSenders,
            active: false,
            normalizedEmail: ""
        )
    }
    let alreadyExactMuted = mutedSenders.contains {
        $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == normalized
    }
    if alreadyExactMuted {
        return SenderRuleToggleResult(
            vipSenders: vipSenders,
            mutedSenders: mutedSenders.filter {
                $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() != normalized
            },
            active: false,
            normalizedEmail: normalized
        )
    }
    return SenderRuleToggleResult(
        vipSenders: vipSenders.filter {
            $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() != normalized
        },
        mutedSenders: mutedSenders + [normalized],
        active: true,
        normalizedEmail: normalized
    )
}
