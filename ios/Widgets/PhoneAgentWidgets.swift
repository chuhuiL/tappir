import AppIntents
import SwiftUI
import WidgetKit

@main struct PhoneAgentWidgets: WidgetBundle {
    var body: some Widget {
        TaskLiveActivity()
        AskControl()
        ShortcutControl()
    }
}

struct TaskLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: TaskActivity.self) { context in
            HStack(spacing: 14) {
                Image(systemName: context.state.symbol).font(.title)
                StatusText(status: context.state)
                Spacer()
                if context.state.running { StopButton() }
            }
            .padding()
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) { StatusText(status: context.state).padding(.leading, 8) }
                DynamicIslandExpandedRegion(.trailing) { if context.state.running { StopButton() } }
            } compactLeading: {
                Image(systemName: context.state.symbol)
            } compactTrailing: {
                Text(context.state.steps, format: .number).monospacedDigit()
            } minimal: {
                Image(systemName: context.state.symbol)
            }
        }
    }
}

private struct StatusText: View {
    let status: TaskStatus
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(status.words).font(.headline)
            if status.steps > 0 { Text("Step \(status.steps)").font(.subheadline).foregroundStyle(.secondary).monospacedDigit() }
        }
    }
}

private struct StopButton: View {
    var body: some View {
        Button(intent: StopIntent()) { Label("Stop", systemImage: "stop.fill").font(.headline) }
            .buttonStyle(.borderedProminent).tint(.red)
    }
}

struct AskControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "ask") {
            ControlWidgetButton(action: AskIntent()) { Label("Start a Task", systemImage: "wand.and.stars") }
        }
        .displayName("Start a Task")
        .description("Opens the agent, ready for a sentence.")
    }
}

/// One tap in Control Center, on the Lock Screen or on the Action button runs the shortcut chosen here.
struct ShortcutControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        AppIntentControlConfiguration(kind: "shortcut", intent: ChooseShortcut.self) { choice in
            ControlWidgetButton(action: RunShortcutIntent(choice.shortcut)) {
                Label { choice.shortcut.map { Text(verbatim: $0.name) } ?? Text("Choose a shortcut") } icon: { Image(systemName: "bolt.fill") }
            }
        }
        .displayName("Run a Saved Shortcut")
        .description("Does a task again that worked before.")
        .promptsForUserConfiguration()
    }
}

struct ChooseShortcut: ControlConfigurationIntent {
    static let title: LocalizedStringResource = "Choose a Shortcut"
    static var isDiscoverable: Bool { false }
    @Parameter(title: "Shortcut") var shortcut: SavedShortcut?
}
