package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.*
import dev.phoneagent.core.fake.*
import dev.phoneagent.core.safety.DefaultGate
import dev.phoneagent.core.safety.DefaultPolicy
import dev.phoneagent.core.screen.DefaultScreenReader
import dev.phoneagent.core.shortcut.RecordedShortcutMaker
import dev.phoneagent.core.shortcut.SavedRouteWalker
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

/** The whole core on a fake phone: contacts-like list, chat, send, save as shortcut, run again, repair. */
@OptIn(ExperimentalCoroutinesApi::class)
class WholeCoreTest {
    class Sms {
        val sent = mutableListOf<Pair<String, String>>()
        lateinit var phone: FakePhone
        var sendLabel = "发送"
        val home = FakePage("launcher", "桌面", "", { listOf(row(1, "信息", NodeKind.Button)) }) { m, _ -> if (m is Move.OpenApp) phone.show(list) }
        val list: FakePage = FakePage("com.android.mms", "信息", "对话列表", { listOf(row(0, "信息", NodeKind.Title), row(1, "妈妈"), row(2, "爸爸"), row(3, "10086")) }) { m, n ->
            if (m is Move.OpenApp) phone.show(list)
            if (m is Move.Home) phone.show(home)
            if (m is Move.Tap) phone.show(chat(n!!.text))
        }
        fun chat(who: String): FakePage {
            var draft = ""
            return FakePage("com.android.mms", "信息", who, {
                listOf(row(0, who, NodeKind.Title), *sent.filter { it.first == who }.mapIndexed { i, s -> row(1 + i, s.second, NodeKind.Text) }.toTypedArray(),
                    row(10, draft, NodeKind.Input, hint = "短信内容", viewId = "com.android.mms:id/body"), row(11, sendLabel, NodeKind.Button, viewId = "com.android.mms:id/$sendLabel"))
            }) { m, n ->
                if (m is Move.OpenApp) phone.show(list)
                if (m is Move.Home) phone.show(home)
                if (m is Move.Back) phone.show(list)
                if (m is Move.Type) draft = m.text
                if (n?.text == sendLabel && draft != "") { sent += who to draft; draft = "" }
            }
        }
    }

    class World(t: TestScope, val brain: suspend () -> Brain?) {
        val clock = object : Clock { override fun nowMs() = 1_798_200_000_000 + t.currentTime }
        val sms = Sms()
        val phone = FakePhone(sms.home, clock::nowMs).also { sms.phone = it; it.installed = listOf(AppInfo("com.android.mms", "信息")) }
        val reader = DefaultScreenReader()
        val shortcuts = FakeShortcuts()
        val files = FakeFiles()
        val runner = AgentRunner(CoroutineScope(StandardTestDispatcher(t.testScheduler) + Job()), { o -> DefaultGate(phone, reader, DefaultPolicy(setOf("dev.phoneagent.app")), o, clock) }, reader, brain,
            SavedRouteWalker(reader), shortcuts, RecordedShortcutMaker(), files, clock, Platform.Android, { Settings() }, { Lang.Zh }, phone::apps, phone::pages)
        val state get() = runner.state.value
        suspend fun TestScope.finish(yes: Boolean = true) {
            repeat(200) {
                advanceTimeBy(500); runCurrent()
                state.question?.let { println("  Q ${it.action} ${it.recipient} ${it.content}"); runner.reply(Reply.Approve(it.id, yes)) }
                state.openQuestion?.let { println("  OQ ${it.text}"); runner.reply(Reply.Say(it.choices.firstOrNull() ?: "好")) }
                if (state.ending != null) return
            }
            error("never ended: $state")
        }
        fun print() { state.steps.forEach { println("  ${it.step}. ${it.did} → ${it.result} worked=${it.worked} sure=${it.sure} risk=${it.risk}") }; println("  = ${state.ending} save=${state.canSave}") }
    }

    private fun pick(input: StepInput, text: String) = input.screen.elements.firstOrNull { it.number > 0 && it.text.startsWith(text) }?.number

    private fun brain(who: String, what: String, send: () -> String = { "发送" }) = ScriptedBrain(true, { i -> StepAnswer(goals = listOf("$who 收到「$what」"), moves = listOf(Move.OpenApp("信息"))) }) .let { b ->
        object : Brain by b {
            val inputs = mutableListOf<StepInput>()
            override suspend fun step(input: StepInput): StepAnswer {
                inputs += input
                val typed = input.screen.elements.firstOrNull { it.canType }
                val m: Move = when {
                    input.task.submitted.isNotEmpty() -> Move.Done("告诉${who}了：$what")
                    input.screen.app == "launcher" -> Move.OpenApp("打开信息")
                    typed != null && typed.content == "" -> Move.Type(typed.number, what)
                    typed != null -> Move.Tap(pick(input, send())!!)
                    else -> Move.Tap(pick(input, who)!!)
                }
                return StepAnswer(goals = listOf("$who 收到「$what」"), moves = listOf(m))
            }
        }
    }

