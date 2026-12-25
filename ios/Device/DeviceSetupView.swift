import SwiftUI
import UIKit

/// Pairing with this iPhone, and one look to see whether it works.
struct DeviceSetupView: View {
    let desk: DeviceDesk
    @Environment(\.dismiss) private var dismiss

    static func controller(_ desk: DeviceDesk) -> UIViewController { UIHostingController(rootView: DeviceSetupView(desk: desk)) }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text("Experimental. The agent controls this iPhone through the developer services of iOS 27. It needs Developer Mode, a pairing you confirm in Settings, and a local VPN that leads back to this iPhone.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                Section {
                    switch desk.stage {
                    case .notPaired: Label("Not paired yet", systemImage: "iphone.slash")
                    case .pairing: Label("Now go to Settings › Privacy & Security › Developer Mode and choose this app.", systemImage: "arrow.up.forward.app")
                    case .connecting: Label("Connecting…", systemImage: "point.3.connected.trianglepath.dotted")
                    case .ready: Label("It works", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
                    case .unknown: Label("Paired. Not checked yet.", systemImage: "questionmark.circle")
                    case .failed(let title, let help):
                        VStack(alignment: .leading, spacing: 6) {
                            Label { Text(verbatim: title) } icon: { Image(systemName: "exclamationmark.triangle.fill") }.foregroundStyle(.orange)
                            Text(verbatim: help).font(.footnote)
                        }
                    }
                }
                Section {
                    if desk.stage == .pairing { Button("Cancel", role: .cancel) { desk.cancelPairing() } } else {
                        Button("Pair this iPhone") { desk.pair() }
                        Button("Check the connection") { Task { await desk.check() } }.disabled(desk.stage == .notPaired || desk.stage == .connecting)
                    }
                } footer: {
                    Text("Typing goes through the clipboard: what you copied before is replaced.")
                }
            }
            .navigationTitle("Control this iPhone")
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }
}
