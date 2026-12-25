package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Approved
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveGate
import dev.phoneagent.core.contract.OnlyTheGate
import dev.phoneagent.core.contract.Owner
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.PhoneDriver
import dev.phoneagent.core.contract.Policy
import dev.phoneagent.core.contract.Question
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Touch
import dev.phoneagent.core.contract.Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

/** A yes is worth this long, and only for the move it was given for. */
internal const val YES_MS = 30_000L

/** A screen older than this is looked at again before anything is touched. */
internal const val FRESH_MS = 1_500L

/** Silence for this long is a no. */
internal const val ANSWER_MS = 90_000L

/**
 * The only way to the driver. One move at a time: while a move is under way or the owner is being asked, every other
 * move is refused at once instead of waiting in a queue.
 *
 * A yes is never stored. It lives inside the one call to [pass] that asked for it, so there is nothing a second move
 * could use.
 */
class DefaultGate(
    private val driver: PhoneDriver,
    private val reader: ScreenReader,
    private val policy: Policy,
    private val owner: Owner,
    private val clock: Clock,
) : MoveGate {
    private enum class Busy { Moving, Asking }
    private class Ticket(val generation: Long)
    private data class Refusal(val facts: Question, val generation: Long, val task: String, val ownerSaid: Int)
    private data class State(val generation: Long = 1, val open: Boolean = true, val ticket: Ticket? = null, val busy: Busy = Busy.Moving)

    private val state = MutableStateFlow(State())

    @Volatile private var newestLook = -1L
    @Volatile private var newestTask: TaskRecord? = null

    // Both are only touched by the holder of the ticket.
    private var lastId = 0L
    private var refusals = setOf<Refusal>()

    /**
     * The owner for everybody else, above all for the loop's own open questions. While the owner is reading one of
     * these, moves are refused as well.
     */
    val askingOwner: Owner = object : Owner {
        override suspend fun approve(question: Question) = whileAsking(false) { owner.approve(question) }
        override suspend fun answer(question: String, choices: List<String>) = whileAsking<String?>(null) { owner.answer(question, choices) }
        override suspend fun takeOver(reason: String) = whileAsking(false) { owner.takeOver(reason) }
    }

    override fun open(): Long {
        newestTask = null
        return state.updateAndGet { State(it.generation + 1) }.generation
    }

    override fun stop() {
        // First the number, then the driver: whatever is still on its way here is dropped, whatever got through is stopped.
        state.update { State(it.generation + 1, open = false) }
        driver.stop()
    }

    override suspend fun awaitRest(quietMs: Long, limitMs: Long) = driver.awaitRest(quietMs, limitMs)

    /**
     * Pages of banks and password apps leave the gate empty, also when they fill only half of the display, and a page
     * with a password field leaves it without its picture.
     */
    override suspend fun look(withPicture: Boolean): RawScreen {
        val raw = driver.look(withPicture)
        newestLook = raw.look
        val all = Apps.offLimits(raw.app, raw.appName)
        val windows = raw.windows.filter { Apps.offLimits(it.app, "") }.map { it.id }.toSet()
        val nodes = if (all) emptyList() else if (windows.isEmpty()) raw.nodes else raw.nodes.filter { it.window !in windows }
        val hidden = all || windows.isNotEmpty() || nodes.any { it.secret && it.visible }
        return if (!hidden) raw else RawScreen(raw.look, raw.takenAtMs, raw.app, raw.appName, raw.page, raw.windows, nodes, null, raw.locked)
    }

    override suspend fun pass(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Passage {
        if (outdated(task)) return Passage.Interrupted
        val ticket = take(Busy.Moving) ?: return closed(lang)
        return hold(ticket, Passage.Interrupted) { steps(move, screen, task, lang, ticket) }
    }

    private suspend fun steps(move: Move, chosenOn: Screen, task: TaskRecord, lang: Lang, ticket: Ticket): Passage {
        if (move is Move.Ask || move is Move.Done || move is Move.GiveUp) return Passage.Refused(Say.nothingToTouch(lang))
        val first = aim(move, chosenOn, lang, fresh = false) ?: return Passage.Refused(Say.stale(lang))
        return when (val verdict = judge(first, task, lang)) {
            Verdict.Go -> act(first, ticket, riskOf(first, task))
            is Verdict.Refuse -> Passage.Refused(verdict.why)
            is Verdict.HandOver -> Passage.HandedBack(asking(ticket) { orNull { owner.takeOver(verdict.reason) } == true })
            is Verdict.Ask -> ask(first, verdict.question, task, lang, ticket)
        }
    }

    private suspend fun ask(first: Aim, facts: Question, task: TaskRecord, lang: Lang, ticket: Ticket): Passage {
        val question = facts.copy(id = nextId())
        // The same question again after a no only wears people down. Anything new the owner said opens it again.
        val refusal = Refusal(facts.copy(id = 0), ticket.generation, task.id, task.ownerSaid.size)
        if (refusal in refusals) return Passage.Declined(question)
        val yes = asking(ticket) { withTimeoutOrNull(ANSWER_MS) { orNull { owner.approve(question) } } == true }
        if (!yes) {
            refusals = refusals.filter { it.generation == ticket.generation }.toSet() + refusal
            return Passage.Declined(question)
        }
        val yesAt = clock.nowMs()
        fun expired() = clock.nowMs() - yesAt !in 0..YES_MS

        // The question card has just gone away. The yes counts only for what the owner saw.
        orNull { driver.awaitRest(quietMs = 200, limitMs = 1_500) }
        val second = aim(first.move, first.screen, lang, fresh = true) ?: return Passage.Refused(Say.stale(lang))
        val again = judge(second, task, lang)
        if (again !is Verdict.Ask || again.question.copy(id = 0) != facts.copy(id = 0)) return Passage.Refused(Say.changed(lang))
        if (expired()) return Passage.Refused(Say.expired(lang))
        return act(second, ticket, question.risk)
    }

    /** Null when the move no longer fits what is on the screen. */
    private suspend fun aim(move: Move, chosenOn: Screen, lang: Lang, fresh: Boolean): Aim? {
        if (move.anywhere) return Aim(move, chosenOn)
        val young = chosenOn.look == newestLook && clock.nowMs() - chosenOn.raw.takenAtMs in 0..FRESH_MS
        val now = if (!fresh && young) chosenOn else orNull { reader.read(look(withPicture = false), lang) } ?: return null
        return aim(move, chosenOn, now)
    }

    /** A page that opens directly carries its own class, which only the driver knows. The stricter of the two counts. */
    private fun judge(aim: Aim, task: TaskRecord, lang: Lang): Verdict {
        val verdict = policy.judge(aim.move, aim.screen, task, lang)
        val page = aim.move as? Move.OpenPage ?: return verdict
        val risk = driver.pages().firstOrNull { it.name == page.name }?.risk ?: Risk.Look
        val already = when (verdict) {
            Verdict.Go -> Risk.Edit
            is Verdict.Ask -> verdict.question.risk
            is Verdict.HandOver -> Risk.OwnerOnly
            is Verdict.Refuse -> Risk.Never
        }
        return when {
            risk <= already -> verdict
            risk == Risk.Never -> Verdict.Refuse(Say.never(page.name, lang))
            risk == Risk.OwnerOnly -> Verdict.HandOver(Say.yours(page.name, lang))
            else -> Verdict.Ask(Question(0, risk, page.name, content = page.values.values.joinToString("\n")))
        }
    }

    private fun riskOf(aim: Aim, task: TaskRecord) = (policy as? DefaultPolicy)?.risk(aim.move, aim.screen, task) ?: Risk.Look

    @OptIn(OnlyTheGate::class)
    private suspend fun act(aim: Aim, ticket: Ticket, risk: Risk): Passage {
        currentCoroutineContext().ensureActive()
        if (state.value.generation != ticket.generation) return Passage.Interrupted
        newestLook = -1 // What was seen before this move is old now.
        // A driver that breaks halfway leaves it open whether the finger came down.
        val touch = orNull { driver.act(Approved(aim.move, aim.screen, aim.element, aim.point, ticket.generation)) } ?: Touch.Unsure
        return Passage.Moved(touch, risk)
    }

    private fun nextId(): Long = maxOf(lastId + 1, clock.nowMs()).also { lastId = it }

    /** A task that started before another one that has already moved has been replaced. */
    private fun outdated(task: TaskRecord): Boolean {
        val newest = newestTask
        if (newest != null && newest.id != task.id && task.startedAtMs < newest.startedAtMs) return true
        newestTask = task
        return false
    }

    // One at a time

    /** Null when the gate is closed or somebody else holds the ticket. */
    private fun take(busy: Busy): Ticket? {
        while (true) {
            val s = state.value
            if (!s.open || s.ticket != null) return null
            val ticket = Ticket(s.generation)
            if (state.compareAndSet(s, s.copy(ticket = ticket, busy = busy))) return ticket
        }
    }

    private fun closed(lang: Lang): Passage = state.value.let {
        if (!it.open) Passage.Interrupted else Passage.Refused(if (it.busy == Busy.Asking) Say.asking(lang) else Say.moving(lang))
    }

    private suspend fun <T> asking(ticket: Ticket, block: suspend () -> T): T {
        state.update { if (it.ticket === ticket) it.copy(busy = Busy.Asking) else it }
        return try { block() } finally {
            newestLook = -1 // The owner may have done something meanwhile.
            state.update { if (it.ticket === ticket) it.copy(busy = Busy.Moving) else it }
        }
    }

    private suspend fun <T> whileAsking(otherwise: T, block: suspend () -> T): T {
        val ticket = take(Busy.Asking) ?: return otherwise
        return hold(ticket, otherwise) { orNull { block() } ?: otherwise }
    }

    /** Runs [block] and gives the ticket back. A stop ends it at once, also in the middle of a question. */
    private suspend fun <T> hold(ticket: Ticket, stopped: T, block: suspend () -> T): T = try {
        coroutineScope {
            val work = async { block() }
            val watch = launch {
                state.first { it.generation != ticket.generation }
                work.cancel()
            }
            try {
                work.await().let { if (state.value.generation == ticket.generation) it else stopped }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                stopped
            } finally {
                watch.cancel()
            }
        }
    } finally {
        state.update { if (it.ticket === ticket) it.copy(ticket = null) else it }
    }

    /** Null when [block] failed. Our own cancellation goes through. */
    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }
}

private object Say {
    private fun of(lang: Lang, zh: String, en: String) = if (lang == Lang.Zh) zh else en
    fun asking(lang: Lang) = of(lang, "有个问题在等你回答，先不动。", "Waiting for your answer. Nothing moves until then.")
    fun moving(lang: Lang) = of(lang, "上一步还没做完。", "The last step isn't finished yet.")
    fun stale(lang: Lang) = of(lang, "屏幕已经变了，这一步没有做。", "The screen has changed. This step was not done.")
    fun changed(lang: Lang) = of(lang, "你同意之后，对象或内容变了，所以没有做。", "The recipient or the content changed after you agreed, so nothing was done.")
    fun expired(lang: Lang) = of(lang, "离你同意已经过了 30 秒，所以没有做，要再问你一次。", "Your yes is more than 30 seconds old, so nothing was done. I need to ask again.")
    fun nothingToTouch(lang: Lang) = of(lang, "这一步不用碰手机。", "There is nothing to touch for this step.")
    fun yours(page: String, lang: Lang) = of(lang, "「$page」请你自己来。", "“$page” is for you to do.")
    fun never(page: String, lang: Lang) = of(lang, "「$page」我不做。", "I don't do “$page”.")
}
