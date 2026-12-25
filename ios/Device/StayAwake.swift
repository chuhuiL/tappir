import AVFoundation

/// iOS freezes an app as soon as another one is in front, and the agent works in other apps. While a task runs, this
/// plays silence next to whatever the owner listens to, which keeps the app running. Off as soon as the task ends.
@MainActor final class StayAwake {
    private var engine: AVAudioEngine?
    private var observer: (any NSObjectProtocol)?
    var running: Bool { engine != nil }

    func begin() {
        guard engine == nil else { return }
        let next = AVAudioEngine()
        let silence = AVAudioSourceNode { _, _, _, buffers in
            for buffer in UnsafeMutableAudioBufferListPointer(buffers) { memset(buffer.mData, 0, Int(buffer.mDataByteSize)) }
            return noErr
        }
        next.attach(silence)
        next.connect(silence, to: next.mainMixerNode, format: nil)
        engine = next
        play()
        // A phone call or an alarm stops the engine. Start again when it is over.
        observer = NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
            guard let type = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt, type == AVAudioSession.InterruptionType.ended.rawValue else { return }
            MainActor.assumeIsolated { self?.play() }
        }
    }

    private func play() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, options: .mixWithOthers)
        try? session.setActive(true)
        engine?.prepare()
        try? engine?.start()
    }

    func end() {
        engine?.stop()
        engine = nil
        if let observer { NotificationCenter.default.removeObserver(observer) }
        observer = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}
