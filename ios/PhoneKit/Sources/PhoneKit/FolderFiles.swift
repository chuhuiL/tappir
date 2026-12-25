import Foundation

/// Small named text files in one folder. Names may contain one or more folders: "shortcuts/abc.json".
public actor FolderFiles {
    public struct BadName: Error, LocalizedError {
        public let name: String
        public var errorDescription: String? { "Not a file name: \(name)" }
    }

    private let root: URL

    public init(root: URL) { self.root = root }

    /// Nil when there is no such file. A file that exists and can't be read is an error, never "empty": whoever asked
    /// might write a fresh one over it.
    public func read(_ name: String) throws -> String? {
        let url = try place(name)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        return try String(contentsOf: url, encoding: .utf8)
    }

    /// Written beside the old file and then moved over it, so a crash leaves either the old or the new content.
    public func write(_ name: String, _ text: String) throws {
        let url = try place(name)
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        #if os(iOS)
        // What the owner said, their settings and their details stay on this phone, as on Android.
        var folder = root, kept = URLResourceValues()
        kept.isExcludedFromBackup = true
        try folder.setResourceValues(kept)
        // Readable after the first unlock, so that a task can still write its record when the screen goes dark.
        try Data(text.utf8).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        #else
        try Data(text.utf8).write(to: url, options: .atomic)
        #endif
    }

    public func delete(_ name: String) throws {
        let url = try place(name)
        if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
    }

    /// The files directly in `folder`, without the folder's name, sorted.
    public func names(_ folder: String) throws -> [String] {
        let url = folder.isEmpty ? root : try place(folder)
        guard FileManager.default.fileExists(atPath: url.path) else { return [] }
        return try FileManager.default.contentsOfDirectory(at: url, includingPropertiesForKeys: [.isRegularFileKey],
                                                           options: .skipsHiddenFiles)
            .filter { try $0.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true }
            .map(\.lastPathComponent).sorted()
    }

    private func place(_ name: String) throws -> URL {
        let parts = name.split(separator: "/", omittingEmptySubsequences: false)
        guard !parts.isEmpty, parts.allSatisfy({ !$0.isEmpty && !$0.hasPrefix(".") && !$0.contains("\0") && !$0.contains("\\") }) else {
            throw BadName(name: name)
        }
        return parts.reduce(root) { $0.appendingPathComponent(String($1)) }
    }
}
