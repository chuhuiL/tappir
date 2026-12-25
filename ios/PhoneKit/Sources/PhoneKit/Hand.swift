import Foundation
import Synchronization

/// What a move is aimed at.
public enum Target: Hashable, Sendable {
    /// A node of an earlier look, and the app it was in. It is looked for again before the finger goes down.
    case node(LinkNode, app: String)
    case point(LinkPoint)
}

public enum ScrollDirection: Sendable { case down, up, left, right }

/// The moves of the shared core that reach the phone.
public enum PhoneMove: Hashable, Sendable {
    case tap(Target)
    case hold(Target)
    /// Without a target the text goes to the field that has the keyboard.
    case type(Target?, String)
    case scroll(ScrollDirection, in: LinkBox?)
    case drag(from: LinkPoint, to: LinkPoint)
    case openApp(String)
    case openPage(String, [String: String])
    case back, home, enter
    case wait(milliseconds: Int)
}

/// The same four answers as Touch in the shared core.
public enum TouchOutcome: Sendable { case sent, missed, unsure, refused }

/// Turns one approved move into finger and keyboard inputs. It holds the rules that every link needs: the target must
/// still be there, a stop drops everything that was approved before it, and nothing is ever sent twice.
public final class Hand: Sendable {
    private struct Gate {
        var newest: Int64 = .min, lowest: Int64 = .min
        var looks: Int64 = 0, looksAtStop: Int64 = 0
        var stops = 0
    }

    private let link: any PhoneLink
    private let show: @Sendable (DirectPages.Action) async -> Bool
    private let gate = Mutex(Gate())

    /// `show` opens a page directly and says whether the phone did.
    public init(link: any PhoneLink, show: @escaping @Sendable (DirectPages.Action) async -> Bool = { _ in false }) {
        self.link = link
        self.show = show
    }

    /// Everything approved so far is void. Safe from any thread.
    public func stop() {
        gate.withLock { gate in
            if gate.newest != .min { gate.lowest = max(gate.lowest, gate.newest + 1) }
            gate.looksAtStop = gate.looks
            gate.stops += 1
        }
        link.stop()
    }

    /// Looks are counted here, so that a stop knows which ones came before it.
    public func nextLook() -> Int64 { gate.withLock { $0.looks += 1; return $0.looks } }

    /// `generation` grows with every stop, and a move from before the last stop is refused. The first move of a task
    /// brings a generation that was never seen before, also when a stop has overtaken it. That is what `look` is for:
    /// the number of the look on which the move was chosen.
    public func carryOut(_ move: PhoneMove, generation: Int64, look: Int64? = nil) async -> TouchOutcome {
        let allowed = gate.withLock { gate in
            guard generation >= gate.lowest, look.map({ $0 > gate.looksAtStop }) ?? true else { return false }
            if generation > gate.newest { link.resume() }
            gate.newest = max(gate.newest, generation)
            return true
        }
        guard allowed else { return .refused }
        return await run(move, generation)
    }

    private func current(_ generation: Int64) -> Bool { gate.withLock { generation >= $0.lowest } }

    private func run(_ move: PhoneMove, _ generation: Int64) async -> TouchOutcome {
        switch move {
        case .tap(let target):
            guard let point = await locate(target) else { return .missed }
            return await send(.tap(point), generation)
        case .hold(let target):
            guard let point = await locate(target) else { return .missed }
            return await send(.hold(point, milliseconds: 800), generation)
        case .type(let target, let text):
            return await type(text, into: target, generation)
        case .scroll(let direction, let box):
            let (from, to) = Self.stroke(direction, in: box)
            return await send(.drag(from: from, to: to, milliseconds: 350), generation)
        case .drag(let from, let to):
            return await send(.drag(from: from, to: to, milliseconds: 500), generation)
        case .openApp(let name):
            guard let app = AppNames.find(name, in: link.apps()) else { return .refused }
            return await send(.open(appID: app.id), generation)
        case .openPage(let name, let values):
            guard let action = DirectPages.action(name, values), current(generation) else { return .refused }
            return await show(action) ? .sent : .refused
        case .back:
            return await back(generation)
        case .home:
            return await send(.home, generation)
        case .enter:
            return await send(.enter, generation)
        case .wait(let milliseconds):
            let end = ContinuousClock.now + .milliseconds(min(max(milliseconds, 0), 10_000))
            while ContinuousClock.now < end, current(generation) {
                try? await Task.sleep(for: min(.milliseconds(100), end - .now))
            }
            return .sent
        }
    }

    private func send(_ input: LinkInput, _ generation: Int64) async -> TouchOutcome {
        guard input.objection == nil, current(generation) else { return .refused }
        switch await link.send(input) {
        case .accepted: return .sent
        case .refused: return .refused
        case .uncertain: return .unsure
        }
    }

