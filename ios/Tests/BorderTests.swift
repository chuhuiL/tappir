import Foundation
import PhoneAgentShared
import PhoneKit
import Testing

/// The Swift side of the border to Kotlin, on the practice phone. No model, no loop.
struct BorderTests {
    let link = DemoLink(phone: DemoPhone(language: .zh), motion: .milliseconds(20))
    let phone: KotlinPhone

    init() async throws {
        try await link.connect()
        phone = KotlinPhone(link: link)
    }

    @Test func aLookArrivesInKotlinWithEveryValue() async throws {
        _ = try await phone.act(approved: approve(MoveOpenApp(name: "Settings")))
        let raw = try await phone.look(withPicture: true)
        #expect(raw.app == "demo.settings" && raw.appName == "设置" && raw.page == "设置" && !raw.locked)
        #expect(raw.picture == nil, "nobody paints in this test")
        #expect(raw.windows.map(\.kind) == [WindowKind.app])
        let bluetooth = try #require(raw.nodes.first { $0.text == "蓝牙" })
        #expect(bluetooth.kind == NodeKind.toggle && bluetooth.tappable && bluetooth.checked?.boolValue == true)
        #expect(bluetooth.viewId == "switch.bluetooth" && bluetooth.box.left == 0.04)
        #expect(raw.nodes.first { $0.kind == NodeKind.title }?.checked == nil)
        #expect(try await phone.look(withPicture: false).look == raw.look + 1)
    }

    @Test func approvedMovesReachThePhone() async throws {
        #expect(try await phone.act(approved: approve(MoveOpenApp(name: "备忘录"))) == Touch.sent)
        #expect(try await phone.act(approved: approveTap("新建备忘录")) == Touch.sent)
        let page = try await screen()
        let field = try #require(page.elements.first { $0.role == Role.input })
        let type = Approved(move: MoveType(element: field.number, text: "买牛奶", target: ""), screen: page, element: field, point: nil, generation: 1)
        #expect(try await phone.act(approved: type) == Touch.sent)
        let save = try await approveTap("保存")
        #expect(try await phone.act(approved: save) == Touch.sent)
        #expect(link.phone.notes.first == "买牛奶")
        #expect(try await phone.act(approved: save) == Touch.missed, "the button is gone")
    }

    @Test func aTapWithoutAnElementUsesThePoint() async throws {
        let page = try await screen()
        let clock = try #require(page.elements.first { $0.text == "时钟" })
        let tap = MoveTap(element: 0, at: clock.box.center, target: "", commits: false)
        #expect(try await phone.act(approved: Approved(move: tap, screen: page, element: nil, point: clock.box.center, generation: 1)) == Touch.sent)
        #expect(link.phone.app == .clock)
        #expect(try await phone.act(approved: Approved(move: tap, screen: page, element: nil, point: nil, generation: 1)) == Touch.refused)
    }

    @Test func movesThatAreNotForThePhoneAreRefused() async throws {
        for move: any Move in [MoveDone(answer: "好了"), MoveAsk(question: "哪个？", choices: []), MoveReadList.shared, MoveGiveUp(reason: "")] {
            #expect(try await phone.act(approved: approve(move)) == Touch.refused)
        }
        #expect(link.inputs.isEmpty)
    }

    @Test func afterAStopOnlyANewerGenerationMayTouch() async throws {
        #expect(try await phone.act(approved: approve(MoveOpenApp(name: "时钟"), generation: 3)) == Touch.sent)
        phone.stop()
        #expect(try await phone.act(approved: approve(MoveHome.shared, generation: 3)) == Touch.refused)
        #expect(link.phone.app == .clock)
        #expect(try await phone.act(approved: approve(MoveHome.shared, generation: 4)) == Touch.sent)
    }

