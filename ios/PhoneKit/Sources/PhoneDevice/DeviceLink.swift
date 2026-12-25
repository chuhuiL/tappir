import CPhoneLink
import Foundation
import PhoneKit
import Synchronization

/// The real iPhone, through the developer services of iOS 27 and the native library in ios/Native.
///
/// NOT TRIED ON A PHONE YET. The rules it follows come from the measurements of mobile-dive and iphone-control; its
/// own tests run against a stand-in for the library.
public final class DeviceLink: PhoneLink, @unchecked Sendable {
    /// Opens a connection to this phone. The byte is the flag that ends the attempt when it is raised.
    public typealias Opener = @Sendable (UnsafeMutablePointer<UInt8>) async throws -> OpaquePointer

    /// The library's pointers may be used from any thread. Each is freed once, after the last use.
    private struct Session: @unchecked Sendable {
        let device: OpaquePointer
        var context: OpaquePointer
        let names: OpaquePointer
        let springboard: Int32
    }

    private struct State {
        var session: Session?
        var apps: [LinkApp] = []
        var appOf: [Int32: String] = [:]
        var stopped = false
        /// The attempt under way. Whoever needs the link meanwhile waits for it instead of opening a second one.
        var opening: Task<Void, any Error>?
        var closing: Task<Void, Never>?
        var listener: (@Sendable (LinkEvent) -> Void)?
    }

    private let state = Mutex(State())
    private let flag = UnsafeMutablePointer<UInt8>.allocate(capacity: 1)
    // A slow answer to a question must never hold up a tap, so each kind of call has its own queue.
    private let inputs = DispatchQueue(label: "phone.inputs", qos: .userInitiated)
    private let reads = DispatchQueue(label: "phone.reads", qos: .userInitiated)
    private let pictures = DispatchQueue(label: "phone.pictures", qos: .userInitiated)

    private let opener: Opener
    private let homeName: String
    private let shrink: @Sendable (Data) -> LinkPicture?
    private let digest: @Sendable (Data) -> UInt64
    private let pace: Pace

    /// Waits that a real phone needs. Tests use shorter ones.
    public struct Pace: Sendable {
        /// iOS ignores taps on its paste question for about a second after it appears.
        public var beforeAllowing = Duration.milliseconds(800)
        /// How long to look for that question. It comes 0.3 to 1.2 s after the paste, or never once it is allowed.
        public var lookForQuestion = Duration.seconds(2)
        public var betweenLooks = Duration.milliseconds(250)
        public init() {}
    }

    /// `shrink` turns the phone's PNG into the JPEG for the model. `digest` gives the same number for two pictures
    /// that look the same.
    public init(homeName: String, pace: Pace = Pace(), shrink: @escaping @Sendable (Data) -> LinkPicture?,
                digest: @escaping @Sendable (Data) -> UInt64, open: @escaping Opener) {
        self.homeName = homeName
        self.pace = pace
        self.shrink = shrink
        self.digest = digest
        opener = open
        flag.initialize(to: 0)
    }

    deinit {
        if let session = state.withLock({ $0.session }) { Self.end(session) }
        flag.deallocate()
    }

    private func call<T: Sendable>(on queue: DispatchQueue, _ work: @escaping @Sendable () -> T) async -> T {
        await withCheckedContinuation { reply in queue.async { reply.resume(returning: work()) } }
    }

    /// Runs `work` with the session that is open when its turn comes, and answers nil when there is none any more. A
    /// session that was fetched earlier must never be used: `close` may have freed it.
    private func call<T: Sendable>(on queue: DispatchQueue, with work: @escaping @Sendable (Session) -> T) async -> T? {
        await call(on: queue) { [self] in state.withLock { $0.session }.map(work) }
    }

    private static func take(_ text: UnsafeMutablePointer<CChar>?) -> Data? {
        guard let text else { return nil }
        defer { rr_string_free(text) }
        return Data(bytes: text, count: strlen(text))
    }

    // MARK: Connection

    public func connect() async throws {
        while true {
            let (opening, mine) = state.withLock { state -> (Task<Void, any Error>?, Bool) in
                if state.session != nil { return (nil, false) }
                if let running = state.opening { return (running, false) }
                let next = Task { try await open() }
                state.opening = next
                return (next, true)
            }
            guard let opening else { return }
            // The attempt of somebody else may have ended because their task was stopped. Then it is our turn.
            do { return try await opening.value } catch { if mine { throw error } }
        }
    }