    private func type(_ text: String, into target: Target?, _ generation: Int64) async -> TouchOutcome {
        if let target {
            guard let point = await locate(target) else { return .missed }
            let tapped = await send(.tap(point), generation)
            guard tapped == .sent else { return tapped }
            // Without this pause a web field loses the first letter.
            try? await Task.sleep(for: .milliseconds(200))
        }
        return await send(.type(text, replacing: true), generation)
    }

    /// The iPhone has no back key. The arrow at the top left does the same in most apps, a swipe from the left edge
    /// in most others.
    private func back(_ generation: Int64) async -> TouchOutcome {
        if let screen = try? await link.look(withPicture: false), let arrow = Self.backButton(screen.nodes) {
            return await send(.tap(arrow.box.center), generation)
        }
        return await send(.drag(from: LinkPoint(0.002, 0.5), to: LinkPoint(0.75, 0.5), milliseconds: 300), generation)
    }

    static func backButton(_ nodes: [LinkNode]) -> LinkNode? {
        let words = ["返回", "上一步", "back"]
        return nodes.first {
            $0.kind == .button && $0.enabled && $0.box.top < 0.15 && $0.box.left < 0.1 && $0.box.right < 0.5
                && ($0.id.lowercased().contains("back") || words.contains($0.text.lowercased()))
        }
    }

    private func locate(_ target: Target) async -> LinkPoint? {
        switch target {
        case .point(let point): return point
        case .node(let node, let app):
            guard let screen = try? await link.look(withPicture: false), screen.app == app else { return nil }
            return Self.find(node, on: screen)
        }
    }

    /// The same thing at the same place, or nil. A thing that has moved is a miss: the page changed, so whoever chose
    /// it has to look again.
    static func find(_ old: LinkNode, on screen: LinkScreen) -> LinkPoint? {
        let place = old.box.center
        let same = screen.nodes.first {
            $0.kind == old.kind && $0.id == old.id && $0.enabled && $0.box.contains(place)
                // What stands in a field may change while it stays the same field.
                && ($0.kind == .input ? $0.hint == old.hint && $0.label == old.label : $0.text == old.text)
        }
        guard let same else { return nil }
        let left = max(same.box.left, 0), right = min(same.box.right, 1)
        let top = max(same.box.top, 0), bottom = min(same.box.bottom, 1)
        let point = LinkPoint((left + right) / 2, (top + bottom) / 2)
        guard point.isOnScreen else { return nil }
        // A dialog that opened on top gets every tap, also those beside it.
        let others = screen.windows.filter { $0.kind != .app && $0.id != same.window }
        if others.contains(where: { $0.kind == .dialog }) { return nil }
        let above = Set(others.map(\.id))
        let covered = screen.nodes.contains { above.contains($0.window) && $0.box.contains(point) }
        return covered ? nil : point
    }

    /// Scrolling down moves the finger up. The stroke stays clear of the edges, where iOS takes it for a gesture of
    /// its own, and it is never so short that iOS takes it for a tap.
    static func stroke(_ direction: ScrollDirection, in box: LinkBox?) -> (LinkPoint, LinkPoint) {
        let area = box ?? LinkBox(0, 0.1, 1, 0.9)
        func inside(_ value: Double) -> Double { min(max(value, 0.08), 0.92) }
        let x = inside(area.center.x), y = inside(area.center.y)
        func span(_ start: Double, _ length: Double) -> (Double, Double) {
            let from = inside(start + length * 0.78), to = inside(start + length * 0.22), shortest = 0.1
            guard from - to < shortest else { return (from, to) }
            let far = min(max((from + to - shortest) / 2, 0.08), 0.92 - shortest)
            return (far + shortest, far)
        }
        let (low, high) = span(area.top, area.height), (near, far) = span(area.left, area.width)
        switch direction {
        case .down: return (LinkPoint(x, low), LinkPoint(x, high))
        case .up: return (LinkPoint(x, high), LinkPoint(x, low))
        case .right: return (LinkPoint(near, y), LinkPoint(far, y))
        case .left: return (LinkPoint(far, y), LinkPoint(near, y))
        }
    }

    /// Waits until the screen has not changed for `quiet`, at most `limit`. False when it never came to rest, when it
    /// was stopped, or when the phone can't be seen.
    public func awaitRest(quiet: Duration, limit: Duration, every pause: Duration = .milliseconds(80)) async -> Bool {
        let began = ContinuousClock.now
        let stops = gate.withLock { $0.stops }
        var last: UInt64?, since = began
        while true {
            let stamp = try? await link.stamp()
            let now = ContinuousClock.now
            if stamp == nil || stamp != last { last = stamp; since = now }
            if stamp != nil, now - since >= quiet { return true }
            if now - began >= limit || gate.withLock({ $0.stops }) != stops || Task.isCancelled { return false }
            try? await Task.sleep(for: pause)
        }
    }
}
