package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.*
import dev.phoneagent.core.fake.FakeFiles
import dev.phoneagent.core.fake.FakePage
import dev.phoneagent.core.fake.FakePhone
import dev.phoneagent.core.fake.row
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone

/** Reads the fake phone in the simplest way that still behaves like the real one. */
class FakeReader : ScreenReader {
    override fun read(raw: RawScreen, lang: Lang): Screen {
        var n = 0
        val elements = raw.nodes.filter { !it.scrollable }.map { node ->
            val role = when (node.kind) {
                NodeKind.Button -> Role.Button; NodeKind.Input -> Role.Input; NodeKind.Toggle -> Role.Toggle
                NodeKind.Title -> Role.Title; NodeKind.Text -> Role.Text; else -> Role.Item
            }
            Element(
                if (node.tappable || node.editable) ++n else 0, node.ref, role, if (role == Role.Input) node.hint else node.text,
                content = if (role == Role.Input) node.text else "", on = node.checked, viewId = node.viewId, box = node.box,
                canTap = node.tappable, canType = node.editable, focused = node.focused, secret = node.secret,
            )
        }
        val print = raw.app + raw.page + elements.joinToString { "${it.role}${it.text}${it.content}${it.on}" }
        return Screen(raw, if (raw.page.isEmpty()) raw.appName else "${raw.appName} · ${raw.page}", elements, raw.page.startsWith("弹窗"), raw.nodes.any { it.scrollable && it.state == "more" }, print, raw.nodes.isEmpty())
    }

    override fun compare(before: Screen, after: Screen, move: Move, typed: Map<String, String>, lang: Lang): Change {
        if (before.fingerprint == after.fingerprint) return Change("屏幕没有变化（看了三次）", nothing = true)
        val left = typed.filter { (field, text) ->
            before.elements.any { it.text == field && it.content == text } && after.elements.none { it.canType && it.content == text }
        }
        val button = (move as? Move.Tap)?.let { before.element(it.element)?.text } ?: if (move == Move.Enter) "回车" else if (move is Move.Wait) "等" else null
        val submitted = left.takeIf { it.isNotEmpty() && button != null && button !in setOf("取消", "返回") }
        val where = "现在是 ${after.title}"
        val line = if (submitted != null) "已提交：" + submitted.entries.joinToString("，") { "${it.key}=${it.value}" } + "。" + where else where
        return Change(line, pageChanged = before.title != after.title || before.app != after.app, submitted = submitted)
    }

    override fun mark(screen: Screen) = PageMark(screen.app, screen.title)
    override fun matches(screen: Screen, mark: PageMark) = screen.app == mark.app && screen.title == mark.title
    override fun selector(screen: Screen, element: Element) =
        Selector(element.role, element.text, element.viewId, nth = alike(screen, element.role, element.text, element.viewId).indexOf(element))

    override fun find(screen: Screen, selector: Selector) = alike(screen, selector.role, selector.text, selector.viewId).getOrNull(selector.nth)

    private fun alike(s: Screen, role: Role, text: String, id: String) = s.elements.filter { it.role == role && it.text == text && it.viewId == id }
}

/** Behaves like the real gate is specified: closed after stop, asks from ReachOut on, approves once. */
class FakeGate(private val phone: FakePhone, private val owner: Owner, private val risk: (Move, Element?) -> Risk = ::usualRisk) : MoveGate {
    private var generation = 0L
    private var open = false
    val passed = mutableListOf<Move>()
    var beforeAct: suspend () -> Unit = {}
    /** Why the gate won't let a move through, such as a screen that has changed since the model saw it. */
    var refuses: suspend (Move, Screen) -> String? = { _, _ -> null }

