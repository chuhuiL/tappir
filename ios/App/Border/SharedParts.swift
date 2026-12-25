import Foundation
import PhoneAgentShared
import UIKit

/// The one file that names the Kotlin classes behind the interfaces of the contract. Everything else in `ios` knows
/// only the interfaces.
@MainActor struct SharedParts {
    let agent: (any Agent)?
    let shortcuts: (any ShortcutStore)?
    let screen: UIViewController

    static func make(_ host: PhoneHost) -> SharedParts {
        // To be connected when the shared core has its agent; see `PhoneHost` for what Swift brings along.
        SharedParts(agent: nil, shortcuts: nil, screen: MainViewControllerKt.mainViewController())
    }

    /// The loop alone, with a brain from Swift. For the test that crosses the border in both directions.
    static func loop(driver: any PhoneDriver, brain: any Brain, files: any TextFiles) -> (any Agent)? { nil }
}