    private func open() async throws {
        await state.withLock { $0.closing }?.value
        defer { state.withLock { $0.opening = nil; lowerFlag() } }
        await call(on: inputs) {}   // an earlier stop lowers its flag there
        nonisolated(unsafe) let device = try await opener(flag)
        rr_device_stop_at(device, flag)
        rr_device_bare_inputs(device, true)
        let (session, apps): (Session, [LinkApp]) = await call(on: reads) {
            _ = flight_warm(device)
            let names = flight_names_new()!
            let session = Session(device: device, context: flight_context_new(), names: names, springboard: phone_springboard(device))
            // The list is slow the first time, and without it no app can be opened.
            let list = { DeviceReplies.apps(Self.take(phone_apps_list(names, device))) }
            let first = list()
            return (session, first.isEmpty ? list() : first)
        }
        state.withLock { $0.session = session; $0.apps = apps; $0.appOf = [:] }
    }

    public func close() async {
        stop()   // also ends an attempt that is under way
        _ = await state.withLock { $0.opening }?.result
        let closing = state.withLock { state in
            guard let session = state.session else { return state.closing }
            state.session = nil
            state.apps = []
            let next = Task { [self] in
                // Whatever is under way ends first. What comes later finds no session.
                await call(on: inputs) {}
                await call(on: pictures) {}
                await call(on: reads) { Self.end(session) }
                self.state.withLock { $0.closing = nil }
            }
            state.closing = next
            return next
        }
        await closing?.value
    }

    private static func end(_ session: Session) {
        flight_context_free(session.context)
        flight_names_free(session.names)
        rr_device_close(session.device)
    }

    private func session() async throws -> Session {
        try await connect()
        guard let session = state.withLock({ $0.session }) else { throw LinkFault(.stopped, "closed") }
        return session
    }

    public func apps() -> [LinkApp] { state.withLock { $0.apps } }
    public func listen(_ listener: (@Sendable (LinkEvent) -> Void)?) { state.withLock { $0.listener = listener } }

    /// The raised flag ends a drag or a text in the middle. The library also refuses to look while it is up, so it
    /// comes down again as soon as that input has ended. New inputs stay refused by `stopped`.
    public func stop() {
        state.withLock { state in
            state.stopped = true
            rr_flag_raise(flag)
            // While a connection is being opened the flag stays up, so that the attempt sees it.
            if state.opening == nil { lowerFlag() }
        }
    }

    private func lowerFlag() { inputs.async { [self] in rr_flag_lower(flag) } }

    public func resume() { state.withLock { $0.stopped = false } }

    // MARK: Looking

    public func look(withPicture: Bool) async throws -> LinkScreen {
        let session = try await session()
        async let picture = withPicture ? screenshot().flatMap(shrink) : nil
        let elements = try await elements()
        let app = await name(of: elements.process, springboard: session.springboard)
        guard state.withLock({ $0.session != nil }) else { throw LinkFault(.stopped, "closed") }
        var screen = LinkScreen(app: app.id, appName: app.name, page: elements.nodes.first { $0.kind == .title && $0.window == 0 }?.text ?? "",
                                windows: [LinkWindow(id: 0, kind: .app, app: app.id)] + elements.windows, nodes: elements.nodes)
        screen.picture = await picture
        return screen
    }

    private func elements() async throws -> DeviceReplies.Elements {
        func read() async throws -> DeviceReplies.Elements {
            let reply = await call(on: reads, with: { Self.take(phone_elements_read($0.context, $0.device, $0.springboard, 400, 6000)) })
            guard let reply else { throw LinkFault(.stopped, "closed") }
            return try DeviceReplies.elements(reply)
        }
        do {
            return try await read()
        } catch let fault as LinkFault where fault.kind != .stopped {
            // iOS serves one reader at a time and sometimes drops it. One new reader, then give up.
            _ = await call(on: reads, with: { [self] old in
                guard let fresh = flight_context_new() else { return }
                let taken = state.withLock { $0.session?.context = fresh; return $0.session != nil }
                // Closed at this very moment: `close` frees the old one.
                flight_context_free(taken ? old.context : fresh)
            })
            return try await read()
        }
    }

