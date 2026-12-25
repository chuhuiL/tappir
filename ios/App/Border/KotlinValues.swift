import Foundation
import PhoneAgentShared
import PhoneKit

/// Kotlin catches its own exceptions, not Swift errors. The words reach the owner.
func kotlinError(_ error: any Error) -> any Error {
    if (error as NSError).kotlinException != nil { return error }
    return KotlinIllegalStateException(message: error.localizedDescription).asError()
}

func kotlinBytes(_ data: Data) -> KotlinByteArray {
    let bytes = KotlinByteArray(size: Int32(data.count))
    for (index, byte) in data.enumerated() { bytes.set(index: Int32(index), value: Int8(bitPattern: byte)) }
    return bytes
}

/// The files of the shared core: settings, shortcuts and the record of the running task.
final class KotlinFiles: NSObject, TextFiles, @unchecked Sendable {
    private let files: FolderFiles

    init(_ files: FolderFiles) { self.files = files }

    func read(name: String) async throws -> String? {
        do { return try await files.read(name) } catch { throw kotlinError(error) }
    }

    func write(name: String, text: String) async throws {
        do { try await files.write(name, text) } catch { throw kotlinError(error) }
    }

    func delete(name: String) async throws {
        do { try await files.delete(name) } catch { throw kotlinError(error) }
    }

    func names(folder: String) async throws -> [String] {
        do { return try await files.names(folder) } catch { throw kotlinError(error) }
    }
}

/// Follows a Kotlin StateFlow for as long as the app lives: `use` gets the current value and then every new one.
@MainActor func follow<Value>(_ flow: any Kotlinx_coroutines_coreStateFlow, _ use: @escaping @MainActor (Value) -> Void) {
    // The form with a completion handler, called on the main thread. Kotlin starts its coroutine right here.
    flow.collect(collector: Collector(use)) { _ in }
}

private final class Collector<Value>: NSObject, Kotlinx_coroutines_coreFlowCollector, @unchecked Sendable {
    private let use: @MainActor (Value) -> Void
    init(_ use: @escaping @MainActor (Value) -> Void) { self.use = use }

    func emit(value: Any?) async throws {
        guard let value = value as? Value else { return }
        await use(value)
    }
}
