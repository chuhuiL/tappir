import PhoneAgentShared
import UIKit

/// The one file that names the Kotlin classes behind the interfaces. The rest of the app knows only the interfaces.
@MainActor struct SharedParts {
    let agent: (any Agent)?
    let shortcuts: (any ShortcutStore)?
    let screen: UIViewController

    /// Called when the app comes to the front: offers to go on with a task that was cut off.
    let cameToFront: () -> Void

    /// `host` brings the phone, the files, the key store, the file picker and the way to the settings.
    static func make(_ host: PhoneHost) -> SharedParts {
        let shell = IosShell(host: host)
        return SharedParts(
            agent: shell.agent, shortcuts: shell.shortcuts,
            screen: MainViewControllerKt.mainViewController(ports: shell.ports, past: shell.past),
            cameToFront: { shell.cameToFront() })
    }
}