    @OptIn(OnlyTheGate::class)
    override suspend fun pass(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Passage {
        if (!open) return Passage.Interrupted
        val mine = generation
        val element = when (move) { is Move.Tap -> screen.element(move.element); is Move.Type -> screen.element(move.element); else -> null }
        val r = risk(move, element)
        if (r == Risk.Never) return Passage.Refused("不能动这里")
        refuses(move, screen)?.let { return Passage.Refused(it) }
        if (r == Risk.OwnerOnly) return Passage.HandedBack(owner.takeOver("付款"))
        if (r >= Risk.ReachOut) {
            val q = Question(++questions, r, element?.text ?: "发送", content = task.typed.values.joinToString())
            // The real gate has the same time limit as the runner, and is first.
            if (withTimeoutOrNull(90_000) { owner.approve(q) } != true) return Passage.Declined(q)
        }
        beforeAct()
        if (!open || mine != generation) return Passage.Interrupted
        passed += move
        return Passage.Moved(phone.act(Approved(move, screen, element, null, mine)), r)
    }

    private var questions = 0L
    override suspend fun look(withPicture: Boolean) = phone.look(withPicture)
    override suspend fun awaitRest(quietMs: Long, limitMs: Long) = phone.awaitRest(quietMs, limitMs)
    override fun stop() { open = false; generation++; phone.stop() }
    override fun open(): Long { open = true; return ++generation }
}

fun usualRisk(move: Move, element: Element?): Risk = when {
    move is Move.Tap && element?.text in setOf("发送", "提交") -> Risk.ReachOut
    move is Move.Tap && element?.text == "付款" -> Risk.OwnerOnly
    move is Move.Tap && (element?.text == "保存" || element?.role == Role.Toggle) -> Risk.Edit
    else -> Risk.Look
}

class FakeOwner(var approves: Boolean = true, val answers: ArrayDeque<String?> = ArrayDeque()) : Owner {
    val questions = mutableListOf<String>()
    val choices = mutableListOf<List<String>>()
    val approved = mutableListOf<Question>()
    var takesOver = true
    override suspend fun approve(question: Question): Boolean { approved += question; return approves }
    override suspend fun answer(question: String, choices: List<String>): String? { questions += question; this.choices += choices; return answers.removeFirstOrNull() }
    override suspend fun takeOver(reason: String): Boolean { questions += reason; return takesOver }
}

/** Plays a script; the last line repeats, as a small model at temperature 0 does. */
class ScriptedBrain(strong: Boolean = true, private vararg val script: suspend (StepInput) -> StepAnswer) : Brain {
    override val info = BrainInfo("b", "b", strong, seesPictures = strong, onDevice = !strong)
    val inputs = mutableListOf<StepInput>()
    val checks = mutableListOf<CheckInput>()
    var onCheck: suspend (Int) -> CheckAnswer = { CheckAnswer(true) }
    override suspend fun step(input: StepInput): StepAnswer { inputs += input; return script[minOf(inputs.size, script.size) - 1](input) }
    override suspend fun check(input: CheckInput): CheckAnswer { checks += input; return onCheck(checks.size) }
    override suspend fun ask(shot: OneShot) = OneShotAnswer("")
}

fun say(vararg moves: Move): suspend (StepInput) -> StepAnswer = { StepAnswer(moves = moves.toList()) }

/** Taps what says [text], or gives up when the model isn't shown such a thing. */
fun tap(text: String): suspend (StepInput) -> StepAnswer = { StepAnswer(moves = listOf(it.number(text)?.let { n -> Move.Tap(n) } ?: Move.GiveUp("没看到$text"))) }

fun type(field: String, text: String): suspend (StepInput) -> StepAnswer = { StepAnswer(moves = listOf(Move.Type(it.number(field) ?: 99, text))) }

fun StepInput.number(text: String): Int? = screen.elements.firstOrNull { it.number > 0 && it.text == text && it.number !in dead }?.number

@OptIn(ExperimentalCoroutinesApi::class)
class Rig(test: TestScope, first: FakePage) {
    val clock = object : Clock {
        override fun nowMs() = 1_798_200_000_000 + test.currentTime
        override fun zone() = TimeZone.UTC
    }
    val phone = FakePhone(first, clock::nowMs)
    val owner = FakeOwner()
    val gate = FakeGate(phone, owner)
    val files = FakeFiles()
    var settings = Settings()
    var apps = listOf(AppInfo("clock", "时钟"), AppInfo("sms", "信息"), AppInfo("contacts", "通讯录"))
    var pages = listOf<PageInfo>()
    var limits = Limits()
    val saves = mutableListOf<TaskRecord>()

