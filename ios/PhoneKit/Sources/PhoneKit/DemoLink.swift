import Foundation
import Synchronization

/// The practice phone behind the same protocol as a real one. It answers as slowly as a phone, and `trouble` lets a
/// test make it fail in the ways a phone fails.
public final class DemoLink: PhoneLink {
    private struct State {
        var phone: DemoPhone
        var changes: UInt64 = 0
        var changedAt = ContinuousClock.now
        var stopped = false
        var connected = false
        var listener: (@Sendable (LinkEvent) -> Void)?
        var inputs: [LinkInput] = []
        var trouble: [LinkResult] = []
        var fault: LinkFault?
    }

    private let state: Mutex<State>
    private let paint: @Sendable (LinkScreen) async -> LinkPicture?
    /// How long a new page keeps moving after a tap.
    private let motion: Duration

    /// `paint` draws a screen for models that look at pictures. Without it there are none.
    public init(phone: DemoPhone, motion: Duration = .milliseconds(250),
                paint: @escaping @Sendable (LinkScreen) async -> LinkPicture? = { _ in nil }) {
        state = Mutex(State(phone: phone))
        self.motion = motion
        self.paint = paint
    }

    public var phone: DemoPhone { state.withLock { $0.phone } }
    /// Everything that was carried out, in order.
    public var inputs: [LinkInput] { state.withLock { $0.inputs } }
    /// Answers for the next inputs, first in first out. Anything but "accepted" leaves the phone as it is.
    public func failNext(_ results: LinkResult...) { state.withLock { $0.trouble += results } }
    /// Every look fails with this until it is set to nil.
    public func fail(with fault: LinkFault?) { state.withLock { $0.fault = fault } }

    public func connect() async throws {
        try state.withLock { state in
            if let fault = state.fault { throw fault }
            state.connected = true
        }
    }

    public func look(withPicture: Bool) async throws -> LinkScreen {
        var screen = try state.withLock { state in
            if let fault = state.fault { throw fault }
            return state.phone.screen
        }
        if withPicture { screen.picture = await paint(screen) }
        return screen
    }

    public func stamp() async throws -> UInt64 {
        try state.withLock { state in
            if let fault = state.fault { throw fault }
            let moving = ContinuousClock.now - state.changedAt
            // While the page slides in, every frame is different.
            let frame = moving < motion ? UInt64(moving / .milliseconds(16)) + 1 : 0
            return state.changes * 1000 + frame
        }
    }

    public func send(_ input: LinkInput) async -> LinkResult {
        if let why = input.objection { return .refused(why) }
        switch input {
        case .hold(_, let ms), .drag(_, _, let ms): try? await Task.sleep(for: .milliseconds(ms))
        case .open: try? await Task.sleep(for: .milliseconds(60))
        default: try? await Task.sleep(for: .milliseconds(20))
        }
        return state.withLock { state in
            guard state.connected else { return .refused("not connected") }
            guard !state.stopped else { return .refused("stopped") }
            if !state.trouble.isEmpty {
                let answer = state.trouble.removeFirst()
                if answer != .accepted { return answer }
            }
            var next = state.phone
            switch input {
            case .tap(let point), .hold(let point, _): next.tap(point)
            case .drag(let from, let to, _): next.drag(from: from, to: to)
            case .type(let text, let replacing):
                guard next.type(text, replacing: replacing) else { return .refused("no field has the keyboard") }
            case .enter: next.enter()
            case .home: next.open(nil)
            case .open(let id):
                guard let app = DemoPhone.App.allCases.first(where: { DemoPhone.id(of: $0) == id }) else { return .refused("no such app") }
                next.open(app)
            }
            state.inputs.append(input)
            Self.show(next, in: &state)
            return .accepted
        }
    }

    private static func show(_ next: DemoPhone, in state: inout State) {
        let changed = next.screen.nodes != state.phone.screen.nodes || next.appID != state.phone.appID
        state.phone = next
        if changed { state.changes += 1; state.changedAt = .now }
    }

    /// A finger of the person holding the phone. The agent has to let go at once.
    public func ownerTapped(_ point: LinkPoint) {
        let listener = state.withLock { state in
            var next = state.phone
            next.tap(point)
            Self.show(next, in: &state)
            return state.listener
        }
        listener?(.ownerTouched)
    }

    public func apps() -> [LinkApp] {
        state.withLock { $0.connected ? $0.phone.apps : [] }
    }

    public func stop() { state.withLock { $0.stopped = true } }
    public func resume() { state.withLock { $0.stopped = false } }
    public func listen(_ listener: (@Sendable (LinkEvent) -> Void)?) { state.withLock { $0.listener = listener } }
    public func close() async { state.withLock { $0.connected = false; $0.stopped = true } }
}