    private func name(of process: Int32, springboard: Int32) async -> (id: String, name: String) {
        if process == springboard { return ("com.apple.springboard", homeName) }
        var id = state.withLock { $0.appOf[process] }
        if id == nil {
            let data = await call(on: reads, with: { Self.take(phone_app_of($0.names, $0.device, process)) }) ?? nil
            id = data.map { String(decoding: $0, as: UTF8.self) }
            if let id { state.withLock { $0.appOf[process] = id } }
        }
        guard let id else { return ("process.\(process)", "") }
        if id == "home" { return ("com.apple.springboard", homeName) }
        return (id, state.withLock { $0.apps.first { $0.id == id }?.name } ?? "")
    }

    private func screenshot() async -> Data? {
        await call(on: pictures, with: { session -> Data? in
            var length = 0
            guard let bytes = phone_screenshot_read(session.device, 4000, &length) else { return nil }
            defer { rr_bytes_free(bytes, length) }
            return Data(bytes: bytes, count: length)
        }) ?? nil
    }

    public func stamp() async throws -> UInt64 {
        _ = try await session()
        guard let png = await screenshot() else { throw LinkFault(.timedOut, "no picture") }
        return digest(png)
    }

    // MARK: Touching

    public func send(_ input: LinkInput) async -> LinkResult {
        if let why = input.objection { return .refused(why) }
        // Asked before connecting: a late move of a task that is over must not open the link again.
        guard !state.withLock({ $0.stopped }) else { return .refused("stopped") }
        do { _ = try await session() } catch { return .refused("not connected") }
        switch input {
        case .tap(let p):
            return await perform { rr_device_tap($0, p.x, p.y) }
        case .hold(let p, let ms):
            return await perform { rr_device_swipe($0, p.x, p.y, p.x, p.y, UInt32(ms)) }
        case .drag(let from, let to, let ms):
            return await perform { rr_device_swipe($0, from.x, from.y, to.x, to.y, UInt32(ms)) }
        case .enter:
            return await perform { rr_device_type($0, "\n") }
        case .home:
            return await perform { rr_device_button($0, "home") }
        case .open(let id):
            guard apps().contains(where: { $0.id == id }) else { return .refused("no such app") }
            return await perform { rr_device_activate($0, id) }
        case .type(let text, let replacing):
            return await type(text, replacing: replacing)
        }
    }

    private func perform(_ work: @escaping @Sendable (OpaquePointer) -> UnsafeMutablePointer<CChar>?) async -> LinkResult {
        await call(on: inputs, with: { [self] session -> LinkResult in
            guard !state.withLock({ $0.stopped }) else { return .refused("stopped") }
            return DeviceReplies.result(Self.take(work(session.device)))
        }) ?? .refused("not connected")
    }

    /// Everything is pasted. Keys would go through the owner's input method: with Pinyin on, "ok" arrives as 哦看.
    /// The clipboard is replaced, and iOS asks before each paste unless the owner has allowed it for that app.
    private func type(_ text: String, replacing: Bool) async -> LinkResult {
        if replacing {
            let marked = await perform { phone_select_all($0) }
            guard marked == .accepted else { return marked }
        }
        if text.isEmpty { return await perform { rr_device_type($0, "\u{8}") } }
        let pasted = await perform { rr_device_paste($0, text) }
        guard pasted == .accepted else { return pasted }

        var end = ContinuousClock.now + pace.lookForQuestion
        var allowed = 0, seen = false
        while ContinuousClock.now < end {
            try? await Task.sleep(for: pace.betweenLooks)
            guard !state.withLock({ $0.stopped }) else { return .uncertain("stopped") }
            guard let elements = try? await elements() else { continue }
            seen = true
            guard let button = DeviceReplies.allowPaste(elements) else {
                if allowed > 0 { return .accepted }   // the question is gone
                continue
            }
            guard allowed < 3 else { return .uncertain("iOS still asks whether to allow the paste") }
            try? await Task.sleep(for: pace.beforeAllowing)
            guard await perform({ rr_device_tap($0, button.x, button.y) }) == .accepted else { return .uncertain("the paste was not allowed") }
            allowed += 1
            end = .now + pace.lookForQuestion
        }
        // Without one good look since the paste, or since the tap, iOS may still be asking.
        return seen && allowed == 0 ? .accepted : .uncertain("nobody saw whether iOS asks about the paste")
    }
}
