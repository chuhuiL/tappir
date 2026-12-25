// After PallavAg/mobile-dive, iOS/App/{FlightDriver,FlightModel,FlightFault}.swift, 761c0b7, Apache-2.0. Rewritten; its error numbers are kept.
import CPhoneLink
import Foundation

/// The small types that the vendored files expect, written for this app.

enum FlightProgress { case looking, again, searching }

/// What the search for the pairing service established, apart from any one try.
struct FlightFinding {
    var last = FlightAttempt.at(.dial, .timeout)
    var cellularOnly = false
    var searched = false
    var answeredForAll = false
    var localNetworkDenied = false
    var developerMode: Bool?
}

/// One connection attempt. It holds the open device until `take` hands it to DeviceLink.
final class FlightDriver: @unchecked Sendable {
    struct Sweep: Sendable { var port: UInt16?; var tried = 0, milliseconds = 0; var answeredForAll = false }

    private let queue = DispatchQueue(label: "phone.opening", qos: .userInitiated)
    private let stop: UnsafeMutablePointer<UInt8>
    private var device: OpaquePointer?

    /// `stop` belongs to DeviceLink and outlives every attempt.
    init(stop: UnsafeMutablePointer<UInt8>) { self.stop = stop }
    deinit { if let device { rr_device_close(device) } }
    func fresh() -> FlightDriver { FlightDriver(stop: stop) }

    private func run<T: Sendable>(_ work: @escaping @Sendable () -> T) async -> T {
        await withCheckedContinuation { reply in queue.async { reply.resume(returning: work()) } }
    }

    func open(_ pairing: Data, port: UInt16) async -> FlightAttempt {
        await run { [self] in
            var result = FlightReach()
            device = pairing.withUnsafeBytes { flight_reach_open(port, $0.bindMemory(to: UInt8.self).baseAddress, $0.count, stop, &result) }
            // An unknown number means that the library is newer than this file.
            let attempt = FlightAttempt.at(FlightStage(rawValue: result.stage) ?? .done, FlightCause(rawValue: result.cause) ?? .internalError,
                                           port: port, ms: Int(result.total_ms))
            if device == nil, attempt.opening == .ready { return .at(.done, .internalError, port: port) }
            return attempt
        }
    }

    func sweep(skipping ports: [UInt16]) async -> Sweep {
        await run { [self] in
            var stats = FlightSweep()
            let port = ports.withUnsafeBufferPointer { flight_reach_sweep($0.baseAddress, $0.count, 32000, stop, &stats) }
            return Sweep(port: port == 0 ? nil : port, tried: Int(stats.tried), milliseconds: Int(stats.total_ms), answeredForAll: stats.silent > 48)
        }
    }

    /// 1: ready. 2: Apple's developer image is missing.
    func imageState() async -> Int32 { await run { [self] in device.map { flight_image_probe($0) } ?? 0 } }

    func take() async -> OpaquePointer? { await run { [self] in defer { device = nil }; return device } }

    func close() async { await run { [self] in if let device { rr_device_close(device); self.device = nil } } }
}

enum PairingWords {
    static var appName: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? "Phone" }
    static var title: String { String(localized: "Pairing this iPhone") }
    static var `where`: String { String(localized: "Settings › Privacy & Security › Developer Mode") }
    static var done: String { String(localized: "Paired") }
    static var back: String { String(localized: "Go back to the app") }
}

/// Why this iPhone can't be controlled, and what its owner can do about it. The numbers are those of mobile-dive, so
/// that its troubleshooting guide helps here too.
struct FlightFault: Error, LocalizedError, Equatable {
    let code: Int
    let title: String.LocalizationValue
    let help: String.LocalizationValue
    var trace: String?

    init(_ code: Int, _ title: String.LocalizationValue, _ help: String.LocalizationValue) {
        self.code = code; self.title = title; self.help = help
    }
    static func == (a: Self, b: Self) -> Bool { a.code == b.code }
    /// Apple's error number for the report. Never its text.
    func traced(_ text: String) -> Self { var copy = self; copy.trace = text; return copy }

