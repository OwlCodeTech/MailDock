import Foundation
import Security

private let aliasAlphabet = Array("abcdefghjkmnpqrstuvwxyz23456789")
private let passwordUpper = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ")
private let passwordLower = Array("abcdefghijklmnopqrstuvwxyz")
private let passwordDigits = Array("0123456789")
private let passwordSymbols = Array("!@#$%^&*-_=+")
private let passwordAll = passwordUpper + passwordLower + passwordDigits + passwordSymbols
private let transferPassphraseAlphabet = Array("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")

public let maxSealedJsonBytes = 2 * 1024 * 1024

private func secureRandomUInt32() -> UInt32 {
    var value: UInt32 = 0
    let status = withUnsafeMutableBytes(of: &value) { buffer in
        SecRandomCopyBytes(kSecRandomDefault, buffer.count, buffer.baseAddress!)
    }
    if status == errSecSuccess {
        return value
    }
    return UInt32.random(in: UInt32.min...UInt32.max)
}

private func secureRandomInt(upperBound: Int) -> Int {
    guard upperBound > 1 else { return 0 }
    let bound = UInt32(upperBound)
    let limit = UInt32.max - (UInt32.max % bound)
    var candidate = secureRandomUInt32()
    while candidate >= limit {
        candidate = secureRandomUInt32()
    }
    return Int(candidate % bound)
}

private func randomToken(length: Int, alphabet: [Character]) -> String {
    guard length > 0, !alphabet.isEmpty else { return "" }
    var chars: [Character] = []
    chars.reserveCapacity(length)
    for _ in 0..<length {
        chars.append(alphabet[secureRandomInt(upperBound: alphabet.count)])
    }
    return String(chars)
}

/// Normalizes a user-entered custom alias domain (trim, strip leading `@`, lowercase).
public func normalizeAliasDomainInput(_ raw: String) -> String {
    var trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    if trimmed.hasPrefix("@") {
        trimmed = String(trimmed.dropFirst()).trimmingCharacters(in: .whitespacesAndNewlines)
    }
    return trimmed.lowercased()
}

private func parseRecipientAddresses(_ raw: String) -> [String] {
    guard !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
        return []
    }
    var out: [String] = []
    var seen = Set<String>()
    let parts = raw.split { $0 == "," || $0 == ";" }
    let quoteTrimSet = CharacterSet(charactersIn: "\"'<>").union(.whitespacesAndNewlines)

    for part in parts {
        let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { continue }
        let candidate: String
        if let lt = trimmed.lastIndex(of: "<"),
           let gt = trimmed.lastIndex(of: ">"),
           lt < gt {
            let start = trimmed.index(after: lt)
            candidate = trimmed[start..<gt].trimmingCharacters(in: .whitespacesAndNewlines)
        } else {
            candidate = trimmed.trimmingCharacters(in: quoteTrimSet)
        }

        guard let atIdx = candidate.firstIndex(of: "@"), atIdx > candidate.startIndex else {
            continue
        }
        let local = candidate[..<atIdx]
        let host = candidate[candidate.index(after: atIdx)...]
        if local.isEmpty || host.isEmpty || host.contains("@") || candidate.contains(where: { $0.isWhitespace }) {
            continue
        }
        let normalized = candidate.lowercased()
        if seen.insert(normalized).inserted {
            out.append(normalized)
        }
    }
    return out
}

