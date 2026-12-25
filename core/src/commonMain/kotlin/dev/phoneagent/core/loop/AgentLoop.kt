package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Change
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Goal
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveGate
import dev.phoneagent.core.contract.MoveKind
import dev.phoneagent.core.contract.Owner
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Settings
import dev.phoneagent.core.contract.StepAnswer
import dev.phoneagent.core.contract.StepInput
import dev.phoneagent.core.contract.Submitted
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Touch
import dev.phoneagent.core.contract.Trace
import dev.phoneagent.core.contract.Usage
import dev.phoneagent.core.contract.kind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** What the loop needs from the other parts. Everything here can be a fake. */
class LoopParts(
    val gate: MoveGate,
    val owner: Owner,
    val reader: ScreenReader,
    val clock: Clock,
    val spending: Spending,
    val settings: () -> Settings,
    val apps: () -> List<AppInfo>,
    val pages: () -> List<PageInfo>,
    /** Short tips for the app in front. */
    val hints: (app: String, lang: Lang) -> List<String> = { _, _ -> emptyList() },
    val limits: Limits = Limits(),
)

/** Where the loop tells what it is doing. */
interface LoopReport {
    /** Must be on disk when this returns. */
    suspend fun save(task: TaskRecord)

    fun show(phase: Phase, now: String, task: TaskRecord)

    fun looked(screen: Screen) {}
}

/** [keep]: the task can go on later, so its record stays. */
data class LoopEnd(val ending: Ending, val task: TaskRecord, val keep: Boolean = false)

/**
 * Works on one task until it ends: look, choose, guard, move, settle. The model only chooses. What happened,
 * what was submitted and whether it is finished is decided by code.
 *
 * Good for one run. To stop it, close the gate and cancel the coroutine; it then never touches the phone again.
 */
class AgentLoop(private val parts: LoopParts, private val brain: Brain, start: TaskRecord, private val sources: Sources, private val report: LoopReport) {
    private val limits = parts.limits
    private val words = Words(start.lang)
    private val strong = brain.info.strong
    private val gate = parts.gate
    private val reader = parts.reader
    private val eyes = Eyes(gate, reader, start.lang, brain.info.seesPictures, sources, report::looked)
    private val guard = LoopGuard(words, strong, limits)
    private val budget = Budget(limits, strong, parts.clock)
    private val finish = FinishCheck(words)
    private val wholePage = WholePage(reader)

    private var task = start
    private var notice: String? = null
    private var offer: Offer? = null
    private val seen = mutableSetOf<String>()
    private var scrolls = 0
    /** How many times this page was scrolled down. */
    private var depth = 0
    private val questioned = mutableSetOf<String>()
    /** Which of several equal names the owner chose. */
    private val picked = mutableMapOf<String, String>()
    /** Time went by since the last look: a refusal, a question, a check. */
    private var outdated = false
    /** How often an ending was taken back because the page had changed. Some pages never rest. */
    private var reopened = 0
    /** The last move that may have landed without showing it. */
    private var doubt: Doubt? = null
    /**
     * Everything typed and not yet sent, by app and field name. The record only holds those of the app in front:
     * the question for the owner must not quote a text from somewhere else.
     */
    private val drafts = start.typed.mapKeys { ("" to it.key) }.toMutableMap()

    private val screen get() = eyes.screen
    private val step get() = (task.log.lastOrNull()?.step ?: 0) + 1
    private val partly get() = task.submitted.isNotEmpty() || task.log.any { it.worked && it.risk >= Risk.Edit }

    /** Ends the task from any depth. */
    private class Over(val ending: Ending, val keep: Boolean) : Exception()

    private class HandsOff : Exception()

    private class Doubt(val step: Int, val before: PageMark, val selector: Selector?)

    private fun over(ending: Ending, keep: Boolean = false): Nothing = throw Over(ending, keep)

    private fun notDone(text: String, keep: Boolean = false): Nothing = over(Ending.NotDone(text, partly), keep)

    /** [first] is a warning for the first step. Returns null when somebody else closed the gate, such as a finger on the screen. */
    suspend fun run(first: String? = null): LoopEnd? {
        notice = first
        for (text in listOf(task.said) + task.ownerSaid + task.blanks.values) sources.heard(text)
        if (!strong && task.goals.isEmpty()) task = task.copy(goals = listOf(Goal(1, task.said)))
        return try {
            eyes.look()
            pickUp()
            arrive()
            work()
        } catch (e: Over) {
            LoopEnd(e.ending, task, e.keep)
        } catch (e: BrainFailure) {
            // Kept, because most of these are fixed in the settings and then the task can go on.
            LoopEnd(Ending.NotDone(words.brainFailed(e), partly), task, keep = e.kind != BrainFailure.Kind.Refused)
        } catch (_: HandsOff) {
            null
        }
    }

