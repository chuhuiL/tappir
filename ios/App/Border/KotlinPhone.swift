import Foundation
import PhoneAgentShared
import PhoneKit

/// Puts a `PhoneLink` behind the `PhoneDriver` of the shared core. It only translates; what a move needs on the way
/// to the phone is in `Hand`, where it can be tested without a Mac.
///
/// Kotlin can't cancel a Swift function that is under way. When a task is stopped, the shared core calls `stop()`,
/// and everything here that waits then returns by itself.
final class KotlinPhone: NSObject, PhoneDriver, @unchecked Sendable {
    let platform = Platform.iphone

    private let link: any PhoneLink
    private let hand: Hand
    private let direct: [DirectPages.Page]
    private let lock = NSLock()
    private var listener: (any PhoneListener)?

    /// `pages` are offered to the agent; `show` opens one and says whether iOS did.
    init(link: any PhoneLink, pages: [DirectPages.Page] = [], show: @escaping @Sendable (DirectPages.Action) async -> Bool = { _ in false }) {
        self.link = link
        direct = pages
        hand = Hand(link: link, show: show)
        super.init()
        link.listen { [weak self] in self?.report($0) }
    }

    func look(withPicture: Bool) async throws -> RawScreen {
        // Before looking: what a stop in the middle still lets through belongs to the time before the stop.
        let number = hand.nextLook()
        do {
            let screen = try await link.look(withPicture: withPicture)
            return screen.raw(look: number, atMs: Int64(Date().timeIntervalSince1970 * 1000))
        } catch {
            // The loop only learns that something broke. The owner hears what it was, above all which step of the setup is
            // missing. A phone that is slow to answer or was told to stop is not lost.
            if let fault = error as? LinkFault, [.lost, .notConnected, .notSetUp].contains(fault.kind) { report(.lost(fault.localizedDescription)) }
            throw kotlinError(error)
        }
    }

    func act(approved: Approved) async throws -> Touch {
        guard let move = PhoneMove(approved) else { return .refused }
        switch await hand.carryOut(move, generation: approved.generation, look: approved.screen.raw.look) {
        case .sent: return .sent
        case .missed: return .missed
        case .unsure: return .unsure
        case .refused: return .refused
        }
    }

    func awaitRest(quietMs: Int64, limitMs: Int64) async throws -> KotlinBoolean {
        KotlinBoolean(bool: await hand.awaitRest(quiet: .milliseconds(quietMs), limit: .milliseconds(limitMs)))
    }

    func stop() { hand.stop() }

    func apps() -> [AppInfo] {
        link.apps().map { AppInfo(id: $0.id, name: $0.name, otherNames: AppNames.withOtherNames($0).otherNames) }
    }

    func pages() -> [PageInfo] {
        direct.map { page in
            PageInfo(name: page.name, values: page.values, risk: page.care == .look ? .look : .edit)
        }
    }

    func listen(listener: (any PhoneListener)?) { lock.withLock { self.listener = listener } }

    /// Also called by the app when the phone is about to lock.
    func report(_ event: LinkEvent) {
        let listener = lock.withLock { self.listener }
        switch event {
        case .ownerTouched: listener?.ownerTouched()
        case .phoneLocked: listener?.phoneLocked()
        case .lost(let words): listener?.controlLost(reason: words)
        }
    }
}

extension PhoneMove {
    /// Nil for the moves that never reach a phone, such as a question to the owner.
    init?(_ approved: Approved) {
        let raw = approved.screen.raw
        let target: Target? = approved.element.map { element in
            // The node as the phone reported it, so that the next look can be compared with it.
            guard let node = raw.nodes.first(where: { $0.ref == element.ref }) else {
                return .point(LinkPoint(element.box.center.x, element.box.center.y))
            }
            return .node(LinkNode(node), app: raw.app)
        } ?? approved.point.map { .point(LinkPoint($0.x, $0.y)) }

        switch approved.move {
        case is MoveTap:
            guard let target else { return nil }
            self = .tap(target)
        case is MoveHold:
            guard let target else { return nil }
            self = .hold(target)
        case let move as MoveType:
            self = .type(target, move.text)
        case let move as MoveScroll:
            let direction: ScrollDirection = switch move.direction {
            case .up: .up
            case .left: .left
            case .right: .right
            default: .down
            }
            self = .scroll(direction, in: approved.element.map { LinkBox($0.box) })
        case let move as MoveDrag:
            self = .drag(from: LinkPoint(move.from.x, move.from.y), to: LinkPoint(move.to.x, move.to.y))
        case let move as MoveOpenApp: self = .openApp(move.name)
        case let move as MoveOpenPage: self = .openPage(move.name, move.values)
        case is MoveBack: self = .back
        case is MoveHome: self = .home
        case is MoveEnter: self = .enter
        case let move as MoveWait: self = .wait(milliseconds: Int(clamping: move.ms))
        default: return nil
        }
    }
}

extension LinkBox {
    init(_ box: Box) { self.init(box.left, box.top, box.right, box.bottom) }
}

extension LinkNode {
    init(_ node: RawNode) {
        self.init(ref: Int(node.ref), kind: Kind(rawValue: node.kind.name.lowercased()) ?? .other, text: node.text, box: LinkBox(node.box))
        window = Int(node.window)
        label = node.description_
        hint = node.hint
        id = node.viewId
    }

    fileprivate var raw: RawNode {
        RawNode(ref: Int32(ref), parent: Int32(parent), window: Int32(window), kind: kind.kotlin, text: text, description: label, hint: hint,
                state: state, viewId: id, box: Box(left: box.left, top: box.top, right: box.right, bottom: box.bottom),
                tappable: tappable, holdable: holdable, editable: editable, scrollable: scrollable,
                checked: checked.map { KotlinBoolean(bool: $0) }, selected: selected, focused: focused, enabled: enabled,
                secret: secret, visible: true)
    }
}

extension LinkNode.Kind {
    fileprivate var kotlin: NodeKind {
        switch self {
        case .button: .button
        case .item: .item
        case .toggle: .toggle
        case .radio: .radio
        case .input: .input
        case .tab: .tab
        case .slider: .slider
        case .image: .image
        case .title: .title
        case .text: .text
        case .list: .list
        case .web: .web
        case .other: .other
        }
    }
}

extension LinkScreen {
    fileprivate func raw(look: Int64, atMs: Int64) -> RawScreen {
        RawScreen(look: look, takenAtMs: atMs, app: app, appName: appName, page: page,
                  windows: windows.map { window in
                      let kind: WindowKind = switch window.kind {
                      case .app: .app
                      case .dialog: .dialog
                      case .keyboard: .keyboard
                      case .system: .system
                      case .ours: .ours
                      }
                      return RawWindow(id: Int32(window.id), kind: kind, app: window.app, title: window.title)
                  },
                  nodes: nodes.map(\.raw),
                  picture: picture.map { Picture(jpeg: kotlinBytes($0.jpeg), width: Int32($0.width), height: Int32($0.height)) },
                  locked: locked)
    }
}
