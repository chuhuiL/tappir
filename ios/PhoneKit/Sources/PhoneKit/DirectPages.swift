import Foundation

/// Pages that open in one step, already filled in. The owner presses send, call or save. The names and the values
/// are those of the shared core. iOS allows this only while our app is in front.
public enum DirectPages {
    public enum Care: Sendable { case look, edit }

    public struct Page: Sendable {
        public let name: String, values: [String], care: Care
    }

    /// What the app has to do to show a page.
    public enum Action: Hashable, Sendable {
        case open(URL)
        case copy(String)
        case event(Event)
    }

    public struct Event: Hashable, Sendable {
        public var title = "", place = "", note = ""
        public var start: DateComponents?, end: DateComponents?
        /// The start has no time of day.
        public var allDay: Bool { start != nil && start?.hour == nil }
    }

    public static let all = [
        Page(name: "日历/新建", values: ["title", "start", "end", "place", "note"], care: .edit),
        Page(name: "电话/拨号", values: ["number"], care: .edit),
        Page(name: "信息/写短信", values: ["number", "text"], care: .edit),
        Page(name: "剪贴板/复制", values: ["text"], care: .edit),
        Page(name: "地图/搜索", values: ["query"], care: .look),
        Page(name: "浏览器/打开", values: ["url"], care: .look),
    ]

    /// Nil for a page that isn't in the list, and for a value that is missing or makes no sense. A page that opens
    /// half filled would only look right.
    public static func action(_ name: String, _ values: [String: String]) -> Action? {
        func value(_ key: String) -> String { (values[key] ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        switch name {
        case "日历/新建":
            var event = Event(title: value("title"), place: value("place"), note: value("note"))
            if !value("start").isEmpty {
                guard let start = moment(value("start")) else { return nil }
                event.start = start
            }
            if !value("end").isEmpty {
                guard let end = moment(value("end")), event.start != nil else { return nil }
                event.end = end
            }
            return event.title.isEmpty && event.start == nil ? nil : .event(event)
        case "电话/拨号":
            return phoneNumber(value("number")).flatMap { URL(string: "tel:" + $0) }.map(Action.open)
        case "信息/写短信":
            guard let number = value("number").isEmpty ? "" : phoneNumber(value("number")) else { return nil }
            // iOS wants "&body=" straight after the number, without a question mark.
            return URL(string: "sms:\(number)&body=\(escaped(value("text")))").map(Action.open)
        case "剪贴板/复制":
            return value("text").isEmpty ? nil : .copy(values["text"] ?? "")
        case "地图/搜索":
            return value("query").isEmpty ? nil : URL(string: "https://maps.apple.com/?q=" + escaped(value("query"))).map(Action.open)
        case "浏览器/打开":
            // Any other scheme could run something in another app.
            let text = value("url")
            guard let url = URL(string: text.contains("://") ? text : "https://" + text),
                  ["http", "https"].contains(url.scheme?.lowercased()), url.host?.contains(".") == true,
                  url.user == nil, url.password == nil else { return nil }
            return .open(url)
        default:
            return nil
        }
    }

    /// Digits only, with an optional plus. Codes such as *#06# are refused.
    static func phoneNumber(_ text: String) -> String? {
        let kept = text.filter { !" -()（）\u{00a0}".contains($0) }
        let digits = kept.hasPrefix("+") ? kept.dropFirst() : kept[...]
        guard (3...15).contains(digits.count), digits.allSatisfy({ ("0"..."9").contains($0) }) else { return nil }
        return kept
    }

    /// "2026-12-31T19:30", "2026-12-31 19:30" or "2026-12-31", in the time of the phone.
    static func moment(_ text: String) -> DateComponents? {
        let parts = text.split(whereSeparator: { "-T :".contains($0) }).map { Int($0) }
        guard [3, 5, 6].contains(parts.count), !parts.contains(nil) else { return nil }
        let n = parts.compactMap { $0 }
        var date = DateComponents(year: n[0], month: n[1], day: n[2])
        if n.count > 3 { date.hour = n[3]; date.minute = n[4] }
        // The 30th of February would silently become the 2nd of March.
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        date.calendar = calendar
        guard date.isValidDate, (2000...2100).contains(n[0]) else { return nil }
        date.calendar = nil
        return date
    }

    static func escaped(_ text: String) -> String {
        // "alphanumerics" would let Chinese through; it needs escaping as well.
        let allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~")
        return text.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
    }
}
