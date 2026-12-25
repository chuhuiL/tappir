package dev.phoneagent.core.contract

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A task that worked once, kept so that one tap does it again. The same file runs on Android and iPhone:
 * [sentence] and [goals] are shared, each phone adds its own route. Shared files carry no personal data.
 */
@Serializable
data class Shortcut(
    val format: Int = 1,
    val id: String,
    val name: String,
    /** One emoji. */
    val icon: String = "⚡",
    /** With blanks in braces: "给{谁}发短信说{内容}". */
    val sentence: String,
    val lang: Lang = Lang.Zh,
    val blanks: List<Blank> = emptyList(),
    /** What must be true at the end. May contain blanks. */
    val goals: List<String> = emptyList(),
    val routes: List<Route> = emptyList(),
    val triggers: List<Trigger> = emptyList(),
    /** The highest class any step had. Shown before importing; the policy still judges every step. */
    val risk: Risk = Risk.Look,
    val origin: Origin = Origin.Mine,
    val about: String = "",
    val author: String = "",
)

@Serializable
enum class Origin { Mine, BuiltIn, Imported }

@Serializable
enum class BlankKind { Text, Person, Number, Time, Choice }

@Serializable
data class Blank(
    val name: String,
    val kind: BlankKind = BlankKind.Text,
    /** Used when the owner doesn't fill it in. Never exported. */
    val usual: String = "",
    val choices: List<String> = emptyList(),
    /** False: use [usual] without asking. */
    val ask: Boolean = true,
)

/** The way one phone went. Walked by code; at the first page that looks different the model takes over. */
@Serializable
data class Route(
    val platform: Platform,
    val app: String,
    val appVersion: String = "",
    val steps: List<RouteStep>,
    /** Newest time this way led to the goal. 0: never on this phone. */
    val lastGoodMs: Long = 0,
    /** Runs since the last clean walk in which the model had to help. 0: the last run needed none. */
    val misses: Int = 0,
)

/** [move] has no element numbers; [selector] finds the element. Texts may contain blanks. */
@Serializable
data class RouteStep(val on: PageMark, val move: Move, val selector: Selector? = null, val then: PageMark? = null)

@Serializable
sealed interface Trigger {
    /** [days] 1 is Monday; empty means once a day, every day. */
    @Serializable @SerialName("time")
    data class AtTime(val hour: Int, val minute: Int, val days: Set<Int> = emptySet(), val on: Boolean = true) : Trigger

    /** An icon on the home screen. */
    @Serializable @SerialName("icon") data object Icon : Trigger

    /** A tile in Android's quick settings. */
    @Serializable @SerialName("tile") data object Tile : Trigger
}

interface ShortcutStore {
    val all: StateFlow<List<Shortcut>>

    fun get(id: String): Shortcut?

    suspend fun save(shortcut: Shortcut)

    suspend fun delete(id: String)
}

/** What the owner sees before saving. Everything can be edited. */
data class SaveDraft(val shortcut: Shortcut, val droppedSteps: Int, val warnings: List<String> = emptyList())

interface ShortcutMaker {
    /** Null when the task did not end well or has nothing worth repeating. No model call. */
    fun draft(task: TaskRecord, ending: Ending, platform: Platform, appVersion: String): SaveDraft?
}

/** Small named text files, private to the app. */
interface TextFiles {
    suspend fun read(name: String): String?

    /** Replaces the file in one go, so that a crash leaves either the old or the new content. */
    suspend fun write(name: String, text: String)

    suspend fun delete(name: String)

    suspend fun names(folder: String): List<String>
}

sealed interface Walk {
    val task: TaskRecord

    /** The last page was reached and matches. */
    data class Finished(override val task: TaskRecord) : Walk
    /** Everything before [atStep] is done and logged in [task]. The model goes on from the current page. */
    data class Lost(override val task: TaskRecord, val atStep: Int, val why: String) : Walk
    /** The owner said no, stopped it, or a step belongs to the owner. The model must not try again. */
    data class Ended(override val task: TaskRecord, val ending: Ending) : Walk
}

/** Walks a saved route without a model. Never guesses: one page, one element, or it is lost. */
interface RouteWalker {
    suspend fun walk(route: Route, task: TaskRecord, gate: MoveGate, onStep: (TaskRecord, String) -> Unit): Walk
}

/** The result of reading a shared file. Nothing is saved until the owner agrees. */
sealed interface ImportCheck {
    data class Ok(val shortcut: Shortcut, val steps: List<String>, val warnings: List<String>) : ImportCheck
    data class Bad(val why: String) : ImportCheck
}

interface ShortcutFiles {
    /** Without usual values, contacts, numbers or anything typed that is not a blank. */
    fun export(shortcut: Shortcut): String

    fun check(text: String, lang: Lang): ImportCheck
}
