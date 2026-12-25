import Foundation

/// The words that go into the blanks of a shortcut.
public enum FillIn {
    /// "谁=妈妈; 内容=到家了" or one per line. For automations in Apple Shortcuts, which hand over a single text.
    /// A text without "=" goes into `only`, the one blank the shortcut has.
    public static func read(_ text: String, only: String? = nil) -> [String: String] {
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return [:] }
        var found = [String: String](), last: String?
        for piece in text.split(whereSeparator: { ";；\n".contains($0) }) {
            if let equals = piece.firstIndex(where: { "=＝".contains($0) }) {
                let key = piece[..<equals].trimmingCharacters(in: .whitespaces)
                guard !key.isEmpty else { continue }
                found[key] = piece[piece.index(after: equals)...].trimmingCharacters(in: .whitespaces)
                last = key
            } else if let last {
                // A semicolon inside a value.
                found[last, default: ""] += "; " + piece.trimmingCharacters(in: .whitespaces)
            }
        }
        if found.isEmpty, let only { return [only: text] }
        return found
    }
}
