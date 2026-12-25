import AppIntents

/// These appear in Spotlight, Siri, the Action button and the Shortcuts app by themselves, one entry for each saved
/// shortcut. The phrases in Chinese are in AppShortcuts.strings.
struct AppShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: RunShortcutIntent(),
                    phrases: ["Run \(\.$shortcut) with \(.applicationName)", "\(\.$shortcut) with \(.applicationName)", "Run a shortcut with \(.applicationName)"],
                    shortTitle: "Run a Saved Shortcut", systemImageName: "bolt.fill")
        AppShortcut(intent: StartTaskIntent(),
                    phrases: ["Ask \(.applicationName)", "Start a task with \(.applicationName)"],
                    shortTitle: "Start a Task", systemImageName: "text.bubble.fill")
        AppShortcut(intent: StopIntent(),
                    phrases: ["Stop \(.applicationName)"],
                    shortTitle: "Stop", systemImageName: "stop.fill")
    }
    static let shortcutTileColor: ShortcutTileColor = .blue
}
