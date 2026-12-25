package dev.phoneagent.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import dev.phoneagent.app.shell.Overlays
import dev.phoneagent.core.contract.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// TEMPORARY. Scripted stand-ins so that the shell runs and can be looked at before the real parts are there.
// Delete this file when Wiring.kt no longer names anything in it.

/** Only there so that windows over other apps can be shown. Registered in debug builds only. */
class StandInService : AccessibilityService() {
    override fun onServiceConnected() { running.value = this }
    override fun onUnbind(intent: Intent?): Boolean { running.value = null; return false }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object { val running = MutableStateFlow<AccessibilityService?>(null) }
}

/** Touches for real, so that the pill's manners can be tested. */
class FakeDriver(private val service: AccessibilityService, private val overlays: Overlays) : PhoneDriver {
    override val platform = Platform.Android
    override suspend fun look(withPicture: Boolean): RawScreen {
        if (withPicture) overlays.outOfTheWay { delay(800) }
        return RawScreen(1, SystemClock.nowMs(), "com.example", "Example")
    }
    override suspend fun act(approved: Approved): Touch {
        val display = service.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val (from, to) = when (val move = approved.move) {
            is Move.Tap -> (move.at ?: return Touch.Missed) to null
            is Move.Drag -> move.from to move.to
            else -> return Touch.Refused
        }
        val x = (from.x * display.width()).toInt()
        val y = (from.y * display.height()).toInt()
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            to?.let { lineTo((it.x * display.width()).toFloat(), (it.y * display.height()).toFloat()) }
        }
        return if (overlays.areas().any { it.contains(x, y) }) overlays.outOfTheWay { play(path, to != null) } else play(path, to != null)
    }
    private suspend fun play(path: Path, drag: Boolean): Touch {
        val done = CompletableDeferred<Touch>()
        val stroke = GestureDescription.StrokeDescription(path, 0, if (drag) 600 else 40)
        service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) { done.complete(Touch.Sent) }
            override fun onCancelled(gesture: GestureDescription?) { done.complete(Touch.Unsure) }
        }, null)
        return done.await()
    }
    override suspend fun awaitRest(quietMs: Long, limitMs: Long): Boolean { delay(quietMs); return true }
    override fun stop() = Unit
    override fun apps() = emptyList<AppInfo>()
    override fun pages() = emptyList<PageInfo>()
    override fun listen(listener: PhoneListener?) = Unit
}

class FakeGate(private val driver: PhoneDriver) : MoveGate {
    @OptIn(OnlyTheGate::class)
    override suspend fun pass(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Passage =
        Passage.Moved(driver.act(Approved(move, screen, null, (move as? Move.Tap)?.at, 1)), Risk.Look)
    override suspend fun look(withPicture: Boolean) = driver.look(withPicture)
    override suspend fun awaitRest(quietMs: Long, limitMs: Long) = driver.awaitRest(quietMs, limitMs)
    override fun stop() = driver.stop()
    override fun open() = 1L
}

object FakeReader : ScreenReader {
    override fun read(raw: RawScreen, lang: Lang) = Screen(raw, raw.appName, emptyList(), fingerprint = "")
    override fun compare(before: Screen, after: Screen, move: Move, typed: Map<String, String>, lang: Lang) = Change("")
    override fun mark(screen: Screen) = PageMark(screen.app)
    override fun matches(screen: Screen, mark: PageMark) = false
    override fun selector(screen: Screen, element: Element) = Selector(element.role)
    override fun find(screen: Screen, selector: Selector): Element? = null
}

object FakeBrain : Brain {
    override val info = BrainInfo("fake", "Fake", strong = true, seesPictures = true, onDevice = false)
    override suspend fun step(input: StepInput) = StepAnswer(moves = listOf(Move.Done("")))
    override suspend fun check(input: CheckInput) = CheckAnswer(true)
    override suspend fun ask(shot: OneShot) = OneShotAnswer("")
}

object FakeScreenActions : ScreenActions {
    override suspend fun suggest(screen: Screen, brain: Brain, lang: Lang): List<Suggestion> {
        delay(1500)
        val page = Move.OpenPage("event")
        return if (lang == Lang.Zh) listOf(
            Suggestion(SuggestionKind.Event, "周六音乐会", "12月26日 19:30，国家大剧院", page),
            Suggestion(SuggestionKind.Alarm, "17:30 提醒出发", "音乐会开始前两小时", page),
            Suggestion(SuggestionKind.Map, "国家大剧院", "西长安街2号", page),
        ) else listOf(
            Suggestion(SuggestionKind.Event, "Saturday concert", "26 Dec, 19:30, City Hall", page),
            Suggestion(SuggestionKind.Map, "City Hall", "2 High Street", page),
        )
    }
}

class FakeShortcuts : ShortcutStore {
    override val all = MutableStateFlow(
        listOf(
            Shortcut(id = "bedtime", name = "睡前", icon = "🌙", sentence = "睡前模式", origin = Origin.BuiltIn),
            Shortcut(id = "sms", name = "发短信", icon = "✉️", sentence = "给{谁}发短信说{内容}", blanks = listOf(Blank("谁", BlankKind.Person), Blank("内容", usual = "我到了"))),
            Shortcut(id = "weather", name = "看明天天气", icon = "🌤", sentence = "看明天天气"),
        ),
    )
    override fun get(id: String) = all.value.firstOrNull { it.id == id }
    override suspend fun save(shortcut: Shortcut) = all.update { list -> list.filter { it.id != shortcut.id } + shortcut }
    override suspend fun delete(id: String) = all.update { list -> list.filter { it.id != id } }
}

class FakeDetails : DetailsStore {
    override val all = MutableStateFlow(emptyList<Detail>())
    override suspend fun save(detail: Detail) = all.update { list -> list.filter { it.id != detail.id } + detail }
    override suspend fun delete(id: String) = all.update { list -> list.filter { it.id != id } }
}

object FakeShortcutFiles : ShortcutFiles {
    override fun export(shortcut: Shortcut) = kotlinx.serialization.json.Json.encodeToString(Shortcut.serializer(), shortcut)
    override fun check(text: String, lang: Lang) = runCatching {
        ImportCheck.Ok(kotlinx.serialization.json.Json.decodeFromString(Shortcut.serializer(), text), emptyList(), emptyList())
    }.getOrElse { ImportCheck.Bad("?") }
}

/** Plays every phase. Words in the sentence choose the scene: ask, serious, open, hand, pause, long, fail, unsure, tap x y, drag, peek. */
class FakeAgent(private val scope: CoroutineScope, private val gate: FakeGate) : Agent {
    override val state = MutableStateFlow(AgentState())
    private var job: Job? = null
    private var answer = CompletableDeferred<Reply>()
    private var tasks = 0