    /// The owner presses Stop while the first tap of a task is on its way from Kotlin to Swift.
    @Test func aStopOvertakesTheFirstMove() async throws {
        let first = try await approve(MoveOpenApp(name: "时钟"), generation: 2)
        phone.stop()
        #expect(try await phone.act(approved: first) == Touch.refused)
        #expect(link.inputs.isEmpty)
        #expect(try await phone.act(approved: approve(MoveOpenApp(name: "时钟"), generation: 4)) == Touch.sent)
    }

    @Test func theOwnerHearsWhichStepIsMissingButNothingAboutAStop() async throws {
        let listener = Listener()
        phone.listen(listener: listener)
        for fault in [LinkFault(.notSetUp, "先允许本机 VPN"), LinkFault(.stopped, "closed"), LinkFault(.timedOut, "timeout")] {
            link.fail(with: fault)
            await #expect(throws: (any Error).self) { _ = try await phone.look(withPicture: false) }
        }
        #expect(listener.heard == ["lost: 先允许本机 VPN"])
    }

    @Test func aLostPhoneIsAKotlinExceptionAndIsReported() async throws {
        let listener = Listener()
        phone.listen(listener: listener)
        let fault = LinkFault(.lost, "ax-closed")
        link.fail(with: fault)
        do {
            _ = try await phone.look(withPicture: false)
            Issue.record("the look should have failed")
        } catch {
            let exception = try #require((error as NSError).kotlinException as? KotlinIllegalStateException)
            #expect(exception.message == fault.localizedDescription)
        }
        #expect(listener.heard == ["lost: " + fault.localizedDescription])
        phone.report(.phoneLocked)
        phone.listen(listener: nil)
        phone.report(.ownerTouched)
        #expect(listener.heard == ["lost: " + fault.localizedDescription, "locked"])
    }

    @Test func appsAndPagesAreListed() {
        #expect(phone.apps().map(\.name) == ["设置", "备忘录", "信息", "时钟"])
        #expect(phone.pages().isEmpty, "the practice phone opens nothing")
        #expect(KotlinPhone(link: link, pages: DirectPages.all).pages().first { $0.name == "电话/拨号" }?.risk == Risk.edit)
        #expect(phone.platform == Platform.iphone)
    }

    @Test func picturesKeepTheirBytes() {
        let bytes = kotlinBytes(Data([0xff, 0xd8, 0x00, 0x7f, 0x80]))
        #expect(bytes.size == 5)
        #expect((0..<5).map { bytes.get(index: $0) } == [-1, -40, 0, 127, -128])
        #expect(kotlinBytes(Data([1, 2, 3, 4]).suffix(2)).get(index: 0) == 3)
    }

    @Test func filesCrossTheBorder() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let files = KotlinFiles(FolderFiles(root: root))
        #expect(try await files.read(name: "a.json") == nil)
        try await files.write(name: "tasks/a.json", text: "{}")
        #expect(try await files.names(folder: "tasks") == ["a.json"])
        try await files.delete(name: "tasks/a.json")
        #expect(try await files.names(folder: "tasks") == [])
        do {
            try await files.write(name: "../a.json", text: "")
            Issue.record("a name outside the folder should have failed")
        } catch { #expect((error as NSError).kotlinException != nil) }
    }

    // MARK: Helpers

    /// What the shared ScreenReader does, as far as these tests need it.
    func screen() async throws -> Screen {
        let raw = try await phone.look(withPicture: false)
        let elements = raw.nodes.enumerated().map { index, node in
            Element(number: Int32(index + 1), ref: node.ref, role: node.kind == NodeKind.input ? .input : .button, text: node.text, hint: node.hint,
                    content: "", on: node.checked, selected: false, focused: false, secret: false, viewId: node.viewId, box: node.box,
                    canTap: node.tappable, canHold: false, canType: node.editable, canScroll: node.scrollable)
        }
        return Screen(raw: raw, title: raw.page, elements: elements, dialogOpen: false, moreBelow: false, fingerprint: raw.page, blind: false)
    }