    /** A finger or a crash can come between a touch and our look at what it did. The page still tells. */
    private fun pickUp() {
        val cutOff = task.log.lastOrNull()?.takeIf { !it.sure } ?: return
        val move = cutOff.move
        val fields = screen.elements.filter { it.canType }
        if (move is Move.Type || move is Move.OpenPage) {
            for (field in fields) if (holds(field, texts(cutOff))) drafts[screen.app to fieldName(field)] = field.content
            task = task.copy(typed = draftsOn(screen))
        } else if (mayHaveSent(cutOff)) {
            // The field is empty again and the text stands on the page: it went out.
            val sent = task.typed.filter { (name, text) ->
                fields.any { fieldName(it) == name && it.content.isEmpty() } && screen.elements.any { !it.canType && text.trim().length >= 2 && text.trim() in it.text }
            }
            val button = screen.elements.firstOrNull { it.number > 0 && !it.canType && move is Move.Tap && it.text == move.target }
            doubt = Doubt(cutOff.step, reader.mark(screen), button?.let { reader.selector(screen, it) })
            if (sent.isNotEmpty()) sentLate(sent, screen)
        }
    }

    private suspend fun work(): Nothing {
        while (true) {
            checkLimits()
            lookAgain()
            waitForSomethingToSee()
            val answer = choose()
            remember(answer)
            carryOut(answer)
        }
    }

    private fun arrive() {
        seen += screen.fingerprint
        guard.arrived(screen)
        addPage()
    }

    // ---- Before the model

    /**
     * The model must not choose on a page that is gone: a pop-up came while it was thinking, or the owner took a
     * minute to answer. The gate would refuse every move on it, again and again.
     */
    private suspend fun lookAgain() {
        if (!outdated) return
        val before = screen
        val sent = lookAndCompare()
        if (screen.fingerprint == before.fingerprint) return
        if (sent.isNotEmpty()) sentLate(sent, before) else task = task.copy(typed = draftsOn(screen))
        addPage()
        report.save(task)
    }

    /** Looks, and returns the typed texts that went out since the last look. */
    private suspend fun lookAndCompare(): Map<String, String> {
        val before = screen
        outdated = false
        eyes.look()
        return if (screen.fingerprint == before.fingerprint) emptyMap() else wentOut(reader.compare(before, screen, Move.Wait(), task.typed, task.lang))
    }

    private fun wentOut(change: Change) = change.submitted?.filterValues { it.isNotBlank() }.orEmpty()

    /** A message can leave the field long after the tap. Then the step in doubt did it, not the waiting. */
    private fun sentLate(sent: Map<String, String>, before: Screen) {
        val d = doubt
        doubt = null
        drafts.keys.removeAll { it.second in sent }
        task = task.copy(
            log = task.log.map { if (it.step == d?.step) it.copy(result = words.sentLate(words.list(sent.values)), sure = true, worked = true, trace = Trace(d.before, d.selector, reader.mark(screen))) else it },
            typed = draftsOn(screen), submitted = task.submitted + Submitted(d?.step ?: (step - 1), before.app, sent),
        )
    }

    private suspend fun checkLimits() {
        if (guard.stuck) notDone(words.stuck(screen.title, task.log))
        when (budget.verdict()) {
            Budget.Verdict.Go -> Unit
            Budget.Verdict.Stuck -> notDone(words.stuck(screen.title, task.log))
            Budget.Verdict.TooLong -> notDone(words.tooLong(budget.steps, !strong, task.log))
            Budget.Verdict.Ask -> askToGoOn(words.stillGoing(budget.steps))
        }
        if (guard.stalled(budget.sinceProgress)) warn(words.noProgress(task.goals.filter { !it.proven }.map { it.text }, task.pages.takeLast(5)))
        budget.warning()?.let { warn(words.stepsLeft(it)) }
    }

    /** One warning at a time. The first one is the most urgent. */
    private fun warn(text: String?) {
        if (notice == null) notice = text
    }

    private suspend fun askToGoOn(question: String) {
        val answer = parts.owner.answer(question, listOf(words.goOn, words.stopHere))
        stillWanted()
        outdated = true
        if (answer == null) notDone(words.noAnswer(), keep = true)
        if (!words.agrees(answer, words.goOn)) notDone(words.ownerStopped(task.log))
        budget.ownerSpoke(goOn = true)
    }

    private suspend fun waitForSomethingToSee() {
        var looks = 0
        while (true) {
            if (screen.raw.locked) notDone(words.phoneLocked, keep = true)
            val pictureHelps = brain.info.seesPictures && screen.raw.picture != null
            if (!screen.blind || pictureHelps) return
            if (++looks > 10) notDone(words.cantSee, keep = true)
            report.show(Phase.Acting, words.waitingForScreen, task)
            delay(1_000)
            eyes.look()
        }
    }

    // ---- The model

    private suspend fun choose(): StepAnswer {
        val offer = if (strong) Offer(screen) else wholeOffer()
        this.offer = offer
        val away = guard.dead(screen, step).mapNotNull(offer::numberOf).toSet()
        val input = StepInput(
            task = task, screen = offer.shown, notice = notice, allowed = allowed(), dead = away, now = words.now(parts.clock.local()),
            hints = parts.hints(screen.app, task.lang),
            apps = parts.apps().filter { !guard.banned(Move.OpenApp(it.name), null, screen, step) }, pages = parts.pages(),
        )
        report.show(Phase.Thinking, words.thinking, task)
        val answer = patiently { brain.step(input).also { if (it.moves.isEmpty()) throw BrainFailure(BrainFailure.Kind.BadAnswer, "no move") } }
        notice = null
        paid(answer.usage)
        return answer
    }

