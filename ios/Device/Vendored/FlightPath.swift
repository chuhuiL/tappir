// Shortened from PallavAg/mobile-dive, iOS/App/FlightPath.swift, 761c0b7, Apache-2.0. Changed: it keeps no report.
import Foundation
import Network
import OSLog

/// Which network the phone is on, and a log of the steps while a link is opened. Fixed words and numbers only: no
/// addresses, names or anything the owner typed.
@MainActor final class FlightPath {
    enum Kind: String { case wifi, cellular, other, offline, unknown }

    private static let log = Logger(subsystem: Bundle.main.bundleIdentifier ?? "", category: "link")
    // With a VPN on, the default path can hide the interface underneath it.
    private let monitor = NWPathMonitor(), wifi = NWPathMonitor(requiredInterfaceType: .wifi), cell = NWPathMonitor(requiredInterfaceType: .cellular)
    private var online = (any: false, wifi: false, cell: false)
    private(set) var kind: Kind = .unknown

    init() {
        watch(monitor) { $0.any = $1 }
        watch(wifi) { $0.wifi = $1 }
        watch(cell) { $0.cell = $1 }
    }

    private func watch(_ source: NWPathMonitor, _ apply: @escaping @MainActor (inout (any: Bool, wifi: Bool, cell: Bool), Bool) -> Void) {
        source.pathUpdateHandler = { [weak self] path in
            let up = path.status == .satisfied
            Task { @MainActor [weak self] in
                guard let self else { return }
                apply(&self.online, up)
                self.kind = self.online.wifi ? .wifi : self.online.cell ? .cellular : self.online.any ? .other : .offline
            }
        }
        source.start(queue: .main)
    }

    func mark(_ stage: String, _ mask: Int = -3, note: String? = nil) {
        Self.log.notice("\(stage, privacy: .public) \(self.kind.rawValue, privacy: .public) \(mask) \(note ?? "", privacy: .public)")
    }
    func fact(_ name: String, _ value: String) { mark(name, note: value) }
    func close() { [monitor, wifi, cell].forEach { $0.cancel() } }
}
