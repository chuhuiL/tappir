import ActivityKit
import SwiftUI

struct TaskActivity: ActivityAttributes {
    typealias ContentState = TaskStatus
    let startedAt: Date
}

extension TaskStatus {
    var words: LocalizedStringKey {
        switch kind {
        case .idle: "Ready"
        case .working: "Working…"
        case .checking: "Checking the result…"
        case .asking: "Needs your answer"
        case .handedOver: "Your turn"
        case .paused: "Paused"
        case .done: "Done"
        case .unsure: "Probably done. Please check."
        case .notDone: "Not finished"
        case .stopped: "Stopped"
        }
    }

    var symbol: String {
        switch kind {
        case .idle, .working: "wand.and.stars"
        case .checking: "magnifyingglass"
        case .asking: "questionmark.circle.fill"
        case .handedOver: "hand.tap.fill"
        case .paused: "pause.circle.fill"
        case .done: "checkmark.circle.fill"
        case .unsure: "eye.circle.fill"
        case .notDone: "xmark.circle.fill"
        case .stopped: "stop.circle.fill"
        }
    }
}