    private fun allowed(): Set<MoveKind> = buildSet {
        addAll(MoveKind.entries)
        removeAll(guard.bannedKinds(screen, step))
        if (!mayAsk()) remove(MoveKind.Ask)
        if (parts.pages().isEmpty()) remove(MoveKind.OpenPage)
        if (!strong) {
            // Code reads the whole page for a small brain, so there is nothing left to scroll or read.
            if (wholePage.knows(screen)) { remove(MoveKind.ReadList); remove(MoveKind.Scroll) }
            if (screen.elements.none { it.canType }) remove(MoveKind.Type)
            remove(MoveKind.Drag)
        }
    }

    private fun mayAsk(): Boolean {
        val asked = task.log.filter { it.move is Move.Ask && it.worked }
        return asked.size < limits.questions && asked.none { step - it.step <= 3 }
    }

    /** Runs one model call. Trouble that may pass is tried again with growing pauses, the rest ends the task. */
    private suspend fun <T> patiently(tries: Int = limits.brainTries, call: suspend () -> T): T {
        var pause = 1_000L
        var bad = 0
        var n = 0
        while (true) {
            askAboutMoney()
            val failure = try {
                return withTimeoutOrNull(limits.brainMs) { letGoOnStop(call) } ?: throw BrainFailure(BrainFailure.Kind.Busy, "no answer in time")
            } catch (e: BrainFailure) {
                e
            } catch (e: CancellationException) {
                stillWanted() // a stop goes on from here, a time limit inside the brain doesn't
                BrainFailure(BrainFailure.Kind.Network, "timed out")
            } catch (_: Exception) {
                BrainFailure(BrainFailure.Kind.Other, "") // its text is for programmers
            }
            stillWanted()
            n++
            if (failure.kind == BrainFailure.Kind.BadAnswer) bad++ else bad = 0
            val wait = maxOf(pause, failure.retryAfterMs ?: 0)
            if (!failure.worthRetrying || n >= tries || bad >= limits.badAnswers || wait > 60_000) throw failure
            report.show(Phase.Thinking, if (bad > 0) words.thinking else words.tryAgainIn(wait / 1000), task)
            delay(wait)
            pause = minOf(pause * 2, 30_000)
        }
    }

    private suspend fun askAboutMoney() {
        val settings = parts.settings()
        val yes = parts.spending.allowed(task.id)
        val spent = task.usage.microDollars ?: 0
        settings.taskLimit?.let { limit ->
            if (spent < maxOf(limit, yes.taskUpTo)) return@let
            askToGoOn(words.taskCost(spent, limit))
            yes.taskUpTo = spent + maxOf(limit, 1)
        }
        val day = settings.dayLimit ?: return
        if (yes.day) return
        val today = quietly { parts.spending.today() } ?: 0
        if (today >= day) {
            askToGoOn(words.dayCost(today, day))
            yes.day = true
        }
    }

    private suspend fun paid(usage: Usage) {
        task = task.copy(usage = task.usage + usage)
        usage.microDollars?.let { quietly { parts.spending.add(it) } }
    }

    private suspend fun remember(a: StepAnswer) {
        var goals = task.goals
        if (goals.isEmpty()) {
            goals = a.goals.map { it.short(120) }.filter { it.isNotEmpty() }.distinct().take(4).ifEmpty { listOf(task.said) }.mapIndexed { i, s -> Goal(i + 1, s) }
        }
        val proven = goals.map { if (it.number in a.proven) it.copy(proven = true) else it }
        val note = a.note.short(120)
        val notes = if (note.isEmpty() || note in task.notes) task.notes else (task.notes + note).takeLast(8)
        learned = proven != goals || notes !== task.notes
        task = task.copy(goals = proven, notes = notes)
    }

    /** The last answer proved a goal or found a new fact. */
    private var learned = false

    // ---- The moves

    private suspend fun carryOut(answer: StepAnswer) {
        for (move in answer.moves.take(if (strong) 4 else 1)) {
            stillWanted()
            // A place in the picture means nothing once anything has moved.
            if (byPlace(move) && offer?.shown?.look != screen.look) return
            val goOn = when (move) {
                is Move.Done -> { claim(move); false }
                is Move.GiveUp -> { if (stillSo(move)) notDone(move.reason.trim().ifEmpty { words.gaveUp }); false }
                is Move.Ask -> { ask(move); false }
                is Move.HandOver -> { handOver(move); false }
                Move.ReadList -> { readList(); false }
                is Move.Wait -> { pause(move); false }
                else -> act(move)
            }
            // The rest of a batch was planned for a page that is gone.
            if (!goOn) return
        }
    }

    /** One move on the phone. True when the page is still the one the model saw. */
    private suspend fun act(asked: Move): Boolean {
        val (move, element) = when (val found = find(asked)) {
            is Found.Yes -> found
            is Found.No -> return refuse(asked, null, found.why)
        }
        val aim = element ?: under(move)
        alreadySubmitted(move, aim)?.let { return refuse(move, element, words.already(it.step, words.list(it.fields.values)), deadEnd = true) }
        objection(move, element)?.let { return refuse(move, element, it) }
        if (!ownerAgrees(move, aim)) return false

        val handsIn = handsIn(move, aim)
        val typed = if (handsIn) outgoing() else task.typed
        val before = screen
        val did = words.did(move, element)
        val line = LogLine(step, written(move, element), did, words.notSure, appOf(move, before), sure = false)
        report.show(Phase.Acting, words.doing(move, element), task)
        // On disk before the touch: after a crash nobody would know whether it happened.
        report.save(task.copy(log = task.log + line))
        stillWanted()
        val passage = gate.pass(move, before, task, task.lang)
        stillWanted()
        return when (passage) {
            Passage.Interrupted -> throw HandsOff()
            is Passage.Declined -> notDone(words.declined(passage.question.action))
            is Passage.Refused -> refuse(move, element, passage.why, deadEnd = true)
            is Passage.HandedBack -> { ownerDid(line, before, element, passage.finished, did); false }
            is Passage.Moved -> {
                if (passage.risk >= Risk.ReachOut) budget.ownerSpoke()
                val serious = passage.risk >= Risk.ReachOut || handsIn
                record(line, move, element, before, passage, eyes.settle(before, move, typed, serious), serious)
            }
        }
    }