/// Extracts the original recipient alias from `toRaw` when it differs from `accountEmail`.
/// Mirrors Rust `maildock_core::models::extract_recipient_alias` 1:1.
public func extractRecipientAlias(
    toRaw: String,
    accountEmail: String,
    aliasDomains: [String]
) -> String? {
    let recipients = parseRecipientAddresses(toRaw)
    guard !recipients.isEmpty else { return nil }

    let accountLower = accountEmail.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    let normalizedDomains = aliasDomains
        .map(normalizeAliasDomainInput)
        .filter { !$0.isEmpty }

    // Priority 1: configured custom alias domain match differing from accountEmail.
    if !normalizedDomains.isEmpty {
        for addr in recipients where addr != accountLower {
            guard let atIdx = addr.firstIndex(of: "@") else { continue }
            let host = String(addr[addr.index(after: atIdx)...])
            if normalizedDomains.contains(host) {
                return addr
            }
        }
    }

    // Priority 2: same-host +tag subaddress (e.g., alice+github@gmail.com).
    if let acctAt = accountLower.firstIndex(of: "@"), acctAt > accountLower.startIndex {
        let acctLocal = String(accountLower[..<acctAt])
        let acctHost = String(accountLower[accountLower.index(after: acctAt)...])
        if !acctLocal.isEmpty && !acctHost.isEmpty {
            let prefix = "\(acctLocal)+"
            for addr in recipients {
                guard let atIdx = addr.firstIndex(of: "@"), atIdx > addr.startIndex else { continue }
                let local = String(addr[..<atIdx])
                let host = String(addr[addr.index(after: atIdx)...])
                if host == acctHost && local.hasPrefix(prefix) && local.count > prefix.count {
                    return addr
                }
            }
        }
    }

    // Priority 3: single-recipient catch-all fallback when recipient != accountEmail.
    if recipients.count == 1 && recipients[0] != accountLower {
        return recipients[0]
    }

    return nil
}

/// Generates an isolated catch-all alias email for a configured domain using `SecRandomCopyBytes`.
/// - With an ASCII service title slug (>= 2 chars): `<slug>-<random4>@<cleanDomain>`
/// - Otherwise: `<random8>@<cleanDomain>`
public func generateAliasEmail(domain: String, serviceTitle: String = "") -> String {
    let cleanDomain = normalizeAliasDomainInput(domain)
    guard !cleanDomain.isEmpty else { return "" }

    let lowered = serviceTitle.lowercased()
    var slugChars: [Character] = []
    var previousWasDash = false
    for scalar in lowered.unicodeScalars {
        let isAsciiAlnum = (scalar.value >= 97 && scalar.value <= 122) || (scalar.value >= 48 && scalar.value <= 57)
        if isAsciiAlnum {
            slugChars.append(Character(scalar))
            previousWasDash = false
        } else if !slugChars.isEmpty && !previousWasDash {
            slugChars.append("-")
            previousWasDash = true
        }
    }
    var slug = String(slugChars)
    while slug.hasSuffix("-") { slug.removeLast() }
    if slug.count > 16 {
        slug = String(slug.prefix(16))
        while slug.hasSuffix("-") { slug.removeLast() }
    }

    if slug.count >= 2 {
        return "\(slug)-\(randomToken(length: 4, alphabet: aliasAlphabet))@\(cleanDomain)"
    }
    return "\(randomToken(length: 8, alphabet: aliasAlphabet))@\(cleanDomain)"
}

/// Generates a strong random password (default 16 chars) using `SecRandomCopyBytes`.
public func generateStrongPassword(length: Int = 16) -> String {
    let targetLength = max(length, 4)
    var chars: [Character] = [
        passwordUpper[secureRandomInt(upperBound: passwordUpper.count)],
        passwordLower[secureRandomInt(upperBound: passwordLower.count)],
        passwordDigits[secureRandomInt(upperBound: passwordDigits.count)],
        passwordSymbols[secureRandomInt(upperBound: passwordSymbols.count)],
    ]
    chars.reserveCapacity(targetLength)
    for _ in 4..<targetLength {
        chars.append(passwordAll[secureRandomInt(upperBound: passwordAll.count)])
    }
    for i in stride(from: targetLength - 1, through: 1, by: -1) {
        let j = secureRandomInt(upperBound: i + 1)
        chars.swapAt(i, j)
    }
    return String(chars)
}

/// Generates a 12-character transfer passphrase formatted as `XXXX-XXXX-XXXX`.
public func generateTransferPassphrase() -> String {
    let raw = randomToken(length: 12, alphabet: transferPassphraseAlphabet)
    let p1 = raw.prefix(4)
    let p2 = raw.dropFirst(4).prefix(4)
    let p3 = raw.dropFirst(8).prefix(4)
    return "\(p1)-\(p2)-\(p3)"
}

