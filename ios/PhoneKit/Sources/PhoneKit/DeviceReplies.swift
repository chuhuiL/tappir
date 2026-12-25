import Foundation

/// Reads what the native library says. No phone is needed to test this part, so it lives here and not in `DeviceLink`.
public enum DeviceReplies {
    private struct Receipt: Decodable { let ok: Bool; let invalid: Bool?; let error: String? }

    /// The receipt of an input. A missing or unreadable one is not proof that nothing was sent.
    public static func result(_ json: Data?) -> LinkResult {
        guard let json, let receipt = try? JSONDecoder().decode(Receipt.self, from: json) else { return .uncertain("no receipt") }
        if receipt.ok { return .accepted }
        if receipt.invalid == true { return .refused(receipt.error ?? "refused") }
        return .uncertain(receipt.error ?? "failed")
    }

    private struct App: Decodable { let id: String; let name: String }

    public static func apps(_ json: Data?) -> [LinkApp] {
        guard let json, let apps = try? JSONDecoder().decode([App].self, from: json) else { return [] }
        return apps.map { AppNames.withOtherNames(LinkApp(id: $0.id, name: $0.name)) }
    }

    public struct Elements: Sendable {
        public var process: Int32
        public var nodes: [LinkNode]
        /// What iOS draws over the app is an alert, and gets every tap.
        public var alert: Bool

        public func windows(app: String) -> [LinkWindow] {
            let used = Set(nodes.map(\.window))
            return [
                LinkWindow(id: Window.app, kind: .app, app: app),
                LinkWindow(id: Window.system, kind: alert ? .dialog : .system, app: "com.apple.springboard"),
                LinkWindow(id: Window.dialog, kind: .dialog, app: app),
                LinkWindow(id: Window.keyboard, kind: .keyboard, app: app),
            ].filter { $0.id == Window.app || used.contains($0.id) }
        }
    }

    /// iOS gives one tree for the app and one for what lies over it. These are the numbers we give the parts.
    enum Window { static let app = 0, system = 1, dialog = 2, keyboard = 3 }

    private struct Reply: Decodable {
        let ok: Bool
        let reason: String?
        let pid: Int32?
        let elements: [Row]?
        let over: [Row]?
    }

    private struct Row: Decodable {
        let parent: Int?
        let type: Int
        let traits: UInt64
        let label: String, value: String, hint: String, id: String
        let enabled: Bool, selected: Bool, focused: Bool
        let frame: [Double]?
    }

    public static func elements(_ json: Data?) throws -> Elements {
        guard let json, let reply = try? JSONDecoder().decode(Reply.self, from: json) else {
            throw LinkFault(.lost, "The phone's answer could not be read")
        }
        guard reply.ok, let pid = reply.pid, let rows = reply.elements else {
            let reason = reply.reason ?? "unknown"
            let kinds: [String: LinkFault.Kind] = ["timeout": .timedOut, "busy": .timedOut, "stopped": .stopped]
            throw LinkFault(kinds[reason] ?? .lost, reason)
        }
        // The first element is the app itself. Its frame turns points into fractions, for the alert as well.
        guard let whole = rows.first?.frame ?? reply.over?.first?.frame, whole.count == 4, whole[2] > 0, whole[3] > 0 else {
            throw LinkFault(.lost, "no-size")
        }
        let page = nodes(rows, whole, window: Window.app, firstRef: 1)
        let over = nodes(reply.over ?? [], whole, window: Window.system, firstRef: 10_001).filter { $0.tappable || !$0.text.isEmpty }
        // An alert has its buttons in the middle. Banners and the Dynamic Island, where our own Live Activity shows, hang
        // at the top and cover only what is right under them. Not checked on a phone.
        let alert = over.contains { $0.kind == .button && $0.box.center.y > 0.2 }
        return Elements(process: pid, nodes: page + over, alert: alert)
    }

