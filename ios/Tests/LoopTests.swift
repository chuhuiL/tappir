import Foundation
import PhoneAgentShared
import PhoneKit
import Testing

/// The shared loop with a phone and a brain that are both written in Swift. Every step crosses the border twice in
/// each direction, which nothing else in the test suites does.
@MainActor @Suite(.serialized) struct LoopTests {
    let link = DemoLink(phone: DemoPhone(language: .zh), motion: .milliseconds(50))
    let files = KotlinFiles(FolderFiles(root: FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)))

    private func agent(_ brain: any Brain) async throws -> any Agent {
        try await link.connect()
        return try #require(SharedLoop.make(driver: KotlinPhone(link: link), brain: brain, files: files),
                            "SharedLoop.make has to return the loop of the shared core")
    }

    @Test(.timeLimit(.minutes(1))) func aTaskIsDoneEvenWhenTheBrainFailsOnce() async throws {
        let brain = ScriptedBrain([
            .fail(BrainFailure(kind: .network, message: "网络断了", retryAfterMs: nil)),
            .move { _ in MoveOpenApp(name: "备忘录") },
            .tap("新建备忘录"),
            .move { screen in
                let field = screen.elements.first { $0.canType }
                return MoveType(element: field?.number ?? 0, text: "买牛奶", target: "")
            },
            .tap("保存"),
            .move { _ in MoveDone(answer: "记好了：买牛奶") },
        ])
        let agent = try await agent(brain)
        agent.start(said: "记一条备忘录：买牛奶")
        let end = try await finished(agent)
        #expect(link.phone.notes.first == "买牛奶")
        #expect(end.ending is EndingDone, "\(String(describing: end.ending?.text))")
        #expect(end.steps.count >= 4)
        #expect(brain.asked >= 6, "the failed call was asked again")
    }

    @Test(.timeLimit(.minutes(1))) func aStopGetsThroughWhileTheBrainIsThinking() async throws {
        let brain = ScriptedBrain([.move { _ in MoveOpenApp(name: "时钟") }, .hang])
        let agent = try await agent(brain)
        agent.start(said: "关掉七点半的闹钟")
        while brain.asked < 2 { try await Task.sleep(for: .milliseconds(20)) }
        let began = ContinuousClock.now
        agent.stop()
        let end = try await finished(agent)
        #expect(end.ending is EndingStopped)
        #expect(ContinuousClock.now - began < .seconds(3), "Kotlin can't cancel Swift; it must not wait for it either")
        // The answer that comes too late must not move the phone.
        let inputs = link.inputs.count
        brain.release()
        try await Task.sleep(for: .milliseconds(500))
        #expect(link.inputs.count == inputs)
        #expect(link.phone.alarms[1].on)
    }

    private func finished(_ agent: any Agent) async throws -> AgentState {
        while true {
            if let state = agent.state.value as? AgentState, state.phase == Phase.finished { return state }
            try await Task.sleep(for: .milliseconds(20))
        }
    }
}

/// Answers from a list. It finds elements by their text, as a model would by reading.
final class ScriptedBrain: NSObject, Brain, @unchecked Sendable {
    enum Turn {
        case fail(BrainFailure)
        case move((Screen) -> any Move)
        case hang
        static func tap(_ text: String) -> Turn {
            .move { screen in MoveTap(element: screen.elements.first { $0.text == text && $0.canTap }?.number ?? 0, at: nil, target: text, commits: false) }
        }
    }

    let info = BrainInfo(id: "script", name: "Script", strong: true, seesPictures: false, onDevice: false)
    private let lock = NSLock()
    private var turns: [Turn]
    private var count = 0
    private var held = true

    init(_ turns: [Turn]) { self.turns = turns }

    var asked: Int { lock.withLock { count } }
    func release() { lock.withLock { held = false } }

    func step(input: StepInput) async throws -> StepAnswer {
        let turn = lock.withLock {
            count += 1
            return turns.isEmpty ? .move { _ in MoveGiveUp(reason: "the script is over") } : turns.removeFirst()
        }
        switch turn {
        case .fail(let failure): throw failure.asError()
        case .move(let choose): return answer(choose(input.screen))
        case .hang:
            while lock.withLock({ held }) { try await Task.sleep(for: .milliseconds(20)) }
            return answer(MoveHome.shared)
        }
    }

    private func answer(_ move: any Move) -> StepAnswer {
        StepAnswer(saw: "", goals: [], note: "", proven: [], moves: [move], usage: usage)
    }
    private var usage: Usage { Usage(calls: 1, inputTokens: 0, cachedTokens: 0, outputTokens: 0, microDollars: nil) }

    func check(input: CheckInput) async throws -> CheckAnswer { CheckAnswer(allMet: true, missing: "", usage: usage, extra: "") }
    func ask(shot: OneShot) async throws -> OneShotAnswer { OneShotAnswer(text: "", usage: usage) }
}