    /** A password stays out of the record. */
    private fun written(move: Move, element: Element?) = if (move is Move.Type && element?.secret == true) move.copy(text = "") else move

    private fun byPlace(move: Move) = move is Move.Tap && move.element <= 0 || move is Move.Hold && move.element <= 0 || move is Move.Drag

    /** What lies at the place of a tap without a number. */
    private fun under(move: Move): Element? {
        val at = (move as? Move.Tap)?.at ?: return null
        return screen.elements.filter { it.number > 0 && at in it.box }.minByOrNull { it.box.width * it.box.height }
    }

    /** The button that saves or sends what was typed here. */
    private fun handsIn(move: Move, element: Element?) =
        outgoing().isNotEmpty() && (move == Move.Enter || move is Move.Tap && element != null && !element.canType && submits(element.text))

    private fun mayHaveSent(line: LogLine) = line.risk >= Risk.ReachOut || line.move == Move.Enter || line.move is Move.Tap && submits(line.move.target)

    private suspend fun pause(move: Move.Wait) {
        if (guard.banned(move, null, screen, step)) { refuse(move, null, words.notAllowed()); return }
        val before = screen
        delay(move.ms.coerceIn(300, 10_000))
        val change = eyes.settle(before, move, task.typed)
        record(LogLine(step, move, words.did(move, null), "", before.app), move, null, before, Passage.Moved(Touch.Sent, Risk.Look), change, serious = false)
    }

    /** [serious]: it sends or saves something. */
    private suspend fun record(pending: LogLine, move: Move, element: Element?, before: Screen, passage: Passage.Moved, change: Change, serious: Boolean): Boolean {
        val after = screen
        val touched = passage.touch == Touch.Sent || passage.touch == Touch.Unsure
        val opened = if (touched && move is Move.OpenPage) move.values.filterValues { it.isNotBlank() } else emptyMap()
        // "Set an alarm" acts at once, often without anything to see. "Write a message" only opens filled in.
        val direct = opened.isNotEmpty() && acts(move) && after.elements.none { holds(it, opened.values) } &&
            (if (change.nothing) passage.touch == Touch.Sent else after.elements.none { it.number > 0 && !it.canType && finishes(it.text) })
        val worked = touched && (!change.nothing || direct)
        // A message without a visible effect may still have gone out. That is not a failure to be tried again.
        val sure = !touched || worked || passage.touch == Touch.Sent && !serious
        val field = fieldAfter(after, element)?.content.orEmpty()
        // Typing what is there already changes nothing, but it is still a draft that has to go out.
        val typedText = (move as? Move.Type)?.takeIf { touched && element?.secret != true && (worked || same(field, it.text)) }?.text
        val key = element?.takeIf { move is Move.Type && !isSearch(it) }?.let { before.app to fieldName(it) }
        val reads = field.takeIf { typedText != null && it.isNotEmpty() && !same(it, typedText) }
        val result = when {
            passage.touch == Touch.Refused -> words.phoneRefused
            passage.touch == Touch.Missed -> words.missed + if (change.nothing) "" else " " + change.line
            !sure -> words.notSure
            reads != null -> words.fieldSays(reads)
            direct -> words.handedIn(words.list(opened.map { "${it.key}=${it.value}" }), change.line.takeIf { !change.nothing })
            else -> change.line
        }
        val trace = if (worked) Trace(reader.mark(before), element?.let { reader.selector(before, it) }, reader.mark(after)) else null
        val app = if (move is Move.OpenApp || move is Move.OpenPage) after.app else pending.app
        val line = pending.copy(result = result, app = app, sure = sure, worked = worked, risk = if (direct) maxOf(passage.risk, pageRisk(move)) else passage.risk, trace = trace)

        // Scrolling sends nothing, but the message from two steps ago may leave its field right now.
        val meanwhile = if (change.submitted == null && !change.nothing && doubt != null) wentOut(reader.compare(before, after, Move.Wait(), task.typed, task.lang)) else emptyMap()
        val sent = wentOut(change).ifEmpty { meanwhile }
        val late = sent.isNotEmpty() && (move is Move.Wait || meanwhile.isNotEmpty())
        drafts.keys.removeAll { it.second in sent }
        if (key != null && typedText != null) { if (typedText.isBlank()) drafts.remove(key) else drafts[key] = field.ifEmpty { typedText } }
        if (opened.isNotEmpty() && worked && !direct) {
            for (e in after.elements) if (holds(e, opened.values)) drafts[after.app to fieldName(e)] = e.content
        }
        val submitted = task.submitted + listOfNotNull(
            sent.takeIf { it.isNotEmpty() && !late }?.let { Submitted(line.step, before.app, it) },
            // When no other app came up, it did not happen in the app in front.
            opened.takeIf { direct }?.let { Submitted(line.step, if (after.app != before.app) after.app else (move as Move.OpenPage).name, it) },
        )
        val progress = learned || late || submitted.size > task.submitted.size || isNew(move, after, worked)
        learned = false
        task = task.copy(log = task.log + line, typed = draftsOn(after), submitted = submitted)
        if (late) sentLate(sent, before)
        if (!sure) doubt = Doubt(line.step, reader.mark(before), element?.let { reader.selector(before, it) })
        if (change.pageChanged) { addPage(); depth = 0 } else if (worked && move is Move.Scroll) depth = scrolledTo(move.direction)
        budget.step(worked || move is Move.Wait, progress)
        warn(guard.moved(move, line.did, element, before, after, worked, progress, line.step))
        report.save(task)
        report.show(Phase.Acting, words.doing(move, element), task)
        return worked && !change.pageChanged && passage.risk < Risk.ReachOut
    }