    private static func nodes(_ rows: [Row], _ whole: [Double], window: Int, firstRef: Int) -> [LinkNode] {
        var out: [LinkNode] = []
        for (index, row) in rows.enumerated() where index > 0 {
            guard let place = frame(row, rows), place[2] > 0, place[3] > 0 else { continue }
            let kind = kind(row, rows)
            guard kind != nil || !row.label.isEmpty else { continue }
            let box = LinkBox(place[0] / whole[2], place[1] / whole[3], (place[0] + place[2]) / whole[2], (place[1] + place[3]) / whole[3])
            guard box.right > 0, box.bottom > 0, box.left < 1, box.top < 1 else { continue }
            var node = LinkNode(ref: firstRef + index, kind: kind ?? .other, text: row.label, box: box)
            node.parent = row.parent.map { firstRef + $0 } ?? -1
            node.window = window == Window.app ? part(row, rows) : window
            node.id = row.id
            node.enabled = row.enabled && row.traits & Trait.disabled == 0
            node.selected = row.selected || row.traits & Trait.selected != 0
            node.focused = row.focused
            switch node.kind {
            case .input:
                node.secret = row.type == 50
                node.hint = row.hint.isEmpty ? row.label : row.hint
                node.label = row.label == node.hint ? "" : row.label
                node.text = node.secret || row.value == node.hint ? "" : row.value
                node.editable = true
            case .toggle:
                node.checked = ["1": true, "0": false][row.value]
            case .list, .web:
                node.scrollable = true
            default:
                if row.value != row.label { node.state = row.value }
            }
            node.tappable = ![.text, .title, .list, .web, .image, .other].contains(node.kind) || row.traits & (Trait.button | Trait.link) != 0
            node.holdable = node.tappable && node.kind != .input
            out.append(node)
        }
        return out
    }

    /// An alert that the app itself shows, and the keyboard, are branches of the app's own tree.
    private static func part(_ row: Row, _ rows: [Row]) -> Int {
        var next: Row? = row, steps = 0
        while let here = next, steps < 100 {
            if here.type == 7 { return Window.dialog }
            if here.type == 19 { return Window.keyboard }
            next = here.parent.flatMap { rows.indices.contains($0) ? rows[$0] : nil }
            steps += 1
        }
        return Window.app
    }

    /// Elements that another process draws inside a view are placed relative to that view. Web pages are not.
    private static func frame(_ row: Row, _ rows: [Row]) -> [Double]? {
        guard var frame = row.frame, frame.count == 4 else { return nil }
        var above = row.parent, steps = 0, inWeb = row.type == 58
        while let index = above, rows.indices.contains(index), steps < 100 {
            let host = rows[index]
            if host.type == 58 { inWeb = true }
            if host.traits & Trait.remoteHost != 0, !inWeb, let origin = host.frame, origin.count == 4 {
                frame[0] += origin[0]
                frame[1] += origin[1]
                break
            }
            above = host.parent
            steps += 1
        }
        return frame
    }

    private enum Trait {
        static let button: UInt64 = 1, link: UInt64 = 1 << 1, image: UInt64 = 1 << 2, selected: UInt64 = 1 << 3
        static let text: UInt64 = 1 << 6, disabled: UInt64 = 1 << 8, search: UInt64 = 1 << 10, adjustable: UInt64 = 1 << 12
        static let header: UInt64 = 1 << 16, field: UInt64 = 1 << 18, remoteHost: UInt64 = 1 << 34, toggle: UInt64 = 1 << 53
    }

    /// By XCUIElement.ElementType first, by accessibility traits when iOS gave no type. Nil: only a container.
    private static func kind(_ row: Row, _ rows: [Row]) -> LinkNode.Kind? {
        switch row.type {
        case 9, 14, 16, 17, 42, 44:
            // The buttons of a tab bar.
            if let parent = row.parent, rows.indices.contains(parent), rows[parent].type == 22 { return .tab }
            return .button
        case 10: return .radio
        case 12, 40, 41: return .toggle
        case 27, 54, 75: return .item
        case 33: return .slider
        case 43: return .image
        case 45, 49, 50, 52: return .input
        case 48: return row.traits & Trait.header != 0 ? .title : .text
        case 80: return .tab
        case 26, 32, 46: return .list
        case 58: return .web
        case 2, 4, 19, 20, 25: return nil
        default: break
        }
        let has = { (bit: UInt64) in row.traits & bit != 0 }
        if has(Trait.toggle) { return .toggle }
        if has(Trait.field) || has(Trait.search) { return .input }
        if has(Trait.adjustable) { return .slider }
        if has(Trait.button) || has(Trait.link) { return .button }
        if has(Trait.header) { return .title }
        if has(Trait.text) { return .text }
        if has(Trait.image) { return .image }
        return nil
    }

    /// iOS asks before every paste that comes from outside the app. This is the button that allows it.
    public static func allowPaste(_ elements: Elements) -> LinkPoint? {
        let words = ["允许粘贴", "允許貼上", "允許貼上內容", "Allow Paste"]
        return elements.nodes.first { $0.window == Window.system && $0.kind == .button && words.contains($0.text) }?.box.center
    }
}