    var words: (title: String, help: String) { (String(localized: title), String(localized: help)) }
    var errorDescription: String? { words.title + "\n" + words.help + " (P\(code)" + (trace.map { ", " + $0 } ?? "") + ")" }

    static let localNetwork = Self(10, "Allow access to the local network", "Turn on Local Network for this app in Settings, then try again.")
    static let pairWiFi = Self(11, "Join a Wi-Fi network", "iOS pairs over Wi-Fi only. The network needs no internet; another phone's hotspot works.")
    static let pairTimeout = Self(12, "Nothing was confirmed in time", "Tap Pair, then go straight to Settings › Privacy & Security › Developer Mode and choose this app. If Developer Mode isn't listed, wait 10 seconds and open Settings again.")
    static let pairDeclined = Self(13, "The pairing was not finished", "Try once more. If it fails again, restart the iPhone.")
    static let pairLocked = Self(14, "Keep the iPhone unlocked", "Unlock it and pair again.")
    static let pairSaved = Self(15, "Pair this iPhone", "There is no pairing yet, or it can't be read any more.")
    static let pairSetup = Self(16, "Pairing could not start", "Close the app, open it again and retry.")
    static let vpnPermission = Self(20, "Allow the local VPN", "iOS asks once. It only leads back to this iPhone; nothing leaves it.")
    static let vpnStart = Self(21, "The local VPN did not start", "Turn off other VPNs and try again.")
    static let vpnLost = Self(22, "The local VPN has stopped", "Another VPN may have taken its place. Try again.")
    static let vpnStop = Self(23, "The local VPN does not stop", "Turn it off in Settings › VPN.")
    static let cellular = Self(30, "Start without cellular data", "iOS opens this link only while cellular is not the only network. Turn on Airplane Mode for a moment or join Wi-Fi.")
    static let notFound = Self(31, "iOS does not answer", "Check that Developer Mode is on, then restart the iPhone.")
    static let occupied = Self(32, "Another VPN answers instead", "Turn it off and try again.")
    static let pairingRejected = Self(33, "Pair again", "iOS no longer knows this pairing. That happens after a change of the passcode or an update.")
    static let identity = Self(34, "That was another device", "Turn off other VPNs and try again.")
    static let verification = Self(35, "The pairing check got stuck", "Try again. If it stays, restart the iPhone.")
    static let tunnel = Self(36, "The connection got stuck", "Try again. If it stays, restart the iPhone.")
    static let services = Self(37, "The controls of iOS did not answer", "Try again. If it stays, restart the iPhone.")
    static let locked = Self(38, "Unlock the iPhone", "The link opens only while it is unlocked.")
    static let internalProblem = Self(39, "Something went wrong in the app", "Close it, open it again and retry.")
    static let developerMode = Self(40, "Turn on Developer Mode", "Settings › Privacy & Security › Developer Mode. The iPhone restarts once.")
    static let imageMissing = Self(48, "Apple's developer files are missing", "This app does not install them yet. Connect the iPhone once to a Mac with Xcode, or on a PC run: pymobiledevice3 mounter auto-mount")

    /// The most useful cause. Developer Mode comes first, because everything after it can follow from it.
    static func opening(_ finding: FlightFinding) -> Self {
        let opening = finding.last.opening
        if finding.developerMode == false || opening == .developerMode { return .developerMode }
        switch opening {
        case .pairing: return .pairingRejected
        case .identity: return .identity
        case .locked: return .locked
        case .verification: return .verification
        case .listener, .transport: return .tunnel
        case .discovery: return .services
        case .refused, .unreachable, .timeout, .silent:
            if finding.cellularOnly { return .cellular }
            if finding.answeredForAll { return .occupied }
            return finding.localNetworkDenied && !finding.searched ? .localNetwork : .notFound
        case .developerMode, .ready, .local, .stopped: return .internalProblem
        }
    }
}
