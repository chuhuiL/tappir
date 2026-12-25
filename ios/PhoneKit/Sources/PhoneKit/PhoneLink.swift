import Foundation

/// Fractions of the whole display, from the top left corner.
public struct LinkPoint: Hashable, Sendable {
    public var x: Double, y: Double
    public init(_ x: Double, _ y: Double) { self.x = x; self.y = y }
    /// False for NaN as well.
    public var isOnScreen: Bool { (0..<1).contains(x) && (0..<1).contains(y) }
}

public struct LinkBox: Hashable, Sendable {
    public var left: Double, top: Double, right: Double, bottom: Double
    public init(_ left: Double, _ top: Double, _ right: Double, _ bottom: Double) {
        self.left = left; self.top = top; self.right = right; self.bottom = bottom
    }
    public var center: LinkPoint { LinkPoint((left + right) / 2, (top + bottom) / 2) }
    public var height: Double { bottom - top }
    public var width: Double { right - left }
    public func contains(_ p: LinkPoint) -> Bool { p.x >= left && p.x <= right && p.y >= top && p.y <= bottom }
}

/// The few things a finger and a keyboard can do. Everything else is built from these.
public enum LinkInput: Hashable, Sendable {
    case tap(LinkPoint)
    case hold(LinkPoint, milliseconds: Int)
    case drag(from: LinkPoint, to: LinkPoint, milliseconds: Int)
    /// Into the field that has the keyboard: all of the text or none of it. `replacing` clears the field first.
    case type(String, replacing: Bool)
    case enter
    case home
    /// Only an identifier that `apps()` returned.
    case open(appID: String)
}

/// What is known after an input. "Accepted" means the phone took it, never that the app did what was meant.
public enum LinkResult: Hashable, Sendable {
    case accepted
    /// Nothing reached the phone. Another input is safe.
    case refused(String)
    /// It may have reached the phone. Look first; the same input is never sent again by itself.
    case uncertain(String)
}

/// The same fields as RawNode in the shared core.
public struct LinkNode: Hashable, Sendable {
    public enum Kind: String, Sendable, CaseIterable {
        case button, item, toggle, radio, input, tab, slider, image, title, text, list, web, other
    }
    /// Valid for one look only.
    public var ref: Int
    public var parent = -1
    public var window = 0
    public var kind: Kind
    public var text: String
    /// What an input is called, when its grey text says something else.
    public var label = ""
    public var hint = ""
    public var state = ""
    public var id = ""
    public var box: LinkBox
    public var tappable = false
    public var holdable = false
    public var editable = false
    public var scrollable = false
    public var checked: Bool?
    public var selected = false
    public var focused = false
    public var enabled = true
    /// A password field. Its text is always empty.
    public var secret = false

    public init(ref: Int, kind: Kind, text: String, box: LinkBox) {
        self.ref = ref; self.kind = kind; self.text = text; self.box = box
    }
}

public struct LinkWindow: Hashable, Sendable {
    public enum Kind: String, Sendable { case app, dialog, keyboard, system, ours }
    public var id: Int, kind: Kind, app: String, title: String
    public init(id: Int, kind: Kind, app: String, title: String = "") {
        self.id = id; self.kind = kind; self.app = app; self.title = title
    }
}

public struct LinkPicture: Sendable {
    public var jpeg: Data, width: Int, height: Int
    public init(jpeg: Data, width: Int, height: Int) { self.jpeg = jpeg; self.width = width; self.height = height }
}

/// Nodes and picture of the same moment.
public struct LinkScreen: Sendable {
    public var app: String, appName: String, page: String
    public var windows: [LinkWindow]
    public var nodes: [LinkNode]
    public var picture: LinkPicture?
    public var locked: Bool
    public init(app: String, appName: String, page: String = "", windows: [LinkWindow] = [], nodes: [LinkNode] = [],
                picture: LinkPicture? = nil, locked: Bool = false) {
        self.app = app; self.appName = appName; self.page = page; self.windows = windows
        self.nodes = nodes; self.picture = picture; self.locked = locked
    }
}

public struct LinkApp: Hashable, Sendable {
    public var id: String, name: String, otherNames: [String]
    public init(id: String, name: String, otherNames: [String] = []) {
        self.id = id; self.name = name; self.otherNames = otherNames
    }
}

/// Why the phone can't be reached.
public struct LinkFault: Error, Hashable, Sendable, LocalizedError {
    public enum Kind: String, Sendable, CaseIterable { case notConnected, notSetUp, lost, timedOut, stopped }
    public var kind: Kind
    /// For the log. Only with `notSetUp` it is a sentence for the owner: it says which step is missing.
    public var detail: String
    public init(_ kind: Kind, _ detail: String) { self.kind = kind; self.detail = detail }

    public func words(chinese: Bool) -> String {
        switch kind {
        case .notSetUp: detail
        case .notConnected: chinese ? "还没有连上手机。" : "The phone is not connected."
        case .lost: chinese ? "和手机的连接断了。" : "The connection to the phone was lost."
        case .timedOut: chinese ? "手机没有及时回应。" : "The phone did not answer in time."
        case .stopped: chinese ? "已经停止。" : "It was stopped."
        }
    }
    public var errorDescription: String? { words(chinese: Locale.preferredLanguages.first?.hasPrefix("zh") == true) }
}

public enum LinkEvent: Hashable, Sendable {
    case ownerTouched
    case phoneLocked
    case lost(String)
}

/// One way to see and touch a phone. `DemoLink` drives the practice phone inside the app, `DeviceLink` the real
/// one. `KotlinPhone` puts either behind the `PhoneDriver` of the shared core.
public protocol PhoneLink: AnyObject, Sendable {
    /// Opens the link to a phone that is already set up. Sends no input. Safe to call again.
    func connect() async throws

    func look(withPicture: Bool) async throws -> LinkScreen

    /// One input at a time, in the order asked.
    func send(_ input: LinkInput) async -> LinkResult

    /// A number that changes when the screen changes. Cheaper than `look`; used to wait until a page has settled.
    func stamp() async throws -> UInt64

    /// Empty before `connect`.
    func apps() -> [LinkApp]

    /// From any thread and at once: lifts the finger and refuses every input until `resume`. Looking still works.
    func stop()
    func resume()

    func listen(_ listener: (@Sendable (LinkEvent) -> Void)?)

    func close() async
}

extension LinkInput {
    /// The checks all links share, so that the practice phone refuses exactly what a real one would.
    /// Nil when the input is fine.
    public var objection: String? {
        switch self {
        case .tap(let p):
            return p.isOnScreen ? nil : "outside the screen"
        case .hold(let p, let ms):
            return !p.isOnScreen ? "outside the screen" : (300...5000).contains(ms) ? nil : "bad duration"
        case .drag(let a, let b, let ms):
            return !(a.isOnScreen && b.isOnScreen) ? "outside the screen" : (50...5000).contains(ms) ? nil : "bad duration"
        case .type(let text, let replacing):
            if text.contains("\0") { return "a character that can't be typed" }
            return text.isEmpty && !replacing ? "nothing to type" : nil
        case .open(let id):
            return id.isEmpty || id.utf8.count > 255 ? "no such app" : nil
        case .enter, .home:
            return nil
        }
    }
}
