import Foundation

/// Pages that iOS opens from an address, already filled in. The owner presses send, call or save.
/// iOS allows this only while our app is in front.
public enum DirectPages {
    public enum Care: Sendable { case look, edit, reachOut }

    public struct Page: Sendable {
        public let name: String, values: [String], care: Care
    }

    public static let all = [
        Page(name: "电话/拨号", values: ["号码"], care: .reachOut),
        Page(name: "短信/新建", values: ["号码", "内容"], care: .edit),
        Page(name: "邮件/新建", values: ["收件人", "主题", "内容"], care: .edit),
        Page(name: "地图/搜索", values: ["地点"], care: .look),
        Page(name: "网页/打开", values: ["网址"], care: .look),
    ]

    /// Nil for a page that isn't in the list, a missing value or one that doesn't fit. A web address must be http or
    /// https: any other scheme could run something in another app.
    public static func url(_ name: String, _ values: [String: String]) -> URL? {
        func value(_ key: String) -> String { (values[key] ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        switch name {
        case "电话/拨号":
            return phoneNumber(value("号码")).flatMap { URL(string: "tel:" + $0) }
        case "短信/新建":
            // iOS wants "&body=" straight after the number, without a question mark.
            guard let number = value("号码").isEmpty ? "" : phoneNumber(value("号码")) else { return nil }
            return URL(string: "sms:\(number)&body=\(escaped(value("内容")))")
        case "邮件/新建":
            let to = value("收件人")
            guard to.isEmpty || to.contains("@") else { return nil }
            return URL(string: "mailto:\(escaped(to))?subject=\(escaped(value("主题")))&body=\(escaped(value("内容")))")
        case "地图/搜索":
            return value("地点").isEmpty ? nil : URL(string: "https://maps.apple.com/?q=" + escaped(value("地点")))
        case "网页/打开":
            let text = value("网址")
            guard let url = URL(string: text.contains("://") ? text : "https://" + text),
                  ["http", "https"].contains(url.scheme?.lowercased()), url.host?.contains(".") == true,
                  url.user == nil, url.password == nil else { return nil }
            return url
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

    static func escaped(_ text: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~@")
        // CharacterSet counts Chinese as letters; they need escaping as well.
        allowed.formIntersection(CharacterSet(charactersIn: UnicodeScalar(0)..<UnicodeScalar(128)))
        return text.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
    }
}
