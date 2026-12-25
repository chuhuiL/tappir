import EventKit
import EventKitUI
import PhoneKit
import UIKit

/// Shows a direct page. False when iOS doesn't allow it, which is always so while another app is in front.
@MainActor enum PageOpener {
    static func show(_ action: DirectPages.Action) async -> Bool {
        guard UIApplication.shared.applicationState == .active else { return false }
        switch action {
        case .open(let url): return await UIApplication.shared.open(url)
        case .copy(let text):
            UIPasteboard.general.string = text
            return true
        case .event(let event): return edit(event)
        }
    }

    /// Apple's own form for a new entry. It needs no permission, and only the owner can save it.
    private static func edit(_ page: DirectPages.Event) -> Bool {
        let store = EKEventStore()
        let event = EKEvent(eventStore: store)
        event.title = page.title
        event.location = page.place.isEmpty ? nil : page.place
        event.notes = page.note.isEmpty ? nil : page.note
        // Not the calendar of the phone: in the Buddhist one, 2026 was half a millennium ago.
        let calendar = Calendar(identifier: .gregorian)
        let start = page.start.flatMap(calendar.date(from:)) ?? .now
        let end = page.end.flatMap(calendar.date(from:))
        event.isAllDay = page.allDay
        event.startDate = start
        // An hour is what the Calendar app would suggest. An end before the start is a misread one.
        event.endDate = end.flatMap { $0 >= start ? $0 : nil } ?? (page.allDay ? start : start.addingTimeInterval(3600))
        let form = EKEventEditViewController()
        form.eventStore = store
        form.event = event
        form.editViewDelegate = Closer.shared
        return present(form)
    }

    @discardableResult static func present(_ controller: UIViewController) -> Bool {
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first { $0.activationState != .unattached }
        guard var top = scene?.keyWindow?.rootViewController else { return false }
        while let next = top.presentedViewController { top = next }
        top.present(controller, animated: true)
        return true
    }

    private final class Closer: NSObject, EKEventEditViewDelegate {
        static let shared = Closer()
        func eventEditViewController(_ controller: EKEventEditViewController, didCompleteWith action: EKEventEditViewAction) {
            controller.dismiss(animated: true)
        }
    }
}