    /** A direct page that does more than show something. */
    private fun acts(move: Move) = pageRisk(move) > Risk.Look

    private fun pageRisk(move: Move) = if (move is Move.OpenPage) parts.pages().firstOrNull { it.name == move.name }?.risk ?: Risk.Look else Risk.Look

    /** A field that came up filled in and still waits for the last button. */
    private fun holds(e: Element, values: Collection<String>) = e.canType && !isSearch(e) && e.content.isNotBlank() && values.any { same(it, e.content) }

    /** Drafts of the app in front. A field that is still there and says something else no longer holds one. */
    private fun draftsOn(screen: Screen): Map<String, String> {
        fun here(key: Pair<String, String>) = key.first == screen.app || key.first.isEmpty()
        val mine = drafts.filterKeys(::here).entries.associate { it.key.second to it.value }
        val open = FinishCheck.unsent(mine, screen)
        drafts.keys.removeAll { here(it) && it.second !in open }
        return open
    }

    /** A screen never seen in this task. Typing makes every screen look new, and endless feeds never end. */
    private fun isNew(move: Move, after: Screen, worked: Boolean): Boolean {
        scrolls = if (move is Move.Scroll) scrolls + 1 else 0
        return seen.add(after.fingerprint) && worked && move !is Move.Type && move !is Move.Wait && scrolls <= 15
    }

    private suspend fun refuse(move: Move, element: Element?, why: String, deadEnd: Boolean = false): Boolean {
        val line = LogLine(step, written(move, element), words.did(move, element), words.notDone(why), screen.app, worked = false)
        task = task.copy(log = task.log + line)
        notice = why
        outdated = true
        guard.refused(move, element, screen, line.step, deadEnd)
        budget.step(worked = false, progress = false)
        report.save(task)
        report.show(Phase.Acting, words.thinking, task)
        return false
    }

    // ---- Guards

    private sealed interface Found {
        data class Yes(val move: Move, val element: Element?) : Found
        class No(val why: String) : Found
    }

    /** Turns what the model wrote into something that exists right now. */
    private suspend fun find(move: Move): Found {
        fun ok(p: Point?) = p != null && p.x in 0.0..1.0 && p.y in 0.0..1.0
        return when (move) {
            is Move.Tap -> if (move.element > 0) onScreen(move.element) { e -> move.copy(e.number, null, move.target.ifBlank { e.text }) }
                else if (ok(move.at) && brain.info.seesPictures) Found.Yes(move, null) else Found.No(words.noPlace())
            is Move.Hold -> if (move.element > 0) onScreen(move.element) { e -> move.copy(e.number, null, move.target.ifBlank { e.text }) }
                else if (ok(move.at) && brain.info.seesPictures) Found.Yes(move, null) else Found.No(words.noPlace())
            is Move.Type -> {
                fun into(e: Element) = move.copy(e.number, target = move.target.ifBlank { e.text.ifBlank { e.hint } })
                if (move.element > 0) {
                    val found = onScreen(move.element, ::into)
                    if (found is Found.Yes && found.element?.canType != true) Found.No(words.notAField(move.element)) else found
                } else {
                    val fields = screen.elements.filter { it.canType }
                    val e = fields.firstOrNull { it.focused } ?: fields.singleOrNull()
                    if (e == null) Found.No(words.notAField(0)) else Found.Yes(into(e), e)
                }
            }
            is Move.Scroll -> if (move.element > 0) onScreen(move.element) { e -> move.copy(element = e.number) } else Found.Yes(move, null)
            is Move.Drag -> if (ok(move.from) && ok(move.to)) Found.Yes(move, null) else Found.No(words.noPlace())
            is Move.OpenApp -> {
                val apps = parts.apps()
                val page = Names.page(move.name, parts.pages())
                val app = Names.app(move.name, apps)
                when {
                    page != null && apps.none { it.name == move.name } -> Found.Yes(Move.OpenPage(page.name), null)
                    app != null -> Found.Yes(Move.OpenApp(app.name), null)
                    apps.isEmpty() && move.name.isNotBlank() -> Found.Yes(move, null) // this phone can't list its apps
                    else -> Found.No(words.noSuchApp(move.name.short(30)))
                }
            }
            is Move.OpenPage -> Names.page(move.name, parts.pages())?.let { Found.Yes(move.copy(name = it.name), null) } ?: Found.No(words.noSuchPage(move.name.short(30)))
            else -> Found.Yes(move, null)
        }
    }

