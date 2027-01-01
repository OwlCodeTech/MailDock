import CryptoKit
import Foundation
import Security

internal enum VaultCryptoBox {
    static let prefix = "v1:"
    private static let minimumCombinedLength = 12 + 16

    static func seal(key: SymmetricKey, plaintext: Data) throws -> String {
        do {
            let nonce = AES.GCM.Nonce()
            let sealedBox = try AES.GCM.seal(plaintext, using: key, nonce: nonce)
            guard let combined = sealedBox.combined else {
                throw FfiError.Vault(message: "Failed to encode AES-GCM sealed payload")
            }
            return prefix + combined.base64EncodedString()
        } catch let error as FfiError {
            throw error
        } catch {
            throw FfiError.Vault(message: "AES-GCM seal failed: \(error.localizedDescription)")
        }
    }

    static func unseal(key: SymmetricKey, sealed: String) throws -> Data {
        do {
            guard sealed.hasPrefix(prefix) else {
                throw FfiError.Vault(message: "Unsupported vault payload format")
            }
            let encoded = String(sealed.dropFirst(prefix.count))
            guard let combined = Data(base64Encoded: encoded),
                  combined.count >= minimumCombinedLength else {
                throw FfiError.Vault(message: "Corrupted vault payload")
            }
            let sealedBox = try AES.GCM.SealedBox(combined: combined)
            return try AES.GCM.open(sealedBox, using: key)
        } catch let error as FfiError {
            throw error
        } catch {
            throw FfiError.Vault(message: "AES-GCM unseal failed: \(error.localizedDescription)")
        }
    }
}

/// Hardware-backed Apple Keychain AES-256-GCM implementation of Rust's `ForeignSecretVault`.
public final class KeychainSecretVault: ForeignSecretVault {
    private let service: String
    private let account: String
    private let lock = NSLock()
    private var cachedKey: SymmetricKey?

    public init(
        service: String = "com.maildock.vault.masterkey",
        account: String = "master-key-v1"
    ) {
        self.service = service
        self.account = account
    }

    public func seal(plaintext: Data) throws -> String {
        let key = try loadOrCreateMasterKey()
        return try VaultCryptoBox.seal(key: key, plaintext: plaintext)
    }

    public func unseal(sealed: String) throws -> Data {
        let key = try loadOrCreateMasterKey()
        return try VaultCryptoBox.unseal(key: key, sealed: sealed)
    }

    private func loadOrCreateMasterKey() throws -> SymmetricKey {
        lock.lock()
        defer { lock.unlock() }

        if let cachedKey {
            return cachedKey
        }

        if let existing = try readKeyFromKeychain() {
            cachedKey = existing
            return existing
        }

        let newKey = SymmetricKey(size: .bits256)
        let rawKeyData = newKey.withUnsafeBytes { Data($0) }
        let addQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData as String: rawKeyData,
        ]

        let status = SecItemAdd(addQuery as CFDictionary, nil)
        if status == errSecSuccess {
            cachedKey = newKey
            return newKey
        }
        if status == errSecDuplicateItem, let existing = try readKeyFromKeychain() {
            cachedKey = existing
            return existing
        }
        throw FfiError.Vault(message: "Unable to persist Keychain master key (OSStatus \(status))")
    }

    private func readKeyFromKeychain() throws -> SymmetricKey? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]

        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        switch status {
        case errSecSuccess:
            guard let data = result as? Data, data.count == 32 else {
                throw FfiError.Vault(message: "Stored Keychain master key has unexpected length")
            }
            return SymmetricKey(data: data)
        case errSecItemNotFound:
            return nil
        default:
            throw FfiError.Vault(message: "Unable to read Keychain master key (OSStatus \(status))")
        }
    }
}

/// Deterministic in-memory AES-256-GCM vault for unit tests, headless CI hosts, and Xcode previews.
public final class InMemorySecretVault: ForeignSecretVault {
    private let key: SymmetricKey
    private let lock = NSLock()

    public init(keyData: Data? = nil) {
        if let keyData, keyData.count == 32 {
            self.key = SymmetricKey(data: keyData)
        } else {
            self.key = SymmetricKey(size: .bits256)
        }
    }

    public func seal(plaintext: Data) throws -> String {
        lock.lock()
        defer { lock.unlock() }
        return try VaultCryptoBox.seal(key: key, plaintext: plaintext)
    }

    public func unseal(sealed: String) throws -> Data {
        lock.lock()
        defer { lock.unlock() }
        return try VaultCryptoBox.unseal(key: key, sealed: sealed)
    }
}
