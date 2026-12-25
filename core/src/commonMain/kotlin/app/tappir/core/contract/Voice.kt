package app.tappir.core.contract

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/** When the phone listens for its name. */
@Serializable
enum class Wake { Off, ScreenOn, Always }

/** What the ear is doing. One value drives the card, the settings page and whatever else shows it. Never stored or logged. */
sealed interface Hearing {
    data object Off : Hearing
    /** Waits for the wake word. Nothing else is recognised, and nothing is kept. */
    data object Waiting : Hearing
    /** Writes one sentence down. [level] is the loudness, 0 to 1. */
    data class Listening(val text: String = "", val level: Float = 0f) : Hearing
    /**
     * The whole sentence, shown for a moment before the task starts. When it is not [sure] that somebody called us, for
     * example because a television was on, nothing starts before the owner has pressed [VoicePort.go].
     */
    data class Heard(val said: String, val sure: Boolean = true) : Hearing
    data class NoMicrophone(val why: Deaf) : Hearing
}

/** Why nothing can be heard. */
enum class Deaf {
    NotAllowed,
    /** A call or another app has the microphone, or it is switched off for all apps. Comes back by itself. */
    Taken,
    /** Android stopped it and lets only the owner start it again, by opening the app. */
    NeedsTap,
    Failed,
}

/** Speaking instead of typing. A sentence that was heard starts a task like a typed one; it never answers a question. */
interface VoicePort {
    val hearing: StateFlow<Hearing>

    /** Listens for one sentence. Asks for the microphone first when that is still missing. */
    fun listen()

    /** Starts what was heard at once. */
    fun go()

    /** Forgets what was heard. */
    fun cancel()

    /** Whether the owner lets the app use the microphone. Asks when that is still open. */
    suspend fun allow(): Boolean
}
