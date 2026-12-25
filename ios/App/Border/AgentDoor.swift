import Foundation
import PhoneAgentShared
import PhoneKit

/// The one way from Siri, Apple Shortcuts, the Action button, Control Center and the Live Activity to the agent.
@MainActor final class AgentDoor {
    static let shared = AgentDoor()

    private(set) var agent: (any Agent)?
    private(set) var shortcuts: [Shortcut] = []
    private(set) var status = TaskStatus()
    /// Every new status, for the Live Activity and the practice phone.
    var onStatus: [(TaskStatus) -> Void] = []
    /// The list of saved shortcuts changed: Siri and Spotlight have to hear about it.
    var onShortcuts: (() -> Void)?

    struct Trouble: Error, Equatable {
        enum Kind { case notReady, unknownShortcut, nothingSaid, needsWords(String) }
        let kind: Kind
        static func == (a: Trouble, b: Trouble) -> Bool { "\(a.kind)" == "\(b.kind)" }
    }

    func open(agent: any Agent, shortcuts store: (any ShortcutStore)?) {
        self.agent = agent
        follow(agent.state) { [weak self] (state: AgentState) in self?.take(TaskStatus(state)) }
        guard let store else { return }
        follow(store.all) { [weak self] (all: [Shortcut]) in
            self?.shortcuts = all
            self?.onShortcuts?()
        }
    }

    private func take(_ next: TaskStatus) {
        guard next != status else { return }
        status = next
        onStatus.forEach { $0(next) }
    }

    /// iOS may start the app only to run an intent, so the shared core can still be on its way.
    func ready(within limit: Duration = .seconds(8)) async throws -> any Agent {
        let end = ContinuousClock.now + limit
        while agent == nil, ContinuousClock.now < end { try await Task.sleep(for: .milliseconds(50)) }
        guard let agent else { throw Trouble(kind: .notReady) }
        return agent
    }

    func start(_ said: String) async throws {
        let said = said.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !said.isEmpty else { throw Trouble(kind: .nothingSaid) }
        try await ready().start(said: said)
    }

    /// The first blank that still needs words from the owner.
    func missing(_ id: String, _ values: [String: String]) async throws -> Blank? {
        open(in: try await find(id), values).first
    }

    private func open(in shortcut: Shortcut, _ values: [String: String]) -> [Blank] {
        shortcut.blanks.filter { $0.ask && $0.usual.isEmpty && (values[$0.name] ?? "").isEmpty }
    }

    /// "who=Mum; text=I'm home", or just the words when it is clear which blank they are for. An error when it isn't: with
    /// the usual words in place of the owner's, a message could go to the wrong person.
    func values(from words: String?, for id: String) async throws -> [String: String] {
        guard let words, !words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [:] }
        let shortcut = try await find(id)
        let open = open(in: shortcut, [:])
        if let values = FillIn.read(words, names: shortcut.blanks.map(\.name), open: open.count == 1 ? open[0].name : nil) { return values }
        throw Trouble(kind: .needsWords((open.first ?? shortcut.blanks[0]).name))
    }

    func run(_ id: String, _ values: [String: String]) async throws {
        let shortcut = try await find(id)
        if let blank = try await missing(id, values) { throw Trouble(kind: .needsWords(blank.name)) }
        let known = Set(shortcut.blanks.map(\.name))
        try await ready().runShortcut(id: id, values: values.filter { known.contains($0.key) })
    }

    private func find(_ id: String) async throws -> Shortcut {
        _ = try await ready()
        guard let found = await known([id]).first else { throw Trouble(kind: .unknownShortcut) }
        return found
    }

    /// The saved shortcuts with these ids, or all of them. iOS may ask right after it has started the app, and the owner's
    /// own ones come a moment after the agent, when their files have been read.
    func known(_ ids: [String]? = nil) async -> [Shortcut] {
        _ = try? await ready(within: .seconds(3))
        let end = ContinuousClock.now + .seconds(2)
        while ContinuousClock.now < end {
            let here = Set(shortcuts.map(\.id))
            if ids.map({ here.isSuperset(of: $0) }) ?? !here.isEmpty { break }
            do { try await Task.sleep(for: .milliseconds(50)) } catch { break }
        }
        return ids.map { ids in shortcuts.filter { ids.contains($0.id) } } ?? shortcuts
    }

    func stop() { agent?.stop() }
}

extension TaskStatus {
    init(_ state: AgentState) {
        self.init()
        steps = state.steps.count
        kind = switch state.phase {
        case .idle: .idle
        case .asking: .asking
        case .handedover: .handedOver
        case .paused: .paused
        case .checking: .checking
        case .finished:
            switch state.ending {
            case let done as EndingDone: done.certain ? .done : .unsure
            case is EndingStopped: .stopped
            default: .notDone
            }
        default: .working
        }
    }
}
