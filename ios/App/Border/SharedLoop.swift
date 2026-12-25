import PhoneAgentShared

/// The loop of the shared core with a brain from Swift, for the test that crosses the border in both directions.
@MainActor enum SharedLoop {
    /// Nil until the shared core has its loop. LoopTests fail as long as that is so.
    static func make(driver: any PhoneDriver, brain: any Brain, files: any TextFiles) -> (any Agent)? { nil }
}
