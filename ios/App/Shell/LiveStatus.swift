import ActivityKit
import Foundation

/// Keeps the Live Activity in step with the task. It can be started from the app or from an intent that iOS runs for
/// the owner; anywhere else iOS refuses, and the task goes on without one.
@MainActor final class LiveStatus {
    private var activity: Activity<TaskActivity>?
    private var last: Task<Void, Never>?

    init() {
        // A process that was killed can't end its own.
        for old in Activity<TaskActivity>.activities { Task { await old.end(nil, dismissalPolicy: .immediate) } }
    }

    func show(_ status: TaskStatus) {
        // Without news for two minutes iOS marks it as out of date.
        let content = ActivityContent(state: status, staleDate: .now.addingTimeInterval(120))
        guard let activity else {
            guard status.running, ActivityAuthorizationInfo().areActivitiesEnabled else { return }
            activity = try? Activity.request(attributes: TaskActivity(startedAt: .now), content: content, pushType: nil)
            return
        }
        // One after the other, or an old step could overwrite a newer one.
        let before = last
        if status.running {
            let alert: AlertConfiguration? = status.needsOwner && !activity.content.state.needsOwner
                ? AlertConfiguration(title: "Needs you", body: "The task waits for your answer.", sound: .default) : nil
            last = Task {
                await before?.value
                await activity.update(content, alertConfiguration: alert)
            }
        } else {
            self.activity = nil
            last = Task {
                await before?.value
                await activity.end(content, dismissalPolicy: .after(.now.addingTimeInterval(60)))
            }
        }
    }
}
