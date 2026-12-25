package dev.phoneagent.core.loop

/** Every limit of one task in one place. These are design values, tuned on a mock phone, not laws. */
data class Limits(
    /** From here on the task goes on only while there is progress. */
    val steps: Int = 40,
    val hardSteps: Int = 80,
    /** The same two for a small on-device model. */
    val smallSteps: Int = 15,
    val smallHardSteps: Int = 30,
    /** Work without a word from the owner. */
    val workMs: Long = 5 * 60_000,
    /** Steps without progress: warn the model, then end. */
    val stallWarning: Int = 10,
    val stallEnd: Int = 20,
    /** Moves that were refused or did nothing, in one go. */
    val failures: Int = 12,
    /** Questions the model may ask in one task. */
    val questions: Int = 2,
    /** How long a dead element is taken away. It must come back: the phone may simply have lost two taps. */
    val banSteps: Int = 4,
    val brainTries: Int = 5,
    val badAnswers: Int = 3,
    /** One model call. A small model on a phone is slow, so this is generous. */
    val brainMs: Long = 180_000,
    val answerMs: Long = 90_000,
    val handOverMs: Long = 5 * 60_000,
    val resumeMs: Long = 3 * 60_000,
)