    func approve(_ move: any Move, generation: Int64 = 1) async throws -> Approved {
        Approved(move: move, screen: try await screen(), element: nil, point: nil, generation: generation)
    }

    func approveTap(_ text: String) async throws -> Approved {
        let page = try await screen()
        let element = try #require(page.elements.first { $0.text == text }, "\(text) is not on the page")
        return Approved(move: MoveTap(element: element.number, at: nil, target: text, commits: false), screen: page, element: element, point: nil, generation: 1)
    }
}

private final class Listener: NSObject, PhoneListener {
    var heard: [String] = []
    func ownerTouched() { heard.append("touched") }
    func phoneLocked() { heard.append("locked") }
    func controlLost(reason: String) { heard.append("lost: " + reason) }
}

/// Siri, Apple Shortcuts and the other ways in, with an agent that only takes notes.
@MainActor struct DoorTests {
    let agent = NotingAgent()
    let door = AgentDoor()

    @Test func aTaskStartsOnceTheAgentIsThere() async throws {
        await #expect(throws: AgentDoor.Trouble(kind: .notReady)) { _ = try await door.ready(within: .milliseconds(60)) }
        async let start: Void = door.start("  打开深色模式 ")
        try await Task.sleep(for: .milliseconds(80))
        door.open(agent: agent, shortcuts: nil)
        try await start
        #expect(agent.notes == ["start 打开深色模式"])
        await #expect(throws: AgentDoor.Trouble(kind: .nothingSaid)) { try await door.start(" \n") }
    }

    @Test func aShortcutRunsWithItsWords() async throws {
        door.open(agent: agent, shortcuts: Store([shortcut("a", ["谁", "内容"], usual: ["谁": "妈妈"]), shortcut("b", [])]))
        #expect(try await door.missing("a", [:])?.name == "内容")
        await #expect(throws: AgentDoor.Trouble(kind: .needsWords("内容"))) { try await door.run("a", ["谁": "爸爸"]) }
        try await door.run("a", ["内容": "到家了", "别的": "不认识"])
        try await door.run("b", [:])
        await #expect(throws: AgentDoor.Trouble(kind: .unknownShortcut)) { try await door.run("gone", [:]) }
        #expect(agent.notes == ["run a [\"内容\": \"到家了\"]", "run b [:]"])
        door.stop()
        #expect(agent.notes.last == "stop")
    }

    /// An automation at seven in the morning starts the app and asks for one shortcut at once. The store knows only the
    /// built-in ones until it has read its files.
    @Test func aShortcutIsWaitedForAfterAColdStart() async throws {
        let store = Store([shortcut("built-in", [])])
        door.open(agent: agent, shortcuts: store)
        Task {
            try? await Task.sleep(for: .milliseconds(300))
            store.flow.send([shortcut("mine", []), shortcut("built-in", [])])
        }
        #expect(await door.known(["mine"]).map(\.id) == ["mine"])
        #expect(await door.known().map(\.id) == ["mine", "built-in"])
        #expect(await door.known(["gone"]).isEmpty)
    }

    @Test func theWordsGoWhereTheOwnerMeant() async throws {
        door.open(agent: agent, shortcuts: Store([
            shortcut("one", ["谁"], usual: ["谁": "妈妈"]), shortcut("two", ["谁", "内容"]), shortcut("none", []),
            shortcut("usual", ["谁", "内容"], usual: ["谁": "妈妈", "内容": "到家了"]),
        ]))
        #expect(try await door.values(from: "爸爸", for: "one") == ["谁": "爸爸"], "not the usual one")
        #expect(try await door.values(from: "谁=爸爸\n内容=a=b", for: "two") == ["谁": "爸爸", "内容": "a=b"])
        #expect(try await door.values(from: " ", for: "two") == [:])
        #expect(try await door.values(from: "随便", for: "none") == [:])
        await #expect(throws: AgentDoor.Trouble(kind: .needsWords("谁"))) { _ = try await door.values(from: "到家了", for: "two") }
        await #expect(throws: AgentDoor.Trouble(kind: .needsWords("谁"))) { _ = try await door.values(from: "收件人=爸爸", for: "usual") }
    }

