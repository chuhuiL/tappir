import PhoneAgentShared
import UIKit

/// The one file that names the Kotlin classes behind the interfaces. The rest of the app knows only the interfaces.
@MainActor struct SharedParts {
    let agent: (any Agent)?
    let shortcuts: (any ShortcutStore)?
    let screen: UIViewController

    /// `host` brings the phone, the files, the key store, the file picker and the way to the settings.
    static func make(_ host: PhoneHost) -> SharedParts {
        SharedParts(agent: nil, shortcuts: nil, screen: MainViewControllerKt.mainViewController())
    }
}