    private suspend fun onScreen(number: Int, use: (Element) -> Move): Found {
        val seen = offer ?: return Found.No(words.noElement(number))
        val shown = seen.shown.element(number) ?: return Found.No(words.noElement(number))
        val real = seen.onDisplay(number)
        val e = when {
            real == null -> bringIntoView(number, seen)
            seen.shown.look == screen.look -> real
            // An earlier move of this batch may have changed the numbers.
            else -> reader.find(screen, reader.selector(seen.shown, real))?.takeIf { it.number > 0 }
        }
        return if (e == null) Found.No(words.gone(shown.text.short(24))) else Found.Yes(use(e), e)
    }

    /** Why code won't let this move through, in words for the model. */
    private fun objection(move: Move, element: Element?): String? {
        if (guard.banned(move, element, screen, step)) return words.banned(words.did(move, element))
        val target = when (move) { is Move.Tap -> move.target; is Move.Hold -> move.target; is Move.Type -> move.target; else -> "" }
        if (element != null && Names.mismatch(target, element) && questioned.add("target $target ${element.text}")) {
            return words.wrongTarget(target.short(24), offer?.numberOf(element.number) ?: element.number, element.text.ifBlank { element.hint }.short(24))
        }
        val strange = unknownIn(move)
        val wrong = strange.filter { "wrong $it" in questioned }
        if (wrong.isNotEmpty()) return words.ownerSaysWrong(words.list(wrong))
        // The second time the owner is asked instead: it may be a sum they wanted.
        val new = strange.filter { questioned.add("number $it") }
        return if (new.isEmpty()) null else words.noSource(words.list(new))
    }

    private fun unknownIn(move: Move): List<String> = textOf(move)?.let { sources.allUnknownIn(it, parts.clock.local().date.year) }.orEmpty()

    private fun textOf(move: Move): String? = when (move) {
        is Move.Type -> move.text
        is Move.OpenPage -> move.values.values.joinToString("\n").ifEmpty { null }
        else -> null
    }

    private fun alreadySubmitted(move: Move, element: Element?): Submitted? {
        if (task.submitted.isEmpty()) return null
        val title = reader.mark(screen).title
        return when {
            move is Move.Type && element != null && !isSearch(element) -> Repeats.whileTyping(task, screen.app, title, task.typed.values + move.text)
            // The page in front has nothing to do with the one that is about to open.
            move is Move.OpenPage -> Repeats.samePage(task, move) ?: Repeats.whileTyping(task, null, "", move.values.values)
            move == Move.Enter || (move is Move.Tap && element != null && !element.canType && submits(element.text)) -> {
                val now = outgoing().values
                if (now.isEmpty()) Repeats.sameButton(task, screen.app, element?.text.orEmpty())?.takeIf(::samePageAs) else Repeats.beforeSubmit(task, screen.app, title, now)
            }
            else -> null
        }
    }

    /** 确定 on another page is another button. */
    private fun samePageAs(old: Submitted): Boolean = task.log.firstOrNull { it.step == old.step }?.trace?.before?.let { reader.matches(screen, it) } ?: true

    /** Questions that code asks before a move, whatever the model thinks. False: the model has to choose again. */
    private suspend fun ownerAgrees(move: Move, element: Element?): Boolean {
        val strange = unknownIn(move)
        if (strange.isNotEmpty()) {
            val answer = askOwner(Move.Ask(words.unknownNumber(words.list(strange)), listOf(words.useIt, words.wrong)))
            if (!words.agrees(answer, words.useIt)) {
                strange.forEach { questioned += "wrong $it" }
                notice = words.ownerSaysWrong(words.list(strange))
                return false
            }
            strange.forEach(sources::heard)
        }
        if (!mayRepeat(move, element)) return false
        return move !is Move.Tap || element == null || rightOne(move, element)
    }

    /** When nobody knows whether this was done before, only the owner may let it happen again. The answer holds. */
    private suspend fun mayRepeat(move: Move, element: Element?): Boolean {
        val handsIn = handsIn(move, element) && !screen.dialogOpen
        val last = task.log.lastOrNull { !it.sure && (it.did == words.did(move, element) || handsIn && mayHaveSent(it)) } ?: return true
        if (!acts(move) && (last.risk < Risk.ReachOut && move != Move.Enter && !handsIn || isNews(last.step))) return true

        val question = words.sureAgain(last.did)
        val told = task.log.lastOrNull { it.step > last.step && (it.move as? Move.Ask)?.question == question }
        if (told != null) return words.agrees(told.result.removePrefix(words.ownerSays("")), words.again) || refuse(move, element, words.ownerSaysDont(), deadEnd = true)
        // It may have gone through while the model was thinking. Then there is nothing to ask.
        if (questioned.add("looked ${last.step}")) {
            val seen = screen.fingerprint
            outdated = true
            lookAgain()
            if (screen.fingerprint != seen) return refuse(move, element, words.unsureStep(last.step))
        }
        if (words.agrees(askOwner(Move.Ask(question, listOf(words.again, words.better))), words.again)) return true
        notice = words.ownerSaysDont()
        return false
    }

