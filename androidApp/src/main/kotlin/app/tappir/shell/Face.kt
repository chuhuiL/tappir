package app.tappir.shell

import app.tappir.R
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.Ending
import app.tappir.core.contract.Phase

/** Looks up a text in the owner's language. */
typealias Words = (Int) -> String

enum class FaceButton(val label: Int) {
    Stop(R.string.shell_stop),
    DidIt(R.string.shell_did_it),
    Save(R.string.shell_save),
    Close(R.string.shell_close),
    NotNow(R.string.shell_not_now),
}

enum class Tone { Busy, Waiting, Good, Unsure, Bad, Still }

/** What the pill shows. Null fields are left out. */
data class Face(val title: String, val detail: String? = null, val buttons: List<FaceButton>, val tone: Tone = Tone.Busy)

val Phase.working: Boolean get() = this != Phase.Idle && this != Phase.Finished

/** We operate the phone right now, and the owner does not. */
val Phase.handsOn: Boolean get() = this == Phase.Thinking || this == Phase.Acting || this == Phase.Checking

/** One line for the pill, the notification and the tile, so that they never disagree. */
fun statusLine(state: AgentState, words: Words): String = when (state.phase) {
    Phase.Idle -> words(R.string.shell_ready)
    Phase.Thinking -> state.now.ifBlank { words(R.string.shell_thinking) }
    Phase.Acting -> state.now.ifBlank { words(R.string.shell_acting) }
    Phase.Checking -> state.now.ifBlank { words(R.string.shell_checking) }
    Phase.Asking -> words(R.string.shell_asking)
    Phase.HandedOver -> words(R.string.shell_your_turn)
    Phase.Paused -> state.now.ifBlank { words(R.string.shell_paused) }
    Phase.Finished -> when (val end = state.ending) {
        is Ending.Done -> words(if (end.certain) R.string.shell_done else R.string.shell_done_unsure)
        is Ending.NotDone -> words(if (end.partly) R.string.shell_half_done else R.string.shell_not_done)
        is Ending.Stopped, null -> words(R.string.shell_stopped)
    }
}

/** Null while the agent rests. */
fun faceOf(state: AgentState, words: Words): Face? {
    val line = statusLine(state, words)
    return when (state.phase) {
        Phase.Idle -> null
        Phase.HandedOver -> Face(line, state.handOver, listOf(FaceButton.Stop, FaceButton.DidIt), Tone.Waiting)
        Phase.Finished -> {
            val tone = when (val end = state.ending) {
                is Ending.Done -> if (end.certain) Tone.Good else Tone.Unsure
                is Ending.NotDone -> if (end.partly) Tone.Unsure else Tone.Bad
                // The owner wanted it so. That is no alarm.
                is Ending.Stopped, null -> Tone.Still
            }
            val said = state.ending?.text?.trim().orEmpty()
            Face(
                line,
                said.takeIf { it.trimEnd('。', '.') !in listOf("", line) },
                listOfNotNull(FaceButton.Close, FaceButton.Save.takeIf { state.canSave }),
                tone,
            )
        }
        else -> Face(line, null, listOf(FaceButton.Stop), if (state.phase == Phase.Asking || state.phase == Phase.Paused) Tone.Waiting else Tone.Busy)
    }
}