    override fun start(said: String) = play(said, false)
    override fun runShortcut(id: String, values: Map<String, String>) = play("$id $values", true)

    private fun play(said: String, replaying: Boolean) {
        job?.cancel()
        state.value = AgentState(Phase.Thinking, "t${++tasks}", said, replaying = replaying)
        job = scope.launch {
            delay(1500)
            for (line in listOf("正在打开时钟", "点「闹钟」", "正在打字")) {
                state.update { it.copy(phase = Phase.Acting, now = line, steps = it.steps + LogLine(it.steps.size + 1, Move.Home, line, "", "")) }
                delay(if ("long" in said) 60_000 else 1500)
            }
            Regex("tap ([0-9.]+) ([0-9.]+)").find(said)?.let { m ->
                gate.pass(Move.Tap(at = Point(m.groupValues[1].toDouble(), m.groupValues[2].toDouble())), screen(), record(said), Lang.Zh)
            }
            if ("peek" in said) gate.look(withPicture = true)
            if ("drag" in said) gate.pass(Move.Drag(Point(0.05, 0.6), Point(0.95, 0.3)), screen(), record(said), Lang.Zh)
            answer = CompletableDeferred()
            var end: Ending = Ending.Done("明早七点的闹钟设好了", certain = "unsure" !in said)
            if ("ask" in said) {
                state.update { it.copy(phase = Phase.Asking, question = Question(tasks.toLong(), if ("serious" in said) Risk.Serious else Risk.ReachOut, "发送短信", "信息", "妈妈（138 0013 8000）", "今晚加班，九点到家，不用等我吃饭。")) }
                val yes = (answer.await() as? Reply.Approve)?.yes == true
                if (!yes) end = Ending.NotDone("短信写好了，没有发", partly = true)
            }
            if ("pause" in said) {
                state.update { it.copy(phase = Phase.Paused, now = "") }
                delay(20_000)
            }
            if ("open" in said) {
                state.update { it.copy(phase = Phase.Asking, openQuestion = OpenQuestion("有两个「王伟」，发给哪一个？", listOf("王伟 138 0013 8000", "王伟（公司）139 0013 9000"))) }
                answer.await()
            }
            if ("hand" in said) {
                state.update { it.copy(phase = Phase.HandedOver, handOver = "到付款这一步了。请你自己付，付好点「好了」。") }
                answer.await()
            }
            if ("fail" in said) end = Ending.NotDone("没找到今晚的票。试过大麦和猫眼。")
            state.update { it.copy(phase = Phase.Finished, question = null, openQuestion = null, handOver = null, ending = end, canSave = true) }
        }
    }

    private fun screen() = FakeReader.read(RawScreen(1, 0, "", ""), Lang.Zh)
    private fun record(said: String) = TaskRecord("t", said, Lang.Zh, 0)

    override fun reply(reply: Reply) {
        val open = state.value.question
        if (reply is Reply.Approve && reply.questionId != open?.id) return
        answer.complete(reply)
    }

    override fun stop() {
        job?.cancel()
        if (state.value.phase != Phase.Idle && state.value.phase != Phase.Finished) {
            state.update { it.copy(phase = Phase.Finished, question = null, openQuestion = null, handOver = null, ending = Ending.Stopped("改了闹钟，没改日历")) }
        }
    }

    override fun dismiss() { state.value = AgentState() }
}
