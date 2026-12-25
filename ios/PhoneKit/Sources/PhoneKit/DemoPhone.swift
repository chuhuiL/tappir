import Foundation

/// The practice phone: four small apps drawn by our own app. The whole loop runs on it without touching anything
/// real, in the iOS Simulator, in tests on Linux and on a phone before it is paired.
///
/// It is a plain value. `DemoLink` guards it and gives it time.
public struct DemoPhone: Sendable {
    public enum Language: Sendable { case zh, en }
    public enum App: String, CaseIterable, Sendable { case settings, notes, messages, clock }

    /// A page is a stack: the first one is the app's own start page.
    enum Page: Hashable, Sendable { case start, display, about, note(Int?), message }
    enum Field: Hashable, Sendable { case note, recipient, body }

    enum Act: Hashable, Sendable {
        case launch(App), go(Page), back
        case flip(String)
        case focus(Field)
        case saveNote, askToSend, send, closeDialog
    }

    public struct Alarm: Hashable, Sendable { public var time: String, on: Bool }
    public struct Sent: Hashable, Sendable { public var to: String, text: String }

    /// What tests look at in the end.
    public private(set) var switches: [String: Bool] = ["dark": false, "bluetooth": true, "airplane": false]
    public private(set) var notes: [String]
    public private(set) var alarms = [Alarm(time: "06:45", on: false), Alarm(time: "07:30", on: true), Alarm(time: "22:00", on: true)]
    public private(set) var sent: [Sent] = []
    public private(set) var app: App?

    private var pages: [Page] = [.start]
    private var fields: [Field: String] = [:]
    private var focus: Field?
    private var firstRow = 0
    private var dialog = false
    private let language: Language

    public init(language: Language = .zh) {
        self.language = language
        notes = language == .zh ? ["周末买菜", "体检报告在抽屉里"] : ["Groceries for the weekend", "Test results are in the drawer"]
    }

    private func t(_ zh: String, _ en: String) -> String { language == .zh ? zh : en }

    private static func names(of app: App) -> (zh: String, en: String) {
        switch app {
        case .settings: ("设置", "Settings")
        case .notes: ("备忘录", "Notes")
        case .messages: ("信息", "Messages")
        case .clock: ("时钟", "Clock")
        }
    }

    private func name(of app: App) -> String { t(Self.names(of: app).zh, Self.names(of: app).en) }
    static func id(of app: App) -> String { "demo." + app.rawValue }

    /// Both languages, so that "open Settings" works on a Chinese phone.
    public var apps: [LinkApp] {
        App.allCases.map { app in
            let both = Self.names(of: app)
            return LinkApp(id: Self.id(of: app), name: name(of: app), otherNames: [t(both.en, both.zh)])
        }
    }

    public var appID: String { app.map(Self.id) ?? "demo.home" }
    public var appName: String { app.map(name) ?? t("主屏幕", "Home Screen") }

    // MARK: What is on the screen

    private struct Row {
        var kind: LinkNode.Kind, text: String
        var id = "", hint = "", checked: Bool?, act: Act?
        var focused = false
    }

    struct Placed { var node: LinkNode; var act: Act? }

    static let rowHeight = 0.075, listTop = 0.14, listBottom = 0.94, keyboardTop = 0.62
    private var rowsThatFit: Int { Int(((focus == nil ? Self.listBottom : Self.keyboardTop) - Self.listTop) / Self.rowHeight + 0.001) }

    public var title: String {
        guard let app else { return "" }
        switch pages.last ?? .start {
        case .start: return name(of: app)
        case .display: return t("显示与亮度", "Display & Brightness")
        case .about: return t("关于本机", "About")
        case .note(let index): return index == nil ? t("新备忘录", "New Note") : t("备忘录", "Note")
        case .message: return t("新信息", "New Message")
        }
    }

    private var rows: [Row] {
        guard let app else {
            return App.allCases.map { Row(kind: .button, text: name(of: $0), id: "icon." + $0.rawValue, act: .launch($0)) }
        }
        switch (app, pages.last ?? .start) {
        case (.settings, .display):
            return [flip("dark", t("深色模式", "Dark Mode")), Row(kind: .text, text: t("文字大小：标准", "Text Size: Standard"))]
        case (.settings, .about):
            return [Row(kind: .text, text: t("名称：练习手机", "Name: Practice phone")), Row(kind: .text, text: t("版本：1.0", "Version: 1.0"))]
        case (.settings, _):
            let more = language == .zh
                ? ["通知", "声音与触感", "专注模式", "屏幕使用时间", "通用", "控制中心", "主屏幕", "壁纸", "搜索", "电池"]
                : ["Notifications", "Sounds & Haptics", "Focus", "Screen Time", "General", "Control Center", "Home Screen", "Wallpaper", "Search", "Battery"]
            return [flip("airplane", t("飞行模式", "Airplane Mode")), flip("bluetooth", t("蓝牙", "Bluetooth"))]
                + more.map { Row(kind: .item, text: $0) }
                + [Row(kind: .item, text: t("显示与亮度", "Display & Brightness"), act: .go(.display)),
                   Row(kind: .item, text: t("关于本机", "About"), act: .go(.about))]
        case (.notes, .note(let index)):
            return [input(.note, hint: t("写点什么", "Write something")),
                    Row(kind: .button, text: index == nil ? t("保存", "Save") : t("完成", "Done"), id: "save", act: .saveNote)]
        case (.notes, _):
            return [Row(kind: .button, text: t("新建备忘录", "New Note"), id: "new", act: .go(.note(nil)))]
                + notes.enumerated().map { Row(kind: .item, text: $1, act: .go(.note($0))) }
        case (.messages, .message):
            return [input(.recipient, hint: t("收件人", "To")), input(.body, hint: t("短信", "Text Message")),
                    Row(kind: .button, text: t("发送", "Send"), id: "send", act: .askToSend)]
        case (.messages, _):
            return [Row(kind: .button, text: t("写新信息", "New Message"), id: "new", act: .go(.message))]
                + sent.map { Row(kind: .item, text: "\($0.to): \($0.text)") }
        case (.clock, _):
            return alarms.map { Row(kind: .toggle, text: t("闹钟 ", "Alarm ") + $0.time, id: "alarm." + $0.time, checked: $0.on, act: .flip($0.time)) }
        }
    }

