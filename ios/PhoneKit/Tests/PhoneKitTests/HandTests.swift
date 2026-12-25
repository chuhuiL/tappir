import Foundation
import Synchronization
import Testing
@testable import PhoneKit

/// Runs moves on the practice phone the way the shared core does: look, choose by text, act.
struct Practice {
    let link: DemoLink
    let hand: Hand

    init(_ language: DemoPhone.Language = .zh, show: @escaping @Sendable (DirectPages.Action) async -> Bool = { _ in false }) async throws {
        link = DemoLink(phone: DemoPhone(language: language), motion: .milliseconds(30))
        try await link.connect()
        hand = Hand(link: link, show: show)
    }

    func node(_ text: String) async throws -> Target {
        let screen = try await link.look(withPicture: false)
        let found = try #require(screen.nodes.last { $0.text == text || $0.hint == text }, "\(text) is not on \(screen.page): \(screen.nodes.map(\.text))")
        return .node(found, app: screen.app)
    }

    func tap(_ text: String) async throws -> TouchOutcome { await hand.carryOut(.tap(try await node(text)), generation: 1) }
}

@Test func aNoteIsWrittenAndSaved() async throws {
    let p = try await Practice()
    #expect(await p.hand.carryOut(.openApp("备忘录"), generation: 1) == .sent)
    #expect(try await p.tap("新建备忘录") == .sent)
    #expect(await p.hand.carryOut(.type(try await p.node("写点什么"), "买牛奶"), generation: 1) == .sent)
    #expect(try await p.tap("保存") == .sent)
    #expect(p.link.phone.notes.first == "买牛奶")
}

@Test func aMessageNeedsItsDialog() async throws {
    let p = try await Practice(.en)
    #expect(await p.hand.carryOut(.openApp("messages"), generation: 1) == .sent)
    #expect(try await p.tap("New Message") == .sent)
    #expect(await p.hand.carryOut(.type(try await p.node("To"), "Mum"), generation: 1) == .sent)
    let send = try await p.node("Send")
    #expect(await p.hand.carryOut(.type(try await p.node("Text Message"), "Running late"), generation: 1) == .sent)
    #expect(await p.hand.carryOut(.tap(send), generation: 1) == .sent)
    #expect(p.link.phone.sent.isEmpty)
    // The button behind the dialog is still in the tree, and the dialog would get the tap.
    #expect(await p.hand.carryOut(.tap(send), generation: 1) == .missed)
    #expect(try await p.tap("Send") == .sent)
    #expect(p.link.phone.sent == [.init(to: "Mum", text: "Running late")])
}

@Test func whatIsBelowIsReachedByScrolling() async throws {
    let p = try await Practice()
    _ = await p.hand.carryOut(.openApp("设置"), generation: 1)
    let before = try await p.link.look(withPicture: false)
    #expect(!before.nodes.contains { $0.text == "显示与亮度" })
    #expect(await p.hand.carryOut(.scroll(.down, in: nil), generation: 1) == .sent)
    #expect(try await p.tap("显示与亮度") == .sent)
    #expect(try await p.tap("深色模式") == .sent)
    #expect(p.link.phone.switches["dark"] == true)
}

@Test func aTargetThatMovedIsMissedAndNothingIsTouched() async throws {
    let p = try await Practice()
    _ = await p.hand.carryOut(.openApp("设置"), generation: 1)
    let switchBefore = try await p.node("蓝牙")
    _ = await p.hand.carryOut(.scroll(.down, in: nil), generation: 1)
    let count = p.link.inputs.count
    #expect(await p.hand.carryOut(.tap(switchBefore), generation: 1) == .missed)
    _ = await p.hand.carryOut(.home, generation: 1)
    #expect(await p.hand.carryOut(.tap(switchBefore), generation: 1) == .missed)
    #expect(p.link.inputs.count == count + 1)
    #expect(p.link.phone.switches["bluetooth"] == true)
}

@Test func backUsesTheArrowAndElseTheEdge() async throws {
    let p = try await Practice()
    _ = await p.hand.carryOut(.openApp("时钟"), generation: 1)
    #expect(await p.hand.carryOut(.back, generation: 1) == .sent)
    #expect(p.link.phone.app == nil)
    guard case .drag(let from, _, _) = p.link.inputs.last else { Issue.record("expected the edge swipe"); return }
    #expect(from.x < 0.03)

    _ = await p.hand.carryOut(.openApp("备忘录"), generation: 1)
    _ = try await p.tap("新建备忘录")
    #expect(await p.hand.carryOut(.back, generation: 1) == .sent)
    guard case .tap = p.link.inputs.last else { Issue.record("expected the back button"); return }
    #expect(p.link.phone.title == "备忘录")
}

@Test func aStopVoidsEverythingApprovedBeforeIt() async throws {
    let p = try await Practice()
    #expect(await p.hand.carryOut(.openApp("时钟"), generation: 5) == .sent)
    let alarm = try await p.node("闹钟 07:30")
    p.hand.stop()
    #expect(await p.hand.carryOut(.tap(alarm), generation: 5) == .refused)
    #expect(await p.hand.carryOut(.tap(alarm), generation: 4) == .refused)
    #expect(p.link.phone.alarms[1].on)
    // Looking goes on, and a newer task may touch again.
    #expect(try await p.link.look(withPicture: false).app == "demo.clock")
    #expect(await p.hand.carryOut(.tap(alarm), generation: 6) == .sent)
    #expect(!p.link.phone.alarms[1].on)
}

