import AppIntents
import Foundation

// Compiled into the app and into the widget extension, which has to name the intents behind its buttons. They only
// ever run in the app (`allowedExecutionTargets`); the extension knows nothing about the agent.

/// A saved shortcut as Siri, Spotlight, the Shortcuts app and Control Center see it.
struct SavedShortcut: AppEntity {
    static var typeDisplayRepresentation: TypeDisplayRepresentation { "Saved Shortcut" }
    static let defaultQuery = SavedShortcutQuery()

    let id: String
    let name: String
    let icon: String
    let sentence: String

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "\(icon) \(name)", subtitle: "\(sentence)")
    }
}

struct SavedShortcutQuery: EntityStringQuery, EnumerableEntityQuery {
    static var allowedExecutionTargets: IntentExecutionTargets { .main }

    func entities(for identifiers: [String]) async throws -> [SavedShortcut] { await all().filter { identifiers.contains($0.id) } }
    func entities(matching text: String) async throws -> [SavedShortcut] {
        await all().filter { $0.name.localizedStandardContains(text) || $0.sentence.localizedStandardContains(text) }
    }
    func suggestedEntities() async throws -> [SavedShortcut] { await all() }
    func allEntities() async throws -> [SavedShortcut] { await all() }

    private func all() async -> [SavedShortcut] {
        #if WIDGET_EXTENSION
        return []
        #else
        return await AgentDoor.shared.saved()
        #endif
    }
}

/// Runs a saved shortcut. This one intent puts every shortcut into Apple Shortcuts, so that a time of day, a place or
/// any other automation there can start it.
struct RunShortcutIntent: AppIntent {
    static let title: LocalizedStringResource = "Run a Saved Shortcut"
    static let description = IntentDescription("Does a task again that worked before.")
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication
    static var supportedModes: IntentModes { .foreground(.immediate) }
    static var allowedExecutionTargets: IntentExecutionTargets { .main }

    @Parameter(title: "Shortcut", requestValueDialog: "Which shortcut?") var shortcut: SavedShortcut
    @Parameter(title: "Words", description: "For the blanks, such as: who=Mum; text=I'm home") var words: String?
    /// Asked for once per blank, never shown in the editor.
    @Parameter(title: "Answer") var answer: String?

    static var parameterSummary: some ParameterSummary { Summary("Run \(\.$shortcut)") { \.$words } }

    init() {}
    init(_ shortcut: SavedShortcut?) { if let shortcut { self.shortcut = shortcut } }

    @MainActor func perform() async throws -> some IntentResult {
        #if !WIDGET_EXTENSION
        try await AgentDoor.explained {
            var values = try await AgentDoor.shared.values(from: words, for: shortcut.id)
            while let blank = try await AgentDoor.shared.missing(shortcut.id, values) {
                let said = try await $answer.requestValue("What goes into “\(blank.name)”?")
                values[blank.name] = said
                // An empty answer would ask for ever.
                if said.isEmpty { throw IntentTrouble.needsWords(blank.name) }
            }
            try await AgentDoor.shared.run(shortcut.id, values)
        }
        #endif
        return .result()
    }
}

struct StartTaskIntent: AppIntent {
    static let title: LocalizedStringResource = "Start a Task"
    static let description = IntentDescription("Says one sentence to the agent. It does the task by itself and asks before anything that can't be undone.")
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication
    static var supportedModes: IntentModes { .foreground(.immediate) }
    static var allowedExecutionTargets: IntentExecutionTargets { .main }

    @Parameter(title: "Task", requestValueDialog: "What should I do?") var said: String

    static var parameterSummary: some ParameterSummary { Summary("Do \(\.$said)") }

    @MainActor func perform() async throws -> some IntentResult {
        #if !WIDGET_EXTENSION
        try await AgentDoor.explained { try await AgentDoor.shared.start(said) }
        #endif
        return .result()
    }
}

/// Stops at once. No unlocking, no question: whoever holds the phone may stop it.
struct StopIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Stop the Task"
    static let description = IntentDescription("Stops the running task. What is already done stays done.")
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed
    static var supportedModes: IntentModes { .background }
    static var allowedExecutionTargets: IntentExecutionTargets { .main }

    @MainActor func perform() async throws -> some IntentResult {
        #if !WIDGET_EXTENSION
        AgentDoor.shared.stop()
        #endif
        return .result()
    }
}

/// Behind the button in Control Center: opens the app, ready for a sentence. A control may open its app only through
/// an OpenIntent, and that needs a place to open.
struct AskIntent: OpenIntent {
    enum Place: String, AppEnum {
        case start
        static var typeDisplayRepresentation: TypeDisplayRepresentation { "Screen" }
        static var caseDisplayRepresentations: [Place: DisplayRepresentation] { [.start: "Start"] }
    }

    static let title: LocalizedStringResource = "Open the Agent"
    static var isDiscoverable: Bool { false }
    static var allowedExecutionTargets: IntentExecutionTargets { .main }
    @Parameter(title: "Screen", default: .start) var target: Place

    @MainActor func perform() async throws -> some IntentResult { .result() }
}

/// What Siri says when it can't be done.
enum IntentTrouble: Error, CustomLocalizedStringResourceConvertible {
    case notReady, unknownShortcut, nothingSaid, needsWords(String)

    var localizedStringResource: LocalizedStringResource {
        switch self {
        case .notReady: "The agent isn't set up yet. Open the app first."
        case .unknownShortcut: "This shortcut has been deleted."
        case .nothingSaid: "Say what you want done."
        case .needsWords(let blank): "Something has to go into “\(blank)”."
        }
    }
}

#if !WIDGET_EXTENSION
import PhoneKit

extension AgentDoor {
    func saved() async -> [SavedShortcut] {
        // iOS may ask right after it has started the app.
        _ = try? await ready(within: .seconds(3))
        return shortcuts.map { SavedShortcut(id: $0.id, name: $0.name, icon: $0.icon, sentence: $0.sentence) }
    }

    /// "who=Mum; text=I'm home", or just the words when only one blank is open.
    func values(from words: String?, for id: String) async throws -> [String: String] {
        guard let words, !words.isEmpty else { return [:] }
        return FillIn.read(words, only: try await missing(id, [:])?.name)
    }

    static func explained(_ work: @MainActor () async throws -> Void) async throws {
        do { try await work() } catch let trouble as Trouble {
            switch trouble.kind {
            case .notReady: throw IntentTrouble.notReady
            case .unknownShortcut: throw IntentTrouble.unknownShortcut
            case .nothingSaid: throw IntentTrouble.nothingSaid
            case .needsWords(let blank): throw IntentTrouble.needsWords(blank)
            }
        }
    }
}
#endif