    @Test func theStatusSaysNothingAboutTheTask() async throws {
        var seen: [TaskStatus] = []
        door.onStatus.append { seen.append($0) }
        door.open(agent: agent, shortcuts: nil)
        for (phase, ending) in [(Phase.thinking, nil), (.acting, nil), (.asking, nil), (.finished, EndingDone(text: "好了", certain: false))] as [(Phase, (any Ending)?)] {
            agent.flow.send(state(phase, ending))
        }
        for _ in 0..<100 where seen.last?.kind != .unsure { try await Task.sleep(for: .milliseconds(20)) }
        #expect(seen.map(\.kind) == [.working, .asking, .unsure])
        #expect(seen.map(\.running) == [true, true, false])
        #expect(!String(decoding: try JSONEncoder().encode(seen), as: UTF8.self).contains("妈妈"))
    }

    private func state(_ phase: Phase, _ ending: (any Ending)?) -> AgentState {
        AgentState(phase: phase, taskId: "t", said: "给妈妈发短信", now: "正在找妈妈", steps: [], question: nil, openQuestion: nil, handOver: nil,
                   ending: ending, usage: Usage(calls: 0, inputTokens: 0, cachedTokens: 0, outputTokens: 0, microDollars: nil), replaying: false, canSave: false)
    }

    private func shortcut(_ id: String, _ blanks: [String], usual: [String: String] = [:]) -> Shortcut {
        Shortcut(format: 1, id: id, name: id, icon: "⚡", sentence: "", lang: .zh,
                 blanks: blanks.map { Blank(name: $0, kind: .text, usual: usual[$0] ?? "", choices: [], ask: true) },
                 goals: [], routes: [], triggers: [], risk: .look, origin: .mine, about: "", author: "")
    }
}

/// A StateFlow made in Swift. Kotlin's own ones only come from Kotlin.
final class Flow: NSObject, Kotlinx_coroutines_coreStateFlow, @unchecked Sendable {
    private let lock = NSLock()
    private var values: [Any]
    init(_ value: Any) { values = [value] }

    var value: Any? { lock.withLock { values.last } }
    var replayCache: [Any] { lock.withLock { values.suffix(1) } }
    func send(_ value: Any) { lock.withLock { values.append(value) } }

    func collect(collector: any Kotlinx_coroutines_coreFlowCollector) async throws {
        var next = 0
        while true {
            let waiting = lock.withLock { Array(values.dropFirst(next)) }
            for value in waiting { try await collector.emit(value: value) }
            next += waiting.count
            try await Task.sleep(for: .milliseconds(5))
        }
    }
}

final class NotingAgent: NSObject, Agent {
    var notes: [String] = []
    let flow = Flow(AgentState(phase: .idle, taskId: nil, said: "", now: "", steps: [], question: nil, openQuestion: nil, handOver: nil, ending: nil,
                               usage: Usage(calls: 0, inputTokens: 0, cachedTokens: 0, outputTokens: 0, microDollars: nil), replaying: false, canSave: false))
    var state: any Kotlinx_coroutines_coreStateFlow { flow }
    func start(said: String) { notes.append("start " + said) }
    func runShortcut(id: String, values: [String: String]) { notes.append("run \(id) \(values)") }
    func reply(reply: any Reply) {}
    func stop() { notes.append("stop") }
    func dismiss() {}
}

final class Store: NSObject, ShortcutStore {
    let flow: Flow
    var all: any Kotlinx_coroutines_coreStateFlow { flow }
    private let list: [Shortcut]
    init(_ list: [Shortcut]) { self.list = list; flow = Flow(list) }
    func get(id: String) -> Shortcut? { list.first { $0.id == id } }
    func save(shortcut: Shortcut) async throws {}
    func delete(id: String) async throws {}
}
