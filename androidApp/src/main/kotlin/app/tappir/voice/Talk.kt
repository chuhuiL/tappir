package app.tappir.voice

import app.tappir.core.contract.Hearing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The one sentence that is being spoken or was just heard, and whether it may start a task. Knows nothing of Android, so
 * that its rules can be tested. Main thread only.
 *
 * What the listening thread notices arrives here a moment later, and in that moment a task may have started or the phone may
 * have been locked. So every order to that thread has a [number], everything it reports carries the number it was heard
 * under, and what belongs to an old one is dropped.
 */
class Talk(
    private val scope: CoroutineScope,
    private val around: () -> Around,
    private val start: (String) -> Unit,
    /** The wake word on a locked phone. */
    private val unlockFirst: () -> Unit,
    /** The sentence has ended or moved on by itself. */
    private val changed: () -> Unit,
) {
    /** [Hearing.Listening], [Hearing.Heard] or nothing. */
    var hearing: Hearing? = null
        private set
    val writing: Boolean get() = hearing is Hearing.Listening
    /** For the listening thread. */
    val order: Order get() = Order(number, around().duty, write = writing && byButton)

    private var number = 0
    private var duty = Duty.Nothing
    /** The owner pressed the microphone. Such a sentence has nothing to do with the wake word and its setting. */
    private var byButton = false
    private var waiting: Job? = null

    /** May the sentence go on, or start its task, at this very moment? */
    private fun mayGoOn(): Boolean = around().let { !it.barred && (byButton || it.duty == Duty.Name) }

    /** Call after anything around has changed. */
    fun look() {
        val before = duty
        duty = around().duty
        when {
            hearing != null && !mayGoOn() -> forget()
            // Whatever is still on its way was heard under another duty. A sentence that goes on keeps its number.
            !writing && duty != before -> number++
        }
    }

    /** The microphone button. */
    fun speak() {
        forget()
        byButton = true
        if (mayGoOn()) hearing = Hearing.Listening()
        changed()
    }

    fun caught(under: Int, what: Caught) {
        if (under != number) return
        when (what) {
            Caught.Name -> name()
            is Caught.Words -> if (writing) hearing = Hearing.Listening(what.text, what.level)
            is Caught.Said -> if (writing) heard(what)
            Caught.Nobody, Caught.NotReady -> if (writing) forget()
            Caught.Stop -> Unit // Not about a sentence.
        }
    }

    private fun name() {
        val now = around()
        if (hearing == null && now.duty == Duty.Name && !now.barred) {
            byButton = false
            hearing = Hearing.Listening()
            return
        }
        // Nothing starts on a locked phone, and nothing is shown there: whoever speaks may not be the owner.
        if (now.locked && now.duty == Duty.Name) unlockFirst()
        // Ends the sentence that the listening thread has begun. The one before it, if it waits for its start, stays.
        number++
    }

    private fun heard(what: Caught.Said) {
        hearing = Hearing.Heard(what.text, what.sure)
        waiting = scope.launch {
            delay(if (what.sure) CONFIRM_MS else ASK_MS)
            if (what.sure) go() else cancel()
        }
    }

    fun go() {
        val said = (hearing as? Hearing.Heard)?.said ?: return
        val may = mayGoOn()
        forget()
        if (may) start(said)
        changed()
    }

    fun cancel() {
        forget()
        changed()
    }

    /** The microphone broke off. True when that cut a sentence short. */
    fun interrupted(): Boolean = writing.also { if (it) forget() }

    private fun forget() {
        waiting?.cancel()
        waiting = null
        hearing = null
        byButton = false
        number++
    }

    companion object {
        const val CONFIRM_MS = 1_500L
        const val ASK_MS = 8_000L
    }
}