/// The first move of a task, approved and on its way when the owner presses Stop. The driver has seen no move of this
/// generation yet, so only the look it was chosen on tells that it is older than the stop.
@Test func aStopAlsoVoidsTheFirstMoveOfATask() async throws {
    let p = try await Practice()
    let seen = p.hand.nextLook()
    let clock = try await p.node("时钟")
    p.hand.stop()
    #expect(await p.hand.carryOut(.tap(clock), generation: 1, look: seen) == .refused)
    #expect(p.link.inputs.isEmpty)
    let next = p.hand.nextLook()
    #expect(await p.hand.carryOut(.tap(clock), generation: 3, look: next) == .sent)
    p.hand.stop()
    #expect(await p.hand.carryOut(.home, generation: 5, look: next) == .refused, "also in a later task")
    #expect(p.link.phone.app == .clock)
}

@Test func aStopBeforeAnyMoveEndsTheWaitToo() async throws {
    let p = try await Practice()
    let began = ContinuousClock.now
    async let rest = p.hand.awaitRest(quiet: .seconds(20), limit: .seconds(4))
    try await Task.sleep(for: .milliseconds(60))
    p.hand.stop()
    #expect(!(await rest))
    #expect(ContinuousClock.now - began < .seconds(2))
}

@Test func aStopInTheMiddleOfTypingLeavesTheFieldEmpty() async throws {
    let p = try await Practice()
    _ = await p.hand.carryOut(.openApp("备忘录"), generation: 1)
    _ = try await p.tap("新建备忘录")
    let field = try await p.node("写点什么")
    async let typed = p.hand.carryOut(.type(field, "不该出现"), generation: 1)
    try await Task.sleep(for: .milliseconds(100))   // the finger has landed, the text has not been sent
    p.hand.stop()
    #expect(await typed == .refused)
    #expect(try await p.link.look(withPicture: false).nodes.first { $0.kind == .input }?.text == "")
}

@Test func anUncertainInputIsNeverRepeated() async throws {
    let p = try await Practice()
    _ = await p.hand.carryOut(.openApp("时钟"), generation: 1)
    let count = p.link.inputs.count
    p.link.failNext(.uncertain("no receipt"), .refused("busy"))
    #expect(try await p.tap("闹钟 07:30") == .unsure)
    #expect(try await p.tap("闹钟 07:30") == .refused)
    #expect(p.link.inputs.count == count)
}

@Test func whatThePhoneCantDoIsRefused() async throws {
    let p = try await Practice()
    #expect(await p.hand.carryOut(.openApp("微信"), generation: 1) == .refused)
    #expect(await p.hand.carryOut(.tap(.point(LinkPoint(1, 0.5))), generation: 1) == .refused)
    #expect(await p.hand.carryOut(.tap(.point(LinkPoint(.nan, 0.5))), generation: 1) == .refused)
    #expect(await p.hand.carryOut(.type(nil, "没有键盘"), generation: 1) == .refused)
    #expect(await p.hand.carryOut(.openPage("设置/抹掉", [:]), generation: 1) == .refused)
    #expect(p.link.inputs.isEmpty)
}

@Test func restIsWaitedForButNotForever() async throws {
    let p = try await Practice()
    _ = await p.hand.carryOut(.openApp("时钟"), generation: 1)
    #expect(await p.hand.awaitRest(quiet: .milliseconds(60), limit: .seconds(2), every: .milliseconds(10)))
    #expect(!(await p.hand.awaitRest(quiet: .seconds(5), limit: .milliseconds(80), every: .milliseconds(10))))
    p.link.fail(with: LinkFault(.lost, "gone"))
    #expect(!(await p.hand.awaitRest(quiet: .milliseconds(10), limit: .milliseconds(80), every: .milliseconds(10))))
}

@Test func aStopEndsTheWaitAtOnce() async throws {
    let p = try await Practice()
    _ = await p.hand.carryOut(.openApp("时钟"), generation: 1)
    let began = ContinuousClock.now
    async let rest = p.hand.awaitRest(quiet: .seconds(20), limit: .seconds(30))
    async let pause = p.hand.carryOut(.wait(milliseconds: 9000), generation: 1)
    try await Task.sleep(for: .milliseconds(60))
    p.hand.stop()
    #expect(!(await rest))
    _ = await pause
    #expect(ContinuousClock.now - began < .seconds(3))
}

@Test func directPagesAreOpenedByAddress() async throws {
    let shown = Mutex([DirectPages.Action]())
    let p = try await Practice(show: { action in shown.withLock { $0.append(action) }; return true })
    #expect(await p.hand.carryOut(.openPage("地图/搜索", ["query": "上海虹桥站"]), generation: 1) == .sent)
    #expect(await p.hand.carryOut(.openPage("地图/搜索", [:]), generation: 1) == .refused)
    #expect(shown.withLock { $0 } == [.open(URL(string: "https://maps.apple.com/?q=%E4%B8%8A%E6%B5%B7%E8%99%B9%E6%A1%A5%E7%AB%99")!)])
}

@Test func theOwnersFingerIsReported() async throws {
    let p = try await Practice()
    let events = Mutex([LinkEvent]())
    p.link.listen { event in events.withLock { $0.append(event) } }
    p.link.ownerTapped(LinkPoint(0.5, DemoPhone.listTop + 0.01))
    #expect(events.withLock { $0 } == [.ownerTouched])
    #expect(p.link.phone.app == .settings)
}
