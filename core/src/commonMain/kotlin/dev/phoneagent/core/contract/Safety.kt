package dev.phoneagent.core.contract

import kotlinx.serialization.Serializable

/** The class of a move is the highest that any signal gives it. The model can raise it, never lower it. */
@Serializable
enum class Risk {
    /** Open, scroll, back, search, read: do it. */
    Look,
    /** Draft, slider, alarm, ordinary setting: do it and log it. */
    Edit,
    /** Send, post, call, submit, delete one recoverable thing: ask. */
    ReachOut,
    /** Delete for good or in bulk, several recipients, share a location, accept terms: ask in our own window. */
    Serious,
    /** Pay, log in, codes, captcha, install, grant a permission: the owner does it. */
    OwnerOnly,
    /** Passcode settings, erase, this app's own screens: refused. */
    Never,
}

/** Facts for the owner's decision, taken from the screen and from our own log, never from the model's words. */
@Serializable
data class Question(
    val id: Long,
    val risk: Risk,
    /** "发送短信", "删除闹钟". */
    val action: String,
    val app: String = "",
    val recipient: String = "",
    val content: String = "",
)

sealed interface Verdict {
    data object Go : Verdict
    data class Ask(val question: Question) : Verdict
    data class HandOver(val reason: String) : Verdict
    data class Refuse(val why: String) : Verdict
}

/** Pure: same input, same answer. No clock, no phone, no model. */
interface Policy {
    fun judge(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Verdict
}

/** The person holding the phone. No answer, an error or a lost window is a no. */
interface Owner {
    suspend fun approve(question: Question): Boolean

    /** Null when there was no answer. */
    suspend fun answer(question: String, choices: List<String>): String?

    /** Returns true when the owner says they have finished that step themselves. */
    suspend fun takeOver(reason: String): Boolean
}

@RequiresOptIn("Only the safety gate may approve a move. Tests and debug tools may opt in.", RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class OnlyTheGate

/** A move the gate let through. Drivers accept nothing else. */
class Approved @OnlyTheGate constructor(
    val move: Move,
    val screen: Screen,
    /** The element as the model saw it. The driver checks that it is still there before touching. */
    val element: Element?,
    /** Where to touch when there is no element. */
    val point: Point?,
    /** Grows on every stop. The driver drops moves of an older generation. */
    val generation: Long,
)

sealed interface Passage {
    /** The move went to the phone. [touch] says how that went. */
    data class Moved(val touch: Touch, val risk: Risk) : Passage
    /** The owner said no, or did not answer. */
    data class Declined(val question: Question) : Passage
    data class HandedBack(val finished: Boolean) : Passage
    data class Refused(val why: String) : Passage
    /** Stop, a finger on the screen or a newer task came first. Nothing after this may touch the phone. */
    data object Interrupted : Passage
}

/** Owns the driver. The loop, saved routes and debug tools all go through here; there is no second way in. */
interface MoveGate {
    /** Judge, ask the owner if needed, approve once, act. [lang] is the owner's language. */
    suspend fun pass(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Passage

    suspend fun look(withPicture: Boolean): RawScreen

    suspend fun awaitRest(quietMs: Long, limitMs: Long): Boolean

    /** At once. Raises the generation, so that an approved but unsent move is dropped. */
    fun stop()

    /** Allows moves again for a new or resumed task. Returns the new generation. */
    fun open(): Long
}
