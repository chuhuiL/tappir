package dev.phoneagent.core.contract

import kotlinx.serialization.Serializable

@Serializable
data class BrainInfo(
    val id: String,
    val name: String,
    /** Small on-device models get one move per answer, no picture and a list of allowed moves. */
    val strong: Boolean,
    val seesPictures: Boolean,
    val onDevice: Boolean,
)

data class StepInput(
    val task: TaskRecord,
    val screen: Screen,
    /** One warning from code, to be dealt with first. */
    val notice: String? = null,
    val allowed: Set<MoveKind> = MoveKind.entries.toSet(),
    /** Element numbers that were tried and did nothing. Small brains must not be offered them. */
    val dead: Set<Int> = emptySet(),
    /** "2026年12月25日 星期五 20:15". */
    val now: String,
    val hints: List<String> = emptyList(),
    val apps: List<AppInfo> = emptyList(),
    val pages: List<PageInfo> = emptyList(),
)

data class StepAnswer(
    /** What the model sees now, in one short sentence. */
    val saw: String = "",
    /** Only in the first answer. */
    val goals: List<String> = emptyList(),
    val note: String = "",
    val proven: List<Int> = emptyList(),
    /** One to four moves, all for the current screen. Never empty. */
    val moves: List<Move>,
    val usage: Usage = Usage(calls = 1),
)

/** Must not contain anything the agent claimed about its own success. */
data class CheckInput(val task: TaskRecord, val lastScreens: List<Screen>, val answer: String)

/**
 * [missing] sends the agent back to work. [extra] is something it did that nobody asked for: the owner is told, and the
 * agent must not "repair" it on its own.
 */
data class CheckAnswer(val allMet: Boolean, val missing: String = "", val usage: Usage = Usage(calls = 1), val extra: String = "")

/** A single question outside the loop: name a shortcut, turn a page into a calendar entry. */
data class OneShot(val instruction: String, val screen: Screen? = null, val jsonSchema: String? = null, val maxTokens: Int = 800)

data class OneShotAnswer(val text: String, val usage: Usage = Usage(calls = 1))

interface Brain {
    val info: BrainInfo

    suspend fun step(input: StepInput): StepAnswer

    suspend fun check(input: CheckInput): CheckAnswer

    suspend fun ask(shot: OneShot): OneShotAnswer
}

/** [kind] tells the owner what to fix; [message] says it in words without the key. */
class BrainFailure(val kind: Kind, message: String, val retryAfterMs: Long? = null) : Exception(message) {
    enum class Kind { Key, Credit, ModelName, NoPictures, Network, Busy, BadAnswer, Refused, TooLong, Other }

    val worthRetrying: Boolean get() = kind == Kind.Network || kind == Kind.Busy || kind == Kind.BadAnswer
}
