import PhoneAgentShared
import PhoneKit
import SwiftUI
import UIKit

@main struct PhoneAgentApp: App {
    // Siri or Apple Shortcuts may start the app without a window, so the agent is built here and not in a view.
    private let shell = Shell.shared

    var body: some Scene {
        WindowGroup { RootView(shell: shell) }
    }
}

/// Builds the app once and connects its parts.
@MainActor @Observable final class Shell {
    static let shared = Shell()

    @ObservationIgnored let host = PhoneHost()
    @ObservationIgnored let screen: UIViewController
    @ObservationIgnored private let live = LiveStatus()
    private(set) var status = TaskStatus()

    private init() {
        let parts = SharedParts.make(host)
        screen = parts.screen
        let door = AgentDoor.shared
        door.onStatus.append { [weak self] status in
            guard let self else { return }
            self.status = status
            self.live.show(status)
            #if DEVICE_LINK
            self.host.desk.follow(status)
            #endif
        }
        // Siri, Spotlight and the Shortcuts app learn the names of new shortcuts.
        door.onShortcuts = { AppShortcuts.updateAppShortcutParameters() }
        if let agent = parts.agent { door.open(agent: agent, shortcuts: parts.shortcuts) }
        NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { parts.cameToFront() }
        }
    }
}

struct RootView: View {
    let shell: Shell

    var body: some View {
        ZStack {
            SharedScreen(controller: shell.screen).ignoresSafeArea()
            // While the agent works, you watch its phone. Questions and results are shown by the shared screens.
            if let practice = shell.host.practice, shell.status.running, !shell.status.needsOwner {
                PracticePhone(link: practice, status: shell.status) { AgentDoor.shared.stop() }
                    .transition(.move(edge: .bottom))
            }
        }
        .animation(.default, value: shell.status.running && !shell.status.needsOwner)
    }
}

private struct SharedScreen: UIViewControllerRepresentable {
    let controller: UIViewController
    func makeUIViewController(context: Context) -> UIViewController { controller }
    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
