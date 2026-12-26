package app.tappir.voice

import app.tappir.core.contract.Wake

/** What the microphone is needed for, from everything that has a say in it. */
data class Around(
    val wake: Wake,
    val screenOn: Boolean,
    /** Without the control permission no task can start, so there is nothing to listen for. */
    val canAct: Boolean,
    /** The owner is writing into the card that asks for a sentence. */
    val typing: Boolean,
    /** Our own app makes a sound. It must not hear itself. */
    val sounding: Boolean,
    /** A call, or another app that records, see [Others]. */
    val taken: Boolean,
    /** A task runs. Then only "stop" counts, also while it asks something: words never answer a question. */
    val working: Boolean,
    val locked: Boolean = false,
    /** A question to the owner is open. */
    val asking: Boolean = false,
) {
    /** No sentence may begin or start a task now, however it began. */
    val barred: Boolean get() = working || asking || locked || taken || !canAct

    val duty: Duty
        get() = when {
            wake == Wake.Off || !canAct || sounding || taken -> Duty.Nothing
            wake == Wake.ScreenOn && !screenOn -> Duty.Nothing
            working -> Duty.Stop
            typing -> Duty.Nothing
            else -> Duty.Name
        }
}
