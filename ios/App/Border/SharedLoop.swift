import PhoneAgentShared

/// The loop of the shared core with a brain from Swift, for the test that crosses the border in both directions.
@MainActor enum SharedLoop {
    static func make(driver: any PhoneDriver, brain: any Brain, files: any TextFiles) -> (any Agent)? {
        IosShell.companion.loop(driver: driver, brain: brain, files: files)
    }
}
