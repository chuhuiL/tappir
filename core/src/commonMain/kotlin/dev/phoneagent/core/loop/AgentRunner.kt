package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Agent
import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Goal
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.MoveGate
import dev.phoneagent.core.contract.OpenQuestion
import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.Owner
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.PhoneListener
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Question
import dev.phoneagent.core.contract.Reply
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteWalker
import dev.phoneagent.core.contract.SaveDraft
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.Settings
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutMaker
import dev.phoneagent.core.contract.ShortcutStore
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.TextFiles
import dev.phoneagent.core.contract.Walk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.random.Random

/**
 * Runs one task at a time and is the one place all surfaces talk to. Every method may be called from any
 * thread and returns at once.
 *
 * It is also the [Owner] for the safety gate: a question is put into [state], and [reply] answers it. The gate
 * needs the owner and the runner needs the gate, so the gate is made here, by the function that is passed in.
 */
class AgentRunner(
    private val scope: CoroutineScope,
    gate: (Owner) -> MoveGate,
    private val reader: ScreenReader,
    /** The model to use now, or null when none is set up. */
    private val brain: suspend () -> Brain?,
    private val walker: RouteWalker,
    private val shortcuts: ShortcutStore,
    private val maker: ShortcutMaker,
    files: TextFiles,
    private val clock: Clock,
    private val platform: Platform,
    private val settings: () -> Settings,
    private val lang: () -> Lang,
    private val apps: () -> List<AppInfo>,
    private val pages: () -> List<PageInfo>,
    private val appVersion: (app: String) -> String = { "" },
    private val hints: (app: String, lang: Lang) -> List<String> = { _, _ -> emptyList() },
    private val limits: Limits = Limits(),
) : Agent, Owner, PhoneListener {
    private val store = TaskStore(files, clock)
    private val spending = Spending(files, clock)
    private val _state = MutableStateFlow(AgentState())
    private val current = MutableStateFlow<Session?>(null)
    private val last = MutableStateFlow<Pair<TaskRecord, Ending>?>(null)

    val gate: MoveGate = gate(this)

    override val state: StateFlow<AgentState> = _state.asStateFlow()

    private val words get() = Words(lang())

    /** One run, from a request to its ending. */
    private class Session(val id: String) {
        lateinit var job: Job
        /** The one it replaced, until that one has left. */
        @Volatile var before: Session? = null
        val task = MutableStateFlow<TaskRecord?>(null)
        /** The question that is open right now. */
        val waiting = MutableStateFlow<Waiting?>(null)
        /** The part that a finger on the screen interrupts. */
        val leg = MutableStateFlow<Job?>(null)
        val touches = MutableStateFlow(0)
        @Volatile var fingerprint = ""
        @Volatile var ended = false
        /** An approval ran out of time, so the owner may want to go on later. */
        @Volatile var unanswered = false
        /** A finger came down during the current leg. */
        @Volatile var touched = false
    }

    private sealed interface Waiting {
        class Approval(val id: Long, val yes: CompletableDeferred<Boolean> = CompletableDeferred()) : Waiting
        class Words(val said: CompletableDeferred<String> = CompletableDeferred()) : Waiting
        class Step(val finished: CompletableDeferred<Boolean> = CompletableDeferred()) : Waiting
    }

    // ---- Agent

    override fun start(said: String) {
        val text = said.trim()
        if (text.isEmpty()) return
        begin(text) { s ->
            openGate()
            drive(s, TaskRecord(s.id, text, lang(), clock.nowMs()), null)
        }
    }

    override fun runShortcut(id: String, values: Map<String, String>) {
        val shortcut = shortcuts.get(id)
        begin(shortcut?.name.orEmpty()) { s ->
            if (shortcut == null) finish(s, Ending.NotDone(words.shortcutGone)) else walkThenDrive(s, shortcut, values)
        }
    }

    override fun reply(reply: Reply) {
        when (val w = current.value?.waiting?.value) {
            is Waiting.Approval -> if (reply is Reply.Approve) w.yes.complete(reply.yes && reply.questionId == w.id)
            is Waiting.Words -> if (reply is Reply.Say && reply.text.isNotBlank()) w.said.complete(reply.text.trim())
            is Waiting.Step -> if (reply is Reply.HandedBack) w.finished.complete(reply.finished)
            null -> Unit
        }
    }

    override fun stop() = halt(keep = false) { Ending.Stopped(words.stopped(it.steps)) }

    override fun dismiss() {
        _state.update { if (it.ending != null) AgentState() else it }
    }

    // ---- More for the app around it

    /** Call when the app comes to the front. Asks whether to go on with a task that a crash or a lock cut off. */
    fun offerUnfinished() {
        val seen = current.value
        if (_state.value.phase != Phase.Idle) return
        scope.launch {
            val old = store.unfinished() ?: return@launch
            if (_state.value.phase == Phase.Idle) begin(old.task.said, onlyAfter = seen, offer = true) { s -> offer(s, old) }
        }
    }

    /** What the finished task looks like as a shortcut, or null. */
    fun draft(): SaveDraft? = last.value?.let { (task, ending) -> draftOf(task, ending) }

    // ---- PhoneListener. Pass these on from the driver.

    /** A finger on the screen: hands off at once, then go on only if the owner changed nothing. */
    override fun ownerTouched() {
        val s = current.value ?: return
        s.touches.update { it + 1 }
        if (_state.value.phase !in MOVING) return
        s.touched = true
        gate.stop()
        s.leg.value?.cancel()
    }

    override fun phoneLocked() = halt(keep = true) { Ending.Stopped(words.locked(it.steps)) }

    override fun controlLost(reason: String) = halt(keep = true) { Ending.NotDone(words.lostControl(reason), partly = it.steps.any { line -> line.worked }) }

    // ---- Owner

    override suspend fun approve(question: Question): Boolean {
        val s = asking() ?: return false
        val w = Waiting.Approval(question.id)
        // Set first: the gate has its own time limit and may cut this call off.
        s.unanswered = true
        val answer = waitFor(s, w, limits.answerMs, w.yes) { it.copy(phase = Phase.Asking, now = words.yourCall, question = question) }
        if (answer != null) s.unanswered = false
        return answer == true
    }

    override suspend fun answer(question: String, choices: List<String>): String? {
        val s = asking() ?: return null
        return answer(s, question, choices, limits.answerMs)
    }

    override suspend fun takeOver(reason: String): Boolean {
        val s = asking() ?: return false
        val w = Waiting.Step()
        return waitFor(s, w, limits.handOverMs, w.finished) { it.copy(phase = Phase.HandedOver, now = words.overToYou, handOver = reason) } == true
    }

    /** The session that may ask now. A stopped task can't open a question in the next one. */
    private suspend fun asking(): Session? {
        currentCoroutineContext().ensureActive()
        return current.value?.takeIf { !it.ended }
    }

    private suspend fun answer(s: Session, question: String, choices: List<String>, limitMs: Long): String? {
        val w = Waiting.Words()
        return waitFor(s, w, limitMs, w.said) { it.copy(phase = Phase.Asking, now = words.yourCall, openQuestion = OpenQuestion(question, choices)) }
    }

    private suspend fun <T> waitFor(s: Session, w: Waiting, limitMs: Long, reply: CompletableDeferred<T>, show: (AgentState) -> AgentState): T? {
        s.waiting.value = w
        publish(s, show)
        try {
            return withTimeoutOrNull(limitMs) { reply.await() }
        } finally {
            s.waiting.compareAndSet(w, null)
            publish(s) { it.copy(phase = Phase.Acting, now = words.thinking, question = null, openQuestion = null, handOver = null) }
        }
    }

    // ---- State

    /** A task that is over or was replaced can't change the state any more. */
    private fun publish(s: Session, change: (AgentState) -> AgentState) =
        _state.update { if (current.value === s && it.taskId == s.id && it.ending == null) change(it) else it }

    /** True when this call ended the task, false when it had ended before. */
    private fun end(s: Session, ending: (AgentState) -> Ending, canSave: Boolean = false, task: TaskRecord? = null): Boolean {
        s.ended = true
        while (true) {
            val old = _state.value
            if (current.value !== s || old.taskId != s.id || old.ending != null) return false
            val new = old.copy(
                phase = Phase.Finished, now = "", question = null, openQuestion = null, handOver = null, ending = ending(old), replaying = false, canSave = canSave,
                steps = task?.log ?: old.steps, usage = task?.usage ?: old.usage,
            )
            if (_state.compareAndSet(old, new)) return true
        }
    }

    // ---- Sessions

    /** The new task takes over at once; the old one is cut off, and can no longer reach the phone or the state. */
    private fun begin(said: String, onlyAfter: Session? = null, offer: Boolean = false, work: suspend (Session) -> Unit) {
        val s = Session("t-${clock.nowMs().toString(36)}-${Random.nextInt(0x10000).toString(36)}")
        s.job = scope.launch(start = CoroutineStart.LAZY) {
            // The gate has one door. It opens again only when every older task has left, or is hopelessly stuck.
            withTimeoutOrNull(2_000) { generateSequence(s.before) { it.before }.forEach { it.job.cancel(); it.job.join() } }
            s.before = null
            try {
                work(s)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                finish(s, Ending.NotDone(words.broke, partly = _state.value.steps.any { it.worked }), keep = true)
            }
        }
        do {
            val old = if (offer) onlyAfter else current.value
            s.before = old
            val mine = current.compareAndSet(old, s)
            if (!mine && offer) { s.job.cancel(); return }
        } while (!mine)
        gate.stop()
        s.before?.let { old ->
            old.job.cancel()
            if (!old.ended) scope.launch { store.delete(old.id) }
            old.ended = true
        }
        if (!offer) last.value = null
        _state.update { if (current.value === s) AgentState(Phase.Thinking, s.id, said, words.starting) else it }
        // A stop from another thread may have come before there was anything to show.
        if (s.job.isCancelled) end(s, { Ending.Stopped(words.stopped(emptyList())) })
        s.job.start()
    }

    private suspend fun openGate() {
        currentCoroutineContext().ensureActive()
        gate.open()
        if (!currentCoroutineContext().isActive) gate.stop() // a stop came in between
        currentCoroutineContext().ensureActive()
    }

    private fun halt(keep: Boolean, ending: (AgentState) -> Ending) {
        gate.stop()
        val s = current.value ?: return
        s.job.cancel()
        if (end(s, ending) && !keep) scope.launch { store.delete(s.id) }
    }

    private suspend fun finish(s: Session, ending: Ending, task: TaskRecord? = null, keep: Boolean = false) {
        currentCoroutineContext().ensureActive()
        gate.stop()
        val stays = keep || s.unanswered && ending !is Ending.Done
        if (stays && task != null) store.save(task)
        val canSave = task != null && quietly { draftOf(task, ending) } != null
        if (!end(s, { ending }, canSave, task)) return
        if (task != null) last.value = task to ending
        // Also when the next task cuts this one off right now: a finished task must never be offered again.
        if (!stays) withContext(NonCancellable) { store.delete(s.id) }
    }

    private fun draftOf(task: TaskRecord, ending: Ending): SaveDraft? =
        if (task.shortcutId != null || ending !is Ending.Done) null else maker.draft(task, ending, platform, versionFor(task))

    private fun versionFor(task: TaskRecord): String {
        val app = task.log.filter { it.worked && it.app.isNotEmpty() }.groupingBy { it.app }.eachCount().maxByOrNull { it.value }?.key
        return if (app == null) "" else appVersion(app)
    }

    /** Runs the model loop until the task ends, across pauses. */
    private suspend fun drive(s: Session, task: TaskRecord, firstNotice: String?, noBrain: String = words.noBrain) {
        val sources = Sources()
        val report = object : LoopReport {
            override suspend fun save(task: TaskRecord) { s.task.value = task; store.save(task) }
            override fun show(phase: Phase, now: String, task: TaskRecord) = publish(s) { it.copy(phase = phase, now = now, steps = task.log, usage = task.usage) }
            override fun looked(screen: Screen) { s.fingerprint = screen.fingerprint }
        }
        report.save(task)
        var notice = firstNotice
        while (true) {
            val now = s.task.value ?: task
            val brain = brain() ?: return finish(s, Ending.NotDone(noBrain, partly = now.log.any { it.worked }), now, keep = now.log.isNotEmpty())
            val parts = LoopParts(gate, this, reader, clock, spending, settings, apps, pages, hints, limits)
            val end = leg(s) { AgentLoop(parts, brain, now, sources, report).run(notice) }
            if (end != null) {
                if (end.ending.let { it is Ending.Done && it.certain }) quietly { learnRoute(end.task, end.ending) }
                return finish(s, end.ending, end.task, end.keep)
            }
            notice = pause(s) ?: return
        }
    }

    /** Null when a finger on the screen cut it off. */
    private suspend fun <T : Any> leg(s: Session, block: suspend () -> T?): T? = supervisorScope {
        s.touched = false
        val work = async { block() }
        s.leg.value = work
        try {
            work.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive() // a real stop goes on from here
            if (!s.touched) throw IllegalStateException("The phone did not answer in time", e)
            null
        } finally {
            s.leg.value = null
        }
    }

    /** Hands off. Goes on by itself when the owner changed nothing, asks when they did. Null: the task is over. */
    private suspend fun pause(s: Session): String? {
        publish(s) { it.copy(phase = Phase.Paused, now = words.youFirst, question = null, openQuestion = null, handOver = null, replaying = false) }
        val from = clock.nowMs()
        suspend fun page() = reader.read(gate.look(false), lang()).fingerprint
        // A route is walked without telling us its looks, so there the page of this moment has to do.
        val before = s.fingerprint.ifEmpty { page() }
        suspend fun unchanged() = page() == before
        var goOn = false
        while (!goOn) {
            val touches = s.touches.value
            delay(1_500)
            if (s.touches.value != touches) continue
            if (!unchanged()) break
            delay(3_000)
            goOn = s.touches.value == touches && unchanged()
        }
        val task = s.task.value
        if (!goOn) {
            val answer = answer(s, words.youTouched, listOf(words.resume, words.forget), limits.resumeMs)
            if (answer == null) { finish(s, Ending.NotDone(words.noAnswer(), partly = true), task, keep = true); return null }
            if (!words.agrees(answer, words.resume)) { finish(s, Ending.Stopped(words.stopped(task?.log.orEmpty())), task); return null }
        }
        openGate()
        return resumeNotice(task, from)
    }

    private fun resumeNotice(task: TaskRecord?, sinceMs: Long) =
        words.resumed((clock.nowMs() - sinceMs) / 60_000, task?.log?.lastOrNull()?.takeIf { !it.sure }?.step)

    private suspend fun offer(s: Session, old: TaskStore.Saved) {
        val answer = answer(s, words.unfinished(old.task.said), listOf(words.resume, words.forget), limits.resumeMs)
        if (words.agrees(answer, words.resume)) {
            val task = old.task.copy(id = s.id)
            store.save(task)
            store.delete(old.task.id)
            openGate()
            return drive(s, task, resumeNotice(task, old.savedAtMs))
        }
        if (answer != null) store.delete(old.task.id)
        s.ended = true
        _state.update { if (it.taskId == s.id) AgentState() else it }
    }

    // ---- Shortcuts

    private suspend fun walkThenDrive(s: Session, shortcut: Shortcut, values: Map<String, String>) {
        if (shortcut.origin == Origin.Imported && shortcut.routes.none { it.lastGoodMs > 0 }) {
            val answer = answer(s, words.firstRun(shortcut.name), listOf(words.begin, words.notNow), limits.answerMs)
            if (!words.agrees(answer, words.begin)) return finish(s, Ending.Stopped(words.ownerStopped(emptyList())))
        }
        val filled = shortcut.blanks.associate { b ->
            val value = values[b.name]?.takeIf { it.isNotBlank() } ?: b.usual.ifBlank { null } ?: answer(s, words.blank(b.name), b.choices, limits.answerMs)
            b.name to (value ?: return finish(s, Ending.Stopped(words.noAnswer())))
        }
        val task = TaskRecord(
            s.id, ShortcutRuns.fill(shortcut.sentence, filled), lang(), clock.nowMs(),
            goals = shortcut.goals.mapIndexed { i, g -> Goal(i + 1, ShortcutRuns.fill(g, filled)) }, shortcutId = shortcut.id, blanks = filled,
        )
        publish(s) { it.copy(said = task.said) }
        s.task.value = task
        store.save(task)
        openGate()
        val route = shortcut.routes.firstOrNull { it.platform == platform && it.steps.isNotEmpty() } ?: return drive(s, task, null)

        publish(s) { it.copy(phase = Phase.Acting, replaying = true) }
        // A closed gate ends the walk by itself, perhaps before the finger that closed it cancels it.
        val walk = leg(s) { walk(s, route, task) }?.takeUnless { s.touched && it is Walk.Ended && it.ending is Ending.Stopped }
        publish(s) { it.copy(replaying = false) }
        when (walk) {
            null -> {
                val notice = pause(s) ?: return
                val now = s.task.value ?: task
                drive(s, now, routeNotice(now, notice))
            }
            is Walk.Finished -> {
                changeRoute(shortcut.id) { it.copy(lastGoodMs = clock.nowMs(), misses = 0) }
                finish(s, Ending.Done(words.routeDone(shortcut.name)), walk.task)
            }
            is Walk.Ended -> finish(s, walk.ending, walk.task)
            is Walk.Lost -> {
                val planned = ShortcutRuns.leavesTheRest(route, walk.atStep)
                if (!planned) changeRoute(shortcut.id) { r -> r.copy(misses = r.misses + 1).takeIf { it.misses < ShortcutRuns.MOST_MISSES } }
                publish(s) { it.copy(now = if (planned) words.readingOn else words.takingOver, steps = walk.task.log) }
                val page = walk.task.log.lastOrNull()?.trace?.after?.title?.ifBlank { null } ?: shortcut.name
                drive(s, walk.task, routeNotice(walk.task, walk.why), if (planned) words.noBrainToRead(page) else words.noBrainForThis(page))
            }
        }
    }

    private fun routeNotice(task: TaskRecord, why: String): String? {
        val done = if (task.log.any { it.worked }) words.routeSoFar else ""
        val unsure = task.log.lastOrNull()?.takeIf { !it.sure }?.let { words.unsureStep(it.step) }.orEmpty()
        return listOf(done, why, unsure.takeIf { it !in why }.orEmpty()).filter { it.isNotBlank() }.joinToString(" ").ifEmpty { null }
    }

    private suspend fun walk(s: Session, route: Route, task: TaskRecord): Walk = coroutineScope {
        val saver = launch { s.task.filterNotNull().collect(store::save) }
        try {
            walker.walk(route, task, gate) { now, doing ->
                s.task.value = now
                publish(s) { it.copy(phase = Phase.Acting, now = doing, steps = now.log) }
            }
        } finally {
            saver.cancel()
        }
    }

    /** Null forgets the route. The sentence stays, so the shortcut still works through the model. */
    private suspend fun changeRoute(id: String, change: (Route) -> Route?) = quietly {
        shortcuts.get(id)?.let { now -> shortcuts.save(now.copy(routes = now.routes.mapNotNull { if (it.platform == platform) change(it) else it })) }
    }

    /** The model found the way: that way is the new route. */
    private suspend fun learnRoute(task: TaskRecord, ending: Ending) {
        val old = shortcuts.get(task.shortcutId ?: return) ?: return
        val made = maker.draft(task, ending, platform, versionFor(task))?.shortcut ?: return
        val route = made.routes.firstOrNull { it.platform == platform }?.let { ShortcutRuns.withBlanksOf(it, made, old, task.blanks) } ?: return
        if (route.steps.isEmpty()) return
        // One miss, because this run did need the model. The next clean walk sets it back.
        shortcuts.save(old.copy(routes = old.routes.filter { it.platform != platform } + route.copy(lastGoodMs = clock.nowMs(), misses = 1)))
    }

    private companion object {
        val MOVING = setOf(Phase.Thinking, Phase.Acting, Phase.Checking)
    }
}