    @Test fun oneSentenceThenSavedThenReplayedThenRepaired() = runTest {
        var b: Brain? = brain("妈妈", "我晚十分钟到")
        val w = World(this) { b }
        w.runner.start("给妈妈发短信说我晚十分钟到")
        with(w) { finish(); print() }
        assertEquals(listOf("妈妈" to "我晚十分钟到"), w.sms.sent)
        assertEquals(true, (w.state.ending as Ending.Done).certain)
        val s = w.runner.draft()!!.shortcut
        println(s.sentence + " " + s.blanks + "\n" + s.routes.single().steps.joinToString("\n"))
        w.shortcuts.save(s)
        b = null
        w.phone.show(w.sms.home)
        val names = s.blanks.map { it.name }
        w.runner.runShortcut(s.id, mapOf(names[0] to "爸爸", names[1] to "到家了"))
        with(w) { finish(); print() }
        assertEquals("爸爸" to "到家了", w.sms.sent.last())
        assertEquals(2, w.sms.sent.size)
        // The app was updated: the button has another name.
        w.sms.sendLabel = "寄出"
        b = brain("妈妈", "我出发了") { "寄出" }
        w.phone.show(w.sms.home)
        w.runner.runShortcut(s.id, mapOf(names[0] to "妈妈", names[1] to "我出发了"))
        with(w) { finish(); print() }
        println(w.shortcuts.get(s.id)!!.routes.single().steps.joinToString("\n"))
        assertEquals("妈妈" to "我出发了", w.sms.sent.last())
        assertEquals(3, w.sms.sent.size)
        assertTrue(w.shortcuts.get(s.id)!!.routes.single().steps.any { it.selector?.text == "寄出" })
        b = null
        w.phone.show(w.sms.home)
        w.runner.runShortcut(s.id, mapOf(names[0] to "爸爸", names[1] to "晚安"))
        with(w) { finish(); print() }
        assertEquals("爸爸" to "晚安", w.sms.sent.last())
        assertTrue(w.files.files.keys.none { it.startsWith("tasks/") }, w.files.files.keys.toString())
    }

    @Test fun aNoIsANo() = runTest {
        val w = World(this) { brain("妈妈", "我晚十分钟到") }
        w.runner.start("给妈妈发短信说我晚十分钟到")
        with(w) { finish(yes = false); print() }
        assertTrue(w.sms.sent.isEmpty())
    }

    @Test fun nobodyThere() = runTest {
        val w = World(this) { brain("妈妈", "我晚十分钟到") }
        w.runner.start("给妈妈发短信说我晚十分钟到")
        advanceUntilIdle(); w.print()
        assertTrue(w.sms.sent.isEmpty())
        assertTrue(w.files.files.keys.any { it.startsWith("tasks/") })
    }

    @Test fun fingerDuringARealWalk() = runTest {
        val w = World(this) { brain("妈妈", "我晚十分钟到") }
        w.runner.start("给妈妈发短信说我晚十分钟到")
        advanceTimeBy(300); w.runner.ownerTouched(); runCurrent()
        assertEquals(Phase.Paused, w.state.phase)
        with(w) { finish(); print() }
        assertEquals(1, w.sms.sent.size)
    }

    @Test fun mumAndDad() = runTest {
        val b = object : Brain by ScriptedBrain(true, say(Move.Back)) {
            override suspend fun step(input: StepInput): StepAnswer {
                val typed = input.screen.elements.firstOrNull { it.canType }
                val done = input.task.submitted.size
                val who = if (done == 0) "妈妈" else "爸爸"
                val m: Move = when {
                    done == 2 -> Move.Done("都告诉了。")
                    input.screen.app == "launcher" -> Move.OpenApp("信息")
                    typed != null && !input.screen.title.contains(who) -> Move.Back
                    typed != null && typed.content == "" -> Move.Type(typed.number, "我晚点到家")
                    typed != null -> Move.Tap(pick(input, "发送")!!)
                    else -> Move.Tap(pick(input, who)!!)
                }
                input.notice?.let { println("  N $it") }
                return StepAnswer(moves = listOf(m))
            }
        }
        val w = World(this) { b }
        w.runner.start("给妈妈和爸爸各发一条短信说我晚点到家")
        with(w) { finish(); print() }
        assertEquals(listOf("妈妈" to "我晚点到家", "爸爸" to "我晚点到家"), w.sms.sent)
    }
}
