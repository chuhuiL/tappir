import CPhoneLink
import FakePhoneLibrary
import Foundation
import PhoneKit
import Testing
@testable import PhoneDevice

private let page = #"{"ok":true,"pid":812,"cut":"","elements":[\#(row(2, "", 0, 0, 400, 800, nil)),\#(row(48, "备忘录", 20, 60, 100, 30, 0, 65536)),\#(row(52, "", 20, 100, 360, 300, 0))],"over":[]}"#
private let question = #"{"ok":true,"pid":812,"cut":"","elements":[\#(row(2, "", 0, 0, 400, 800, nil))],"over":[\#(row(2, "", 0, 0, 400, 800, nil)),\#(row(9, "不允许粘贴", 50, 400, 140, 40, 0)),\#(row(9, "允许粘贴", 200, 400, 160, 40, 0))]}"#

private func row(_ type: Int, _ label: String, _ x: Int, _ y: Int, _ w: Int, _ h: Int, _ parent: Int?, _ traits: Int = 0) -> String {
    #"{"parent":\#(parent.map(String.init) ?? "null"),"type":\#(type),"traits":\#(traits),"label":"\#(label)","value":"","hint":"","id":"","enabled":true,"selected":false,"focused":false,"frame":[\#(x),\#(y),\#(w),\#(h)]}"#
}

/// The stand-in is one phone with global state, so the tests take turns.
@Suite(.serialized) final class DeviceLinkTests {
    // The library keeps no copy of these, so they live as long as the test.
    private var kept: [UnsafeMutablePointer<CChar>] = []
    private let link: DeviceLink

    init() {
        fake_reset()
        var pace = DeviceLink.Pace()
        pace.beforeAllowing = .milliseconds(5)
        pace.lookForQuestion = .milliseconds(120)
        pace.betweenLooks = .milliseconds(5)
        link = DeviceLink(homeName: "主屏幕", pace: pace, shrink: { LinkPicture(jpeg: $0, width: 1, height: 1) }, digest: { UInt64($0.count) },
                          open: { _ in
                              try await Task.sleep(for: .milliseconds(10))
                              return fake_device()
                          })
        fake_elements = keep(page)
        fake_question = keep(question)
    }

    deinit { kept.forEach { free($0) } }

    private func keep(_ text: String) -> UnsafePointer<CChar> {
        let copy = strdup(text)!
        kept.append(copy)
        return UnsafePointer(copy)
    }

    private var log: [String] { String(cString: fake_log()).split(separator: "\n").map(String.init) }

    @Test func aLookSaysWhichAppIsInFront() async throws {
        let screen = try await link.look(withPicture: true)
        #expect(screen.app == "com.apple.mobilenotes" && screen.appName == "备忘录" && screen.page == "备忘录")
        #expect(screen.picture?.jpeg == Data("png".utf8))
        #expect(screen.nodes.contains { $0.kind == .input })
        fake_elements = keep(page.replacingOccurrences(of: "812", with: "60"))
        #expect(try await link.look(withPicture: false).appName == "主屏幕")
        fake_elements = keep(page.replacingOccurrences(of: "812", with: "99"))
        #expect(try await link.look(withPicture: false).app == "process.99")
    }

    @Test func aDroppedReaderIsReplacedOnce() async throws {
        fake_broken_reads = 1
        #expect(try await link.look(withPicture: false).app == "com.apple.mobilenotes")
        fake_broken_reads = 2
        await #expect(throws: LinkFault(.lost, "ax-closed")) { try await self.link.look(withPicture: false) }
        #expect(fake_open_contexts == 1)
    }

    @Test func textIsPastedOverTheOldText() async throws {
        #expect(await link.send(.type("今天下午三点开会", replacing: true)) == .accepted)
        #expect(log == ["select all", "paste 今天下午三点开会"])
    }

    @Test func thePasteQuestionIsAnswered() async throws {
        fake_question_after = 2
        fake_taps_to_allow = 2   // the first tap comes too early, as on a real phone
        #expect(await link.send(.type("你好", replacing: false)) == .accepted)
        #expect(log == ["paste 你好", "tap 0.70 0.53", "tap 0.70 0.53"])
    }

    @Test func aQuestionThatStaysIsNotCalledSuccess() async throws {
        fake_question_after = 0
        fake_taps_to_allow = 99
        guard case .uncertain = await link.send(.type("你好", replacing: false)) else { Issue.record("expected uncertain"); return }
        #expect(log.count == 4)
    }

    @Test func aStopEndsADragInTheMiddle() async throws {
        try await link.connect()
        let began = ContinuousClock.now
        async let drag = link.send(.drag(from: LinkPoint(0.5, 0.8), to: LinkPoint(0.5, 0.2), milliseconds: 3000))
        try await Task.sleep(for: .milliseconds(50))
        link.stop()
        #expect(await drag == .uncertain("stopped: told to stop"))
        #expect(ContinuousClock.now - began < .seconds(1))
        #expect(await link.send(.tap(LinkPoint(0.5, 0.5))) == .refused("stopped"))
        #expect(try await link.look(withPicture: false).nodes.isEmpty == false, "looking goes on")
        link.resume()
        #expect(await link.send(.tap(LinkPoint(0.5, 0.5))) == .accepted)
        #expect(log == ["tap 0.50 0.50"])
    }