    /** What stands in the fields now was typed after [step], and never before it. */
    private fun isNews(step: Int): Boolean {
        val before = task.log.filter { it.step < step }.flatMap(::texts)
        fun new(text: String) = before.none { same(it, text) }
        val now = outgoing().values
        return now.isNotEmpty() && now.all(::new) && task.log.filter { it.step > step }.flatMap(::texts).any(::new)
    }

    private fun texts(line: LogLine): Collection<String> = when (val m = line.move) {
        is Move.Type -> listOf(m.text)
        is Move.OpenPage -> m.values.values
        else -> emptyList()
    }

    /** What is about to go out: our drafts, or else what the owner had written there before. */
    private fun outgoing(): Map<String, String> =
        task.typed.ifEmpty { screen.elements.filter { it.canType && !it.secret && !isSearch(it) && it.content.isNotBlank() }.associate { fieldName(it) to it.content } }

    /** Several people with this name: the owner chooses once, and the choice holds. */
    private suspend fun rightOne(move: Move.Tap, element: Element): Boolean {
        val twins = Namesakes.of(offer?.shown, element, task, words) ?: Namesakes.of(screen, element, task, words) ?: return true
        val name = twins.name.lowercase()
        if (questioned.add("name $name")) picked[name] = askOwner(Move.Ask(words.namesakes(twins.name, twins.rows.size), twins.rows))
        val wanted = picked[name] ?: return true
        if (wanted == twins.tapped) return true
        // An answer in the owner's own words is for the model to understand.
        if (wanted !in twins.rows && "told $name" in questioned) return true
        questioned += "told $name"
        return refuse(move, element, words.ownerSays(wanted), deadEnd = wanted in twins.rows)
    }

    // ---- The owner

    private suspend fun ask(move: Move.Ask) {
        val question = move.question.trim()
        val before = task.log.firstOrNull { it.worked && it.move is Move.Ask && same(it.move.question, question) }
        when {
            question.isEmpty() || !mayAsk() && before == null -> refuse(move, null, words.enoughQuestions())
            before != null -> refuse(move, null, words.askedBefore(before.result))
            else -> notice = words.ownerSays(askOwner(move))
        }
    }

    private suspend fun askOwner(move: Move.Ask): String {
        val answer = parts.owner.answer(move.question, move.choices)
        stillWanted()
        if (answer.isNullOrBlank()) notDone(words.noAnswer(), keep = true)
        budget.ownerSpoke()
        outdated = true
        sources.heard(answer)
        val line = LogLine(step, move, words.did(move, null), words.ownerSays(answer), screen.app)
        task = task.copy(log = task.log + line, ownerSaid = task.ownerSaid + answer)
        budget.step(worked = true, progress = false)
        report.save(task)
        report.show(Phase.Acting, words.thinking, task)
        return answer
    }

    private suspend fun handOver(move: Move.HandOver) {
        val reason = move.reason.trim().ifEmpty { words.overToYou }
        val finished = parts.owner.takeOver(reason)
        stillWanted()
        val line = LogLine(step, move.copy(reason = reason), words.did(move.copy(reason = reason), null), "", screen.app, risk = Risk.OwnerOnly)
        ownerDid(line, screen, null, finished, reason)
    }

    private suspend fun ownerDid(line: LogLine, before: Screen, element: Element?, finished: Boolean, what: String) {
        if (!finished) notDone(words.yours(what), keep = true)
        budget.ownerSpoke(goOn = true)
        val sent = lookAndCompare()
        drafts.keys.removeAll { it.second in sent }
        val trace = Trace(reader.mark(before), element?.let { reader.selector(before, it) }, reader.mark(screen))
        task = task.copy(
            log = task.log + line.copy(result = words.ownerDid(screen.title), sure = true, worked = true, risk = Risk.OwnerOnly, trace = trace),
            typed = draftsOn(screen),
            submitted = if (sent.isEmpty()) task.submitted else task.submitted + Submitted(line.step, before.app, sent),
        )
        budget.step(worked = true, progress = true)
        arrive()
        notice = words.ownerDid(screen.title)
        report.save(task)
        report.show(Phase.Acting, words.thinking, task)
    }

    // ---- Done

    /**
     * An ending is a statement about the screen, so it has to be the screen of now. Android's Settings show a switch as
     * off for up to a second before they know better, and "Bluetooth was off already" was said that way.
     */
    private suspend fun stillSo(end: Move): Boolean {
        val judged = screen.fingerprint
        outdated = true
        lookAgain()
        if (screen.fingerprint == judged || reopened >= 2) return true
        reopened++
        refuse(end, null, words.changedMeanwhile())
        return false
    }

