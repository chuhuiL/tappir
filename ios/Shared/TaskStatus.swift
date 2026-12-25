import Foundation

/// What the Lock Screen may know about a task: how it is going and how many steps it took. Never what was said or
/// what is on the screen, because anyone can read a Lock Screen.
struct TaskStatus: Codable, Hashable, Sendable {
    enum Kind: String, Codable, Sendable {
        case idle, working, asking, handedOver, paused, checking
        case done, unsure, notDone, stopped
    }

    var kind = Kind.idle
    var steps = 0

    var running: Bool {
        switch kind {
        case .working, .asking, .handedOver, .paused, .checking: true
        case .idle, .done, .unsure, .notDone, .stopped: false
        }
    }
    var needsOwner: Bool { kind == .asking || kind == .handedOver }
}