    @Test func aClosedLinkOpensAgainForTheNextTask() async throws {
        _ = try await link.look(withPicture: false)
        await link.close()
        #expect(await link.send(.home) == .refused("stopped"))
        link.resume()
        #expect(try await link.look(withPicture: false).app == "com.apple.mobilenotes")
        #expect(await link.send(.home) == .accepted)
    }

    @Test func receiptsAreNotGuessed() async throws {
        fake_receipt = keep(#"{"ok":false,"error":"touch: closed"}"#)
        #expect(await link.send(.home) == .uncertain("touch: closed"))
        fake_receipt = nil
        #expect(await link.send(.enter) == .uncertain("no receipt"))
        #expect(await link.send(.open(appID: "com.example.unknown")) == .refused("no such app"))
        #expect(await link.send(.tap(LinkPoint(1.2, 0.5))) == .refused("outside the screen"))
        #expect(log == ["home", "return"])
    }

    @Test func closingFreesEverything() async throws {
        let before = (fake_open_contexts, fake_open_names, fake_open_devices)
        _ = try await link.look(withPicture: true)
        await link.close()
        await link.close()
        #expect((fake_open_contexts, fake_open_names, fake_open_devices) == before)
        #expect(link.apps().isEmpty)
    }

    // MARK: Two things at once

    @Test func twoLooksAtOnceOpenOneConnection() async throws {
        let before = fake_open_devices
        async let first = link.look(withPicture: false)
        async let second = link.look(withPicture: true)
        let apps = try await [first.app, second.app]
        #expect(apps == ["com.apple.mobilenotes", "com.apple.mobilenotes"])
        #expect(fake_open_devices == before + 1)
    }

    /// A stop can't call back a look that is under way, and the end of the task closes the link.
    @Test func closingDuringALookUsesNothingThatWasFreed() async throws {
        try await link.connect()
        fake_read_ms = 60
        let late = Task { [link] in try await link.look(withPicture: true) }
        try await Task.sleep(for: .milliseconds(20))
        await link.close()
        await #expect(throws: LinkFault.self) { _ = try await late.value }
        #expect(fake_dead_uses == 0)
    }

    @Test func aReaderDroppedDuringAPasteIsNotUsedAgain() async throws {
        try await link.connect()
        fake_broken_reads = 1
        #expect(await link.send(.type("你好", replacing: false)) == .accepted)
        #expect(fake_dead_uses == 0)
    }

    /// The connection breaks right after the tap on "Allow Paste". The task has to hear about it.
    @Test func aPasteOnABrokenLinkComesToAnEnd() async throws {
        fake_question_after = 0
        fake_breaks_after_tap = 1
        let link = link
        let giveUp = Task { try await Task.sleep(for: .seconds(2)); link.stop() }
        let result = await link.send(.type("你好", replacing: false))
        giveUp.cancel()
        guard case .uncertain(let why) = result else { Issue.record("expected uncertain, got \(result)"); return }
        #expect(why != "stopped", "it waited until somebody pressed Stop")
    }

    /// Whether iOS is asking can't be seen, so the text may not be there.
    @Test func aPasteNobodyCouldWatchIsUncertain() async throws {
        try await link.connect()
        fake_broken_reads = 1_000_000
        guard case .uncertain = await link.send(.type("你好", replacing: false)) else { Issue.record("expected uncertain"); return }
    }

    /// Otherwise a late move of a task that is over would switch on the VPN again, and nobody would switch it off.
    @Test func aRefusedMoveOpensNoConnection() async throws {
        let before = fake_open_devices
        _ = try await link.look(withPicture: false)
        await link.close()
        #expect(await link.send(.tap(LinkPoint(0.5, 0.5))) == .refused("stopped"))
        #expect(fake_open_devices == before)
    }

    @Test func closingWhileItOpensLeavesNothingOpen() async throws {
        let before = fake_open_devices
        async let opening: Void = link.connect()
        try await Task.sleep(for: .milliseconds(3))
        await link.close()
        _ = try? await opening
        #expect(fake_open_devices == before)
    }

    /// Tasks that start and stop as fast as somebody can press the buttons, with looks that nobody waits for any more.
    @Test func startingAndStoppingInAHurryEndsClean() async throws {
        let before = (fake_open_contexts, fake_open_names, fake_open_devices)
        for round in 0..<40 {
            fake_broken_reads = Int32(round % 3)
            fake_read_ms = 2
            let late = Task { [link] in try await link.look(withPicture: true) }
            let move = Task { [link] in await link.send(.type("你好", replacing: true)) }
            try await Task.sleep(for: .milliseconds(round % 7 * 3))
            if round % 2 == 0 { link.stop() }
            await link.close()
            fake_broken_reads = 0
            link.resume()
            #expect(try await link.look(withPicture: false).app == "com.apple.mobilenotes", "round \(round)")
            #expect(await link.send(.home) == .accepted, "round \(round)")
            _ = try? await late.value
            _ = await move.value
        }
        await link.close()
        #expect(fake_dead_uses == 0)
        #expect((fake_open_contexts, fake_open_names, fake_open_devices) == before)
    }

    @Test func theAppsAreAskedForTwice() async throws {
        fake_empty_app_lists = 1
        try await link.connect()
        #expect(link.apps().map(\.name) == ["备忘录"])
    }
}