    private suspend fun claim(done: Move.Done) {
        if (!stillSo(done)) return
        val answer = done.answer.trim()
        if (screen.dialogOpen) { delay(700); outdated = true; lookAgain() } // it may have closed by itself
        val why = finish.refuse(task.copy(typed = drafts.entries.associate { it.key.second to it.value }), screen)
        if (why != null) { refuse(done, null, why); return }
        // A number in the answer that never stood on the phone.
        val invented = sources.unknownIn(answer, parts.clock.local().date.year) != null
        if (strong && (invented || finish.doubtful || finish.worthALook(task))) {
            report.show(Phase.Checking, words.checking, task)
            val verdict = try {
                patiently(tries = 2) { brain.check(FinishCheck.input(task, eyes.latest.toList(), answer)) }
            } catch (_: BrainFailure) {
                null
            }
            if (verdict == null) over(Ending.Done(words.maybeDone(answer), certain = false))
            paid(verdict.usage)
            if (!verdict.allMet) {
                val missing = finish.reject(words.checkSays(verdict.missing))
                if (missing == null) over(Ending.Done(words.maybeDone(answer), certain = false))
                refuse(done, null, missing)
                return
            }
            if (verdict.extra.isNotBlank()) over(Ending.Done(words.alsoDone(answer, verdict.extra.trim()), certain = false))
            if (!screen.dialogOpen) over(Ending.Done(answer.ifEmpty { words.done }))
        }
        if (finish.doubtful || !strong && (invented || !finish.believable(task))) over(Ending.Done(words.maybeDone(answer), certain = false))
        over(Ending.Done(answer.ifEmpty { words.done }))
    }

    // ---- Lists

    private suspend fun readList() {
        if (guard.banned(Move.ReadList, null, screen, step)) { refuse(Move.ReadList, null, words.notAllowed()); return }
        val before = screen
        report.show(Phase.Acting, words.readingList, task)
        // From the top, or the rows above would be missing.
        do { val again = depth > 0 && scroll(Direction.Up) } while (again)
        val rows = ListRows().apply { add(screen) }
        var pages = 0
        while (pages < 15 && scroll(Direction.Down)) { rows.add(screen); pages++ }
        val list = words.wholeList(rows.all, pages < 15)
        // A brain shows the newest list in full. In later steps only its beginning is left.
        if (list.length > SHOWN_IN_LOG) warn(words.listBelow())
        val line = LogLine(step, Move.ReadList, words.did(Move.ReadList, null), list, before.app, trace = Trace(reader.mark(before), null, reader.mark(screen)))
        task = task.copy(log = task.log + line)
        val progress = seen.add("list ${before.fingerprint}")
        budget.step(worked = true, progress)
        warn(guard.moved(Move.ReadList, line.did, null, before, screen, worked = progress, progress, line.step))
        report.save(task)
        report.show(Phase.Acting, words.thinking, task)
    }

    /** True when something else came into view. */
    private suspend fun scroll(direction: Direction): Boolean {
        val before = screen
        stillWanted()
        val passage = gate.pass(Move.Scroll(direction), before, task, task.lang)
        stillWanted()
        if (passage == Passage.Interrupted) throw HandsOff()
        if (passage !is Passage.Moved || passage.touch == Touch.Refused) return false
        val moved = !eyes.settle(before, Move.Scroll(direction), emptyMap()).nothing && screen.fingerprint != before.fingerprint
        depth = if (moved) scrolledTo(direction) else if (direction == Direction.Up) 0 else depth
        if (!strong && wholePage.knows(screen)) wholePage.add(screen)
        return moved
    }

    private fun scrolledTo(direction: Direction) = when (direction) { Direction.Down -> depth + 1; Direction.Up -> maxOf(depth - 1, 0); else -> depth }

    private suspend fun wholeOffer(): Offer {
        if (!wholePage.knows(screen)) {
            if (!screen.moreBelow || screen.dialogOpen || screen.blind) return Offer(screen)
            report.show(Phase.Acting, words.readingList, task)
            wholePage.start(screen)
            for (page in 1..6) if (!scroll(Direction.Down) || !wholePage.knows(screen)) break
        }
        return wholePage.offer(screen)
    }

    private suspend fun bringIntoView(number: Int, offer: Offer): Element? {
        val selector = offer.far[number] ?: return null
        for (direction in listOf(Direction.Up, Direction.Down)) {
            var pages = 0
            while (pages++ < 8 && (direction == Direction.Down || depth > 0) && scroll(direction)) {
                reader.find(screen, selector)?.takeIf { it.number > 0 }?.let { return it }
            }
        }
        wholePage.forget() // the list has changed, so read it again instead of offering what is gone
        return null
    }

    // ---- Small things

    private fun fieldAfter(after: Screen, element: Element?): Element? =
        element?.let { e -> after.elements.firstOrNull { it.canType && fieldName(it) == fieldName(e) } }

    private fun appOf(move: Move, screen: Screen) = if (move is Move.OpenApp) move.name else screen.app

    private fun addPage() {
        val inside = screen.elements.map { it.text }.filter { it.isNotBlank() && it != screen.title }.take(3).map { it.short(12) }
        val name = screen.title.ifBlank { screen.raw.appName }
        if (name.isBlank() || task.pages.any { it == name || it.startsWith(name + words.aside("").first()) }) return
        task = task.copy(pages = (task.pages + (if (inside.isEmpty()) name else name + words.aside(words.list(inside))).short(60)).takeLast(30))
    }

    private companion object {
        /** Prompts cut a result line somewhere above this. */
        const val SHOWN_IN_LOG = 270
    }

    private suspend fun stillWanted() = currentCoroutineContext().ensureActive()
}

/**
 * Waits for [block], but lets go at once on a stop, even when the block can't be cancelled, as with a model
 * library in another language. Whatever it answers later goes nowhere.
 */
internal suspend fun <T> letGoOnStop(block: suspend () -> T): T {
    val work = CoroutineScope(currentCoroutineContext().minusKey(Job)).async { runCatching { block() } }
    try {
        return work.await().getOrThrow()
    } finally {
        work.cancel()
    }
}
