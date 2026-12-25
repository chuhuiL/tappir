package dev.phoneagent.ui

import dev.phoneagent.core.contract.Agent
import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.SystemClock
import dev.phoneagent.core.contract.TextFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

enum class Outcome { Done, Unsure, Partly, NotDone, Stopped }

val Ending.outcome: Outcome
    get() = when (this) {
        is Ending.Done -> if (certain) Outcome.Done else Outcome.Unsure
        is Ending.NotDone -> if (partly) Outcome.Partly else Outcome.NotDone
        is Ending.Stopped -> Outcome.Stopped
    }

/** What the owner said, what came of it, how long it took and what it cost. No steps, no typed text, no pictures. */
data class PastTask(
    val said: String,
    val result: String,
    val outcome: Outcome,
    val endedAtMs: Long,
    /** Null when the start was not seen. */
    val seconds: Int?,
    val steps: Int,
    val microDollars: Long?,
    val usedModel: Boolean,
)

/**
 * The list of recent tasks and the clock of the running one. Watches the agent, so it should live as long as the
 * process, not as long as a window. Without [files] the list is gone when the app closes.
 */
class PastTasks(
    private val agent: Agent,
    private val scope: CoroutineScope,
    private val files: TextFiles? = null,
    private val clock: Clock = SystemClock,
) {
    private val list = MutableStateFlow<List<PastTask>>(emptyList())
    val all: StateFlow<List<PastTask>> = list

    private val began = MutableStateFlow<Long?>(null)
    /** When the running or just finished task began. */
    val beganAtMs: StateFlow<Long?> = began

    /** The task that [began] belongs to; null when idle. */
    private var current: String? = null
    private var recorded = false

    init {
        scope.launch {
            list.value = decode(quietly { read(FILE) })
            agent.state.collect(::see)
        }
    }

    private suspend fun see(state: AgentState) {
        val id = state.taskId.orEmpty()
        when (state.phase) {
            Phase.Idle -> { current = null; recorded = false }
            Phase.Finished -> {
                val ending = state.ending ?: return
                if (id == current && recorded) return
                // A quick task can end between two looks at the flow. Then nobody knows how long it took.
                if (id != current) began.value = null
                current = id
                recorded = true
                // Watching began anew while the last result was still on the screen: it is in the list already.
                if (began.value == null && list.value.firstOrNull()?.let { it.said == state.said && it.result == ending.text } == true) return
                val now = clock.nowMs()
                add(
                    PastTask(
                        state.said, ending.text, ending.outcome, now, began.value?.let { ((now - it) / 1000).toInt() },
                        state.steps.size, state.usage.microDollars, state.usage.calls > 0,
                    ),
                )
            }
            else -> if (id != current || recorded) {
                current = id
                recorded = false
                began.value = clock.nowMs()
            }
        }
    }

    private suspend fun add(task: PastTask) {
        list.value = (listOf(task) + list.value).take(KEEP)
        quietly { write(FILE, encode(list.value)) }
    }

    /** The list is not worth a crash. On a full phone it simply lives in memory only. */
    private suspend fun <T> quietly(work: suspend TextFiles.() -> T): T? = try {
        files?.work()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    fun clear() {
        list.value = emptyList()
        scope.launch { quietly { delete(FILE) } }
    }

    /** Undoes [clear]. What has happened since stays on top. */
    fun putBack(tasks: List<PastTask>) {
        list.value = (list.value + tasks).take(KEEP)
        scope.launch { quietly { write(FILE, encode(list.value)) } }
    }

    fun nowMs(): Long = clock.nowMs()

    internal companion object {
        const val FILE = "past-tasks.json"
        const val KEEP = 50

        fun encode(tasks: List<PastTask>): String = buildJsonArray {
            for (t in tasks) addJsonObject {
                put("said", t.said); put("result", t.result); put("outcome", t.outcome.name); put("ended", t.endedAtMs)
                put("seconds", t.seconds); put("steps", t.steps); put("cost", t.microDollars); put("model", t.usedModel)
            }
        }.toString()

        /** A damaged file costs the list, never the start of the app. */
        fun decode(text: String?): List<PastTask> = if (text == null) emptyList() else runCatching {
            Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }.map { o ->
                fun text(key: String) = o.getValue(key).jsonPrimitive.content
                PastTask(
                    text("said"), text("result"), Outcome.valueOf(text("outcome")), text("ended").toLong(),
                    o["seconds"]?.jsonPrimitive?.longOrNull?.toInt(), text("steps").toInt(), o["cost"]?.jsonPrimitive?.longOrNull, text("model").toBoolean(),
                )
            }
        }.getOrDefault(emptyList())
    }
}
