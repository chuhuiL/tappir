import PhoneAgentShared
import PhoneKit
import UIKit
import UniformTypeIdentifiers

/// Everything the shared core gets from the iPhone around it. The names are the ones Kotlin will ask for, so that a
/// Kotlin interface can be put on top without touching this file.
@MainActor final class PhoneHost: NSObject {
    let phone: KotlinPhone
    let files: KotlinFiles
    private let keys = KeyVault("keys")
    /// The practice phone, in builds that can't control the real one.
    let practice: DemoLink?
    #if DEVICE_LINK
    let desk = DeviceDesk()
    #endif

    private var picked: CheckedContinuation<String?, Never>?

    override init() {
        let folder = URL.applicationSupportDirectory.appending(path: "agent", directoryHint: .isDirectory)
        files = KotlinFiles(FolderFiles(root: folder))
        #if DEVICE_LINK
        practice = nil
        phone = KotlinPhone(link: desk.link, pages: DirectPages.all, show: PageOpener.show)
        #else
        // Nothing here leaves the practice phone, so it opens no other app either.
        let demo = DemoLink(phone: DemoPhone(language: PhoneHost.chinese ? .zh : .en)) { screen in await PagePainter.picture(of: screen) }
        practice = demo
        phone = KotlinPhone(link: demo)
        #endif
        super.init()
        #if !DEVICE_LINK
        Task { try? await demo.connect() }
        #endif
        NotificationCenter.default.addObserver(self, selector: #selector(locked), name: UIApplication.protectedDataWillBecomeUnavailableNotification, object: nil)
    }

    static var chinese: Bool { Locale.preferredLanguages.first?.hasPrefix("zh") == true }

    @objc private func locked() { phone.report(.phoneLocked) }

    // MARK: For Kotlin

    var driver: any PhoneDriver { phone }
    var textFiles: any TextFiles { files }
    var chinese: Bool { Self.chinese }
    var bundleId: String { Bundle.main.bundleIdentifier ?? "" }
    var appName: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? Bundle.main.object(forInfoDictionaryKey: "CFBundleName") as? String ?? "" }
    /// The practice phone needs no pairing.
    var ready: Bool {
        #if DEVICE_LINK
        return desk.paired
        #else
        return true
        #endif
    }

    func hasKey(brainId: String) -> Bool { keys.has(brainId) }
    func key(brainId: String) -> String? { try? keys.text(brainId) }
    /// Nil removes the key. False when the Keychain refused.
    func putKey(brainId: String, key: String?) -> Bool {
        do { try keys.write(brainId, key.map { Data($0.utf8) }) } catch { return false }
        return true
    }

    /// The place where the owner can do a step of the setup.
    func openSetup(step: SetupStepId) {
        #if DEVICE_LINK
        if step == .pairing || step == .control { return present(DeviceSetupView.controller(desk)) }
        #endif
        let address = step == .notifications ? UIApplication.openNotificationSettingsURLString : UIApplication.openSettingsURLString
        if let url = URL(string: address) { UIApplication.shared.open(url) }
    }

    /// Offers a text as a file: to Messages, AirDrop, Files.
    func share(text: String, name: String) {
        let safe = name.components(separatedBy: CharacterSet(charactersIn: "/\\:?%*|\"<>\n")).joined(separator: "-")
        let url = FileManager.default.temporaryDirectory.appending(path: (safe.isEmpty ? "shortcut" : safe) + ".json")
        guard (try? Data(text.utf8).write(to: url, options: .atomic)) != nil else { return }
        let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        sheet.completionWithItemsHandler = { _, _, _, _ in try? FileManager.default.removeItem(at: url) }
        present(sheet)
    }

    /// The text of a file the owner picks. Nil when they change their mind or it is no small text file.
    func pickText() async throws -> String? {
        picked?.resume(returning: nil)
        return await withCheckedContinuation { reply in
            picked = reply
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.json, .plainText], asCopy: true)
            picker.delegate = self
            guard present(picker) else { return answer(nil) }
        }
    }

    private func answer(_ text: String?) {
        picked?.resume(returning: text)
        picked = nil
    }

    @discardableResult private func present(_ controller: UIViewController) -> Bool { PageOpener.present(controller) }
}

extension PhoneHost: UIDocumentPickerDelegate {
    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        // Nobody writes a shortcut of a megabyte by accident.
        guard let url = urls.first, let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize, size < 1_000_000 else { return answer(nil) }
        answer(try? String(contentsOf: url, encoding: .utf8))
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) { answer(nil) }
}

/// Every member that Kotlin asks for is above, with the same names.
extension PhoneHost: @preconcurrency IosHost {}