public func validatePastedSealedJson(
    _ raw: String,
    maxBytes: Int = maxSealedJsonBytes
) -> Result<String, FfiError> {
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty else {
        return .failure(.MailDock(message: "请先粘贴加密 JSON 内容"))
    }
    guard let data = trimmed.data(using: .utf8), data.count <= maxBytes else {
        return .failure(.MailDock(message: "加密 JSON 内容过大（超过 2MB 限制）"))
    }
    guard trimmed.hasPrefix("{") && trimmed.hasSuffix("}") else {
        return .failure(.MailDock(message: "请输入有效的加密 JSON 对象（需以 { 开头并以 } 结尾）"))
    }
    do {
        let obj = try JSONSerialization.jsonObject(with: data, options: [])
        guard obj is [String: Any] else {
            return .failure(.MailDock(message: "加密内容必须是 JSON 对象"))
        }
        return .success(trimmed)
    } catch {
        return .failure(.MailDock(message: "JSON 格式无效，请检查是否完整复制了 .mdock 内容"))
    }
}

// MARK: - Multi-Part QR Chunk Collector

public struct QrScanProgress: Equatable {
    public let transferId: String?
    public let scannedCount: Int
    public let totalCount: Int
    public let scannedIndices: Set<Int>
    public let isComplete: Bool
    public let chunks: [String]
}

public enum QrAcceptResult: Equatable {
    case accepted(QrScanProgress)
    case duplicate(QrScanProgress)
    case resetAndAccepted(QrScanProgress)
    case invalid(reason: String, progress: QrScanProgress)
}

/// Collects MailDock multi-part QR chunks (`MD1:<index>/<total>:<4-hex-id>:<base64url-payload>`) in any order.
public final class QrChunkCollector {
    private var activeTransferId: String?
    private var activeTotal: Int = 0
    private var collected: [Int: String] = [:]

    public init() {}

    public var progress: QrScanProgress { snapshot() }

    @discardableResult
    public func reset() -> QrScanProgress {
        activeTransferId = nil
        activeTotal = 0
        collected.removeAll()
        return snapshot()
    }

    public func accept(_ raw: String) -> QrAcceptResult {
        guard let parsed = Self.parseChunk(raw) else {
            return .invalid(reason: "不是有效的 MailDock 同步二维码", progress: snapshot())
        }

        let switching = activeTransferId != nil &&
            (activeTransferId != parsed.transferId || activeTotal != parsed.total)

        if switching {
            activeTransferId = parsed.transferId
            activeTotal = parsed.total
            collected = [parsed.index: parsed.raw]
            return .resetAndAccepted(snapshot())
        }

        if activeTransferId == nil {
            activeTransferId = parsed.transferId
            activeTotal = parsed.total
        }

        if let existing = collected[parsed.index] {
            if existing == parsed.raw {
                return .duplicate(snapshot())
            }
            return .invalid(reason: "第 \(parsed.index) 片二维码内容冲突", progress: snapshot())
        }

        collected[parsed.index] = parsed.raw
        return .accepted(snapshot())
    }

    private func snapshot() -> QrScanProgress {
        let complete = activeTotal > 0 && collected.count == activeTotal
        let ordered = complete ? collected.keys.sorted().compactMap { collected[$0] } : []
        return QrScanProgress(
            transferId: activeTransferId,
            scannedCount: collected.count,
            totalCount: activeTotal,
            scannedIndices: Set(collected.keys),
            isComplete: complete,
            chunks: ordered
        )
    }

    private struct ParsedChunk {
        let index: Int
        let total: Int
        let transferId: String
        let raw: String
    }

    private static func parseChunk(_ raw: String) -> ParsedChunk? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let parts = trimmed.split(separator: ":", omittingEmptySubsequences: false)
        guard parts.count == 4, parts[0] == "MD1" else { return nil }

        let seq = parts[1].split(separator: "/", omittingEmptySubsequences: false)
        guard seq.count == 2,
              let index = Int(seq[0]),
              let total = Int(seq[1]),
              index >= 1,
              total >= 1,
              index <= total,
              total <= 99_999 else {
            return nil
        }

        let transferId = String(parts[2])
        guard transferId.count == 4,
              transferId.unicodeScalars.allSatisfy({
                  ($0.value >= 48 && $0.value <= 57) ||
                  ($0.value >= 65 && $0.value <= 70) ||
                  ($0.value >= 97 && $0.value <= 102)
              }) else {
            return nil
        }

        guard !parts[3].isEmpty else { return nil }
        return ParsedChunk(
            index: index,
            total: total,
            transferId: transferId.lowercased(),
            raw: trimmed
        )
    }
}
