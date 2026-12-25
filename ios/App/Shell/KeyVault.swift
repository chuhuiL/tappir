import Foundation
import Security

/// Secrets in the Keychain: the owner's API keys, and in the device build the pairing with this iPhone. They stay on
/// this iPhone, are not in backups and can only be read while it is unlocked.
struct KeyVault: Sendable {
    struct Trouble: Error, LocalizedError {
        let status: OSStatus
        var errorDescription: String? { "Keychain \(status)" }
    }

    /// Keeps the kinds of secrets apart.
    let service: String

    init(_ kind: String) { service = (Bundle.main.bundleIdentifier ?? "") + "." + kind }

    private func query(_ name: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: name,
         kSecAttrSynchronizable as String: false]
    }

    func has(_ name: String) -> Bool { SecItemCopyMatching(query(name) as CFDictionary, nil) == errSecSuccess }

    /// Nil when there is none. A Keychain that refuses is an error, so that nobody mistakes it for "no key yet".
    func read(_ name: String) throws -> Data? {
        var wanted = query(name)
        wanted[kSecReturnData as String] = true
        var found: CFTypeRef?
        let status = SecItemCopyMatching(wanted as CFDictionary, &found)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = found as? Data else { throw Trouble(status: status) }
        return data
    }

    /// Nil removes it.
    func write(_ name: String, _ secret: Data?) throws {
        guard let secret else {
            let status = SecItemDelete(query(name) as CFDictionary)
            guard status == errSecSuccess || status == errSecItemNotFound else { throw Trouble(status: status) }
            return
        }
        let fields: [String: Any] = [kSecValueData as String: secret,
                                     kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        var status = SecItemUpdate(query(name) as CFDictionary, fields as CFDictionary)
        if status == errSecItemNotFound {
            status = SecItemAdd(query(name).merging(fields) { _, new in new } as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw Trouble(status: status) }
    }

    func text(_ name: String) throws -> String? { try read(name).map { String(decoding: $0, as: UTF8.self) } }
}
