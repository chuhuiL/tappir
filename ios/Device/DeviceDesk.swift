import CPhoneLink
import Foundation
import PhoneDevice
import PhoneKit
import UIKit

/// Everything around the link to the real iPhone: the pairing, the way back to this phone, and staying awake.
///
/// NOT TRIED ON A PHONE YET.
@MainActor @Observable final class DeviceDesk {
    enum Stage: Equatable {
        case unknown, notPaired, pairing, connecting, ready
        case failed(title: String, help: String)
    }

    private(set) var stage = Stage.unknown
    @ObservationIgnored private(set) var link: DeviceLink!
    @ObservationIgnored private let vault = KeyVault("pairing")
    @ObservationIgnored private let awake = StayAwake()
    @ObservationIgnored private var route: RecoveryTunnel?
    /// The last route on its way out. iOS runs one VPN at a time, so the next one waits for it.
    @ObservationIgnored private var leaving: Task<Void, Never>?
    @ObservationIgnored private var renewal: Task<Void, Never>?
    @ObservationIgnored private var host: SelfPair?

    init() {
        link = DeviceLink(homeName: String(localized: "Home Screen"), shrink: Pictures.shrink, digest: Pictures.digest) { [weak self] flag in
            guard let self else { throw LinkFault(.notConnected, "closed") }
            return try await self.open(flag)
        }
        stage = paired ? .unknown : .notPaired
    }

    var paired: Bool { vault.has("self") }

    // MARK: Pairing

    /// iOS 27 lets an app pair with the phone it runs on. The owner confirms it in Settings.
    func pair() {
        guard host == nil else { return }
        stage = .pairing
        let next = SelfPair()
        host = next
        next.start { [weak self] result in
            guard let self else { return }
            self.host = nil
            do {
                try self.vault.write("self", try result.get())
                self.stage = .unknown
            } catch is CancellationError {
                self.stage = self.paired ? .unknown : .notPaired
            } catch { self.show(error) }
        }
    }

    func cancelPairing() { host?.cancel() }

    // MARK: Connection

    /// Opens the link and looks once. Nothing is touched.
    func check() async {
        stage = .connecting
        do {
            try await link.connect()
            _ = try await link.look(withPicture: true)
            stage = .ready
        } catch { show(error) }
        // Checked in the middle of a task, the link belongs to the task.
        if !awake.running { await hangUp() }
    }

    private func show(_ error: any Error) {
        if case .failed = stage, error is LinkFault { return }   // `open` has said more about it
        if error is CancellationError || (error as? LinkFault)?.kind == .stopped { stage = paired ? .unknown : .notPaired }
        else if let fault = error as? FlightFault { stage = .failed(title: fault.words.title, help: fault.words.help + " (P\(fault.code))") }
        else { stage = .failed(title: String(localized: "It didn't work"), help: error.localizedDescription) }
    }

    /// Called by DeviceLink for each new connection.
    private func open(_ flag: UnsafeMutablePointer<UInt8>) async throws -> OpaquePointer {
        await dropRoute()
        stage = .connecting
        do {
            guard let pairing = try vault.read("self") else { throw FlightFault.pairSaved }
            let route = RecoveryTunnel()
            let connector = FlightConnector(route: route, driver: FlightDriver(stop: flag), path: FlightPath(), host: .init(
                check: { if flag.pointee != 0 { throw CancellationError() }; try Task.checkCancellation() },
                waitActive: { limit in
                    // iOS opens the tunnel only for an app in front.
                    let end = ContinuousClock.now + .seconds(limit)
                    while UIApplication.shared.applicationState != .active {
                        guard ContinuousClock.now < end else { throw FlightFault.tunnel }
                        try await Task.sleep(for: .milliseconds(100))
                    }
                },
                say: { _ in },
                // The connector may replace a route that got stuck. Whatever happens next, the new one has to be closed.
                renewed: { [weak self] route, _ in self?.route = route }))
            self.route = route
            try await route.start(service: FlightPort.remembered() ?? FlightPort.usual)
            try await connector.open(pairing)
            if await connector.driver.imageState() == 2 { throw FlightFault.imageMissing }
            guard let device = await connector.driver.take() else { throw FlightFault.internalProblem }
            // The way back to this phone closes by itself when nobody asks for 15 minutes.
            renewal = Task { [weak self] in
                while !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(60))
                    _ = await self?.route?.progress()
                }
            }
            stage = .ready
            return device
        } catch {
            await dropRoute()
            show(error)
            throw LinkFault(error is CancellationError ? .stopped : .notSetUp, error.localizedDescription)
        }
    }

    private func hangUp() async {
        let mine = route
        await link.close()
        // The next task may have opened its own route by now.
        if route === mine { await dropRoute() }
    }

    private func dropRoute() async {
        renewal?.cancel()
        renewal = nil
        if let old = route {
            route = nil
            leaving = Task { [leaving] in
                await leaving?.value
                _ = await old.close()
            }
        }
        await leaving?.value
    }

    /// One connection per task: the owner's own VPN comes back when the task is over.
    func follow(_ status: TaskStatus) {
        if status.running { awake.begin() } else if awake.running {
            awake.end()
            // Not when the next task has begun meanwhile: it goes on with the same connection.
            Task { if !awake.running { await hangUp() } }
        }
    }
}