    private func flip(_ key: String, _ text: String) -> Row {
        Row(kind: .toggle, text: text, id: "switch." + key, checked: switches[key], act: .flip(key))
    }

    private func input(_ field: Field, hint: String) -> Row {
        Row(kind: .input, text: fields[field] ?? "", id: "field.\(field)", hint: hint, act: .focus(field), focused: focus == field)
    }

    var placed: [Placed] {
        var out: [Placed] = []
        func add(_ row: Row, _ box: LinkBox, window: Int = 0) {
            var node = LinkNode(ref: out.count + 1, kind: row.kind, text: row.text, box: box)
            node.window = window
            node.id = row.id
            node.hint = row.hint
            node.checked = row.checked
            node.editable = row.kind == .input
            node.tappable = row.act != nil
            node.focused = row.focused
            out.append(Placed(node: node, act: row.act))
        }
        if pages.count > 1 { add(Row(kind: .button, text: t("返回", "Back"), id: "back", act: .back), LinkBox(0.02, 0.06, 0.22, 0.12)) }
        if app != nil { add(Row(kind: .title, text: title), LinkBox(0.25, 0.06, 0.85, 0.12)) }
        let all = rows
        let shown = all.indices.dropFirst(firstRow).prefix(rowsThatFit)
        if all.count > rowsThatFit {
            var list = LinkNode(ref: 1000, kind: .list, text: "", box: LinkBox(0, Self.listTop, 1, Self.listBottom))
            list.scrollable = true
            out.append(Placed(node: list, act: nil))
        }
        for (place, index) in shown.enumerated() {
            let top = Self.listTop + Double(place) * Self.rowHeight
            add(all[index], LinkBox(0.04, top, 0.96, top + Self.rowHeight - 0.01))
        }
        if dialog {
            add(Row(kind: .title, text: t("发送这条信息？", "Send this message?")), LinkBox(0.15, 0.36, 0.85, 0.44), window: 1)
            add(Row(kind: .button, text: t("取消", "Cancel"), id: "cancel", act: .closeDialog), LinkBox(0.15, 0.48, 0.49, 0.56), window: 1)
            add(Row(kind: .button, text: t("发送", "Send"), id: "confirm", act: .send), LinkBox(0.51, 0.48, 0.85, 0.56), window: 1)
        }
        return out
    }

    public var screen: LinkScreen {
        var windows = [LinkWindow(id: 0, kind: .app, app: appID, title: title)]
        if dialog { windows.append(LinkWindow(id: 1, kind: .dialog, app: appID)) }
        if focus != nil { windows.append(LinkWindow(id: 2, kind: .keyboard, app: "demo.keyboard")) }
        return LinkScreen(app: appID, appName: appName, page: title, windows: windows, nodes: placed.map(\.node))
    }

    // MARK: What happens to it

    public mutating func open(_ next: App?) {
        app = next
        turn(to: [.start])
    }

    private mutating func turn(to stack: [Page]) {
        pages = stack
        firstRow = 0
        focus = nil
        dialog = false
        fields = [:]
        if case .note(let index?) = stack.last, notes.indices.contains(index) { fields[.note] = notes[index] }
    }

    public mutating func tap(_ point: LinkPoint) {
        if focus != nil, point.y >= Self.keyboardTop { return }   // a key
        let hit = placed.last { $0.act != nil && $0.node.box.contains(point) && (!dialog || $0.node.window == 1) }
        guard let act = hit?.act else { return }
        switch act {
        case .launch(let app): open(app)
        case .go(let page): turn(to: pages + [page])
        case .back: goBack()
        case .flip(let key):
            if let on = switches[key] { switches[key] = !on }
            if let index = alarms.firstIndex(where: { $0.time == key }) { alarms[index].on.toggle() }
        case .focus(let field): focus = field
        case .saveNote:
            let text = fields[.note, default: ""].trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty, case .note(let index) = pages.last else { return }
            if let index { notes[index] = text } else { notes.insert(text, at: 0) }
            goBack()
        case .askToSend:
            guard !fields[.recipient, default: ""].isEmpty, !fields[.body, default: ""].isEmpty else { return }
            focus = nil
            dialog = true
        case .closeDialog: dialog = false
        case .send:
            sent.insert(Sent(to: fields[.recipient, default: ""], text: fields[.body, default: ""]), at: 0)
            goBack()
        }
    }

    private mutating func goBack() {
        if pages.count > 1 { turn(to: pages.dropLast()) } else { open(nil) }
    }

    public mutating func drag(from: LinkPoint, to: LinkPoint) {
        guard !dialog else { return }
        if from.x < 0.03, to.x - from.x > 0.3 { return app == nil ? () : goBack() }
        let moved = Int(((from.y - to.y) / Self.rowHeight).rounded())
        firstRow = max(0, min(firstRow + moved, max(0, rows.count - rowsThatFit)))
    }

    /// False when no field has the keyboard.
    public mutating func type(_ text: String, replacing: Bool) -> Bool {
        guard let focus else { return false }
        fields[focus] = (replacing ? "" : fields[focus, default: ""]) + text
        return true
    }

    public mutating func enter() { focus = nil }
}
