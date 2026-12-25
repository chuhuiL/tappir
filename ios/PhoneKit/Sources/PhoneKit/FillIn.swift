import Foundation

/// The words that go into the blanks of a shortcut.
public enum FillIn {
    /// "谁=妈妈; 内容=到家了" or one per line. For automations in Apple Shortcuts, which hand over a single text.
    ///
    /// Only the names of the shortcut's own blanks begin a new value, so an address with "=" in it stays whole. Words
    /// without a name go into `open`, the one blank that still needs some, or into the only blank there is. Nil when
    /// they fit nowhere: dropping them would run the shortcut with something the owner did not ask for.
    public static func read(_ text: String, names: [String], open: String? = nil) -> [String: String]? {
        guard !names.isEmpty else { return [:] }
        var found = [String: String](), name: String?, rest = text[...], nameless = ""
        while true {
            // Up to the next piece that begins with the name of a blank.
            var end = rest.startIndex, next: (name: String, value: String.Index)?
            while next == nil, end < rest.endIndex {
                let from = end == rest.startIndex ? end : rest.index(after: end)
                next = start(rest[from...], names)
                if next == nil { end = rest[from...].firstIndex(where: isBreak) ?? rest.endIndex }
            }
            let value = rest[..<end].trimmingCharacters(in: .whitespacesAndNewlines)
            if let name { found[name] = value } else { nameless = value }
            guard let next else { break }
            name = next.name
            rest = rest[next.value...]
        }
        if !nameless.isEmpty {
            guard let place = open ?? (names.count == 1 ? names[0] : nil), found[place] == nil else { return nil }
            found[place] = nameless
        }
        return found
    }

    private static func isBreak(_ character: Character) -> Bool { character.isNewline || ";；".contains(character) }

    /// The blank whose name and "=" stand at the beginning, and where its value begins.
    private static func start(_ text: Substring, _ names: [String]) -> (name: String, value: String.Index)? {
        guard let equals = text.firstIndex(where: { "=＝".contains($0) || isBreak($0) }), !isBreak(text[equals]) else { return nil }
        let key = AppNames.plain(String(text[..<equals]))
        guard let name = names.first(where: { AppNames.plain($0) == key }) else { return nil }
        return (name, text.index(after: equals))
    }
}
