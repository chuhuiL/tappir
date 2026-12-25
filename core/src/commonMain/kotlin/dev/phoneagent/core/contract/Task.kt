package dev.phoneagent.core.contract

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data class Goal(val number: Int, val text: String, val proven: Boolean = false)

/** What a shortcut needs to walk this step again. Kept only for steps that worked. */
@Serializable
data class Trace(val before: PageMark, val selector: Selector? = null, val after: PageMark? = null)

@Serializable
data class LogLine(
    val step: Int,
    val move: Move,
    /** "点「保存」". */
    val did: String,
    /** "现在是 日历". */
    val result: String,
    val app: String,
    /** False: sent, but nobody knows whether it landed. */
    val sure: Boolean = true,
    /** False when nothing on the screen changed or the move was refused. */
    val worked: Boolean = true,
    val risk: Risk = Risk.Look,
    val trace: Trace? = null,
)

@Serializable
data class Submitted(val step: Int, val app: String, val fields: Map<String, String>)

@Serializable
data class Usage(
    val calls: Int = 0,
    val inputTokens: Int = 0,
    val cachedTokens: Int = 0,
    val outputTokens: Int = 0,
    /** Millionths of a US dollar; null when the price is unknown. */
    val microDollars: Long? = null,
) {
    operator fun plus(o: Usage) = Usage(
        calls + o.calls, inputTokens + o.inputTokens, cachedTokens + o.cachedTokens, outputTokens + o.outputTokens,
        if (microDollars == null && o.microDollars == null) null else (microDollars ?: 0) + (o.microDollars ?: 0),
    )
}

/** Everything needed to go on after a crash. Saved after every step. No pictures, no secrets. */
@Serializable
data class TaskRecord(
    val id: String,
    val said: String,
    val lang: Lang,
    val startedAtMs: Long,
    val goals: List<Goal> = emptyList(),
    val notes: List<String> = emptyList(),
    val log: List<LogLine> = emptyList(),
    val submitted: List<Submitted> = emptyList(),
    /** Typed on the current page and neither saved nor sent. Field name to text. */
    val typed: Map<String, String> = emptyMap(),
    val pages: List<String> = emptyList(),
    /** Owner's answers and additions, in order. They count as part of the request. */
    val ownerSaid: List<String> = emptyList(),
    val usage: Usage = Usage(),
    /** Set when a shortcut started this task. */
    val shortcutId: String? = null,
    val blanks: Map<String, String> = emptyMap(),
)

@Serializable
sealed interface Ending {
    val text: String

    /** [certain] is false when the evidence is missing: "好像做好了，你看一眼". */
    @Serializable data class Done(override val text: String, val certain: Boolean = true) : Ending
    @Serializable data class NotDone(override val text: String, val partly: Boolean = false) : Ending
    @Serializable data class Stopped(override val text: String) : Ending
}

enum class Phase { Idle, Thinking, Acting, Asking, HandedOver, Paused, Checking, Finished }

/** One value drives every surface: app, floating pill, notification, tile, Live Activity. */
data class AgentState(
    val phase: Phase = Phase.Idle,
    val taskId: String? = null,
    val said: String = "",
    /** What it is doing right now, for the owner: "正在打开时钟". */
    val now: String = "",
    val steps: List<LogLine> = emptyList(),
    /** Exactly one of these three is set while the phase is Asking or HandedOver. */
    val question: Question? = null,
    val openQuestion: OpenQuestion? = null,
    val handOver: String? = null,
    val ending: Ending? = null,
    val usage: Usage = Usage(),
    /** True while a saved route is being walked without a model. */
    val replaying: Boolean = false,
    /** The finished task can be saved as a shortcut. */
    val canSave: Boolean = false,
)

data class OpenQuestion(val text: String, val choices: List<String>)

sealed interface Reply {
    /** To [AgentState.question]. [questionId] must match, or the reply counts as a no. */
    data class Approve(val questionId: Long, val yes: Boolean) : Reply
    /** To [AgentState.openQuestion]. */
    data class Say(val text: String) : Reply
    /** To [AgentState.handOver]. */
    data class HandedBack(val finished: Boolean) : Reply
}

/** What windows, tiles and shortcuts talk to. One task at a time; a new one stops the old one. */
interface Agent {
    val state: StateFlow<AgentState>

    fun start(said: String)

    fun runShortcut(id: String, values: Map<String, String> = emptyMap())

    fun reply(reply: Reply)

    fun stop()

    /** Back to idle after a finished task. */
    fun dismiss()
}