    suspend fun run(brain: Brain, said: String = "试一下", notice: String? = null, task: TaskRecord = TaskRecord("t", said, Lang.Zh, clock.nowMs()), spending: Spending = Spending(files, clock), owner: Owner = this.owner): LoopEnd? {
        gate.open()
        val report = object : LoopReport {
            override suspend fun save(task: TaskRecord) { saves += task }
            override fun show(phase: Phase, now: String, task: TaskRecord) = Unit
        }
        return AgentLoop(LoopParts(gate, owner, FakeReader(), clock, spending, { settings }, { apps }, { pages }, limits = limits), brain, task, Sources(), report).run(notice)
    }
}

/** The same phone behind an [AgentRunner], on the virtual clock of the test. */
@OptIn(ExperimentalCoroutinesApi::class)
class RunnerRig(test: TestScope, first: FakePage, files: TextFiles = FakeFiles(), brain: suspend () -> Brain?) {
    val clock = object : Clock {
        override fun nowMs() = 1_798_200_000_000 + test.currentTime
        override fun zone() = TimeZone.UTC
    }
    val phone = FakePhone(first, clock::nowMs)
    lateinit var gate: FakeGate
    val shortcuts = FakeShortcuts()
    val maker = FakeMaker()
    var walk: suspend (Route, TaskRecord, MoveGate, (TaskRecord, String) -> Unit) -> Walk = { _, t, _, _ -> Walk.Finished(t) }
    val runner = AgentRunner(
        scope = CoroutineScope(StandardTestDispatcher(test.testScheduler) + Job()),
        gate = { owner -> FakeGate(phone, owner).also { gate = it } },
        reader = FakeReader(), brain = brain,
        walker = object : RouteWalker {
            override suspend fun walk(route: Route, task: TaskRecord, gate: MoveGate, onStep: (TaskRecord, String) -> Unit) = this@RunnerRig.walk(route, task, gate, onStep)
        },
        shortcuts = shortcuts, maker = maker, files = files, clock = clock, platform = Platform.Android,
        settings = { Settings() }, lang = { Lang.Zh }, apps = { listOf(AppInfo("sms", "信息")) }, pages = { emptyList() },
    )
    val state get() = runner.state.value
}

class FakeShortcuts : ShortcutStore {
    override val all = MutableStateFlow(emptyList<Shortcut>())
    override fun get(id: String) = all.value.firstOrNull { it.id == id }
    override suspend fun save(shortcut: Shortcut) { all.value = all.value.filter { it.id != shortcut.id } + shortcut }
    override suspend fun delete(id: String) { all.value = all.value.filter { it.id != id } }
}

class FakeMaker : ShortcutMaker {
    var steps: (TaskRecord) -> List<RouteStep> = { t -> t.log.mapNotNull { l -> l.trace?.let { RouteStep(it.before, l.move, it.selector, it.after) } } }
    var blanks: () -> List<Blank> = { emptyList() }
    override fun draft(task: TaskRecord, ending: Ending, platform: Platform, appVersion: String): SaveDraft? =
        if (ending !is Ending.Done) null else SaveDraft(Shortcut(id = "new", name = task.said, sentence = task.said, blanks = blanks(), routes = listOf(Route(platform, "sms", appVersion, steps(task)))), 0)
}

fun page(title: String, vararg nodes: RawNode, app: String = "sms", appName: String = "信息", onMove: (Move, RawNode?) -> Unit = { _, _ -> }) =
    FakePage(app, appName, title, { nodes.toList() }, onMove)

fun button(ref: Int, text: String) = row(ref, text, NodeKind.Button)

/** A conversation: what is typed goes out with 发送. Counts what really left the phone. */
class Chat(private val name: String = "妈妈") {
    val sent = mutableListOf<String>()
    var draft = ""
    val page = FakePage("sms", "信息", name, { listOf(row(0, name, NodeKind.Title), row(1, draft, NodeKind.Input, hint = "短信内容"), button(2, "发送"), button(3, "电话")) }) { move, node ->
        if (move is Move.Type) draft = move.text
        if (node?.text == "发送" && draft.isNotEmpty()) { sent += draft; draft = "" }
    }
}
