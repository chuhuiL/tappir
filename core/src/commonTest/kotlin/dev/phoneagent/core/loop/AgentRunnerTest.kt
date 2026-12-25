package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.*
import dev.phoneagent.core.fake.FakeClock
import dev.phoneagent.core.fake.FakeFiles
import dev.phoneagent.core.fake.FakePhone
import dev.phoneagent.core.fake.row
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentRunnerTest {
    private val send = arrayOf(type("短信内容", "我到了"), tap("发送"), say(Move.Done("发好了。")))
    private val request = "给妈妈发短信说我到了"

    @Test
    fun oneSentenceToAnEnding() = runTest {
        val chat = Chat()
        val rig = RunnerRig(this, chat.page) { ScriptedBrain(true, *send) }
        rig.runner.start("  $request ")
        advanceTimeBy(5_000)
        val q = assertNotNull(rig.state.question)
        assertEquals(Phase.Asking, rig.state.phase)
        assertTrue(chat.sent.isEmpty())
        rig.runner.reply(Reply.Approve(q.id, true))
        advanceUntilIdle()
        assertEquals(Ending.Done("发好了。"), rig.state.ending)
        assertEquals(request, rig.state.said)
        assertEquals(listOf("我到了"), chat.sent)
        assertTrue(rig.state.canSave)
        assertNotNull(rig.runner.draft())
        rig.runner.dismiss()
        assertEquals(AgentState(), rig.state)
    }

    // ---- Stop

    @Test
    fun stopWhileTheModelThinksEvenIfItCannotBeCancelled() = runTest {
        val late = CompletableDeferred<Unit>()
        val chat = Chat()
        val rig = RunnerRig(this, chat.page) { ScriptedBrain(true, { withContext(NonCancellable) { late.await() }; type("短信内容", "旧的回答")(it) }) }
        rig.runner.start(request)
        advanceTimeBy(1_000)
        assertEquals(Phase.Thinking, rig.state.phase)
        rig.runner.stop()
        assertIs<Ending.Stopped>(rig.state.ending)
        val stopped = rig.state
        late.complete(Unit)
        advanceUntilIdle()
        assertEquals(stopped, rig.state)
        assertTrue(rig.phone.moves.isEmpty())
        assertEquals("", chat.draft)
    }

    @Test
    fun anOldAnswerDoesNotLeakIntoTheNextTask() = runTest {
        val late = CompletableDeferred<Unit>()
        val chat = Chat()
        var first = true
        val rig = RunnerRig(this, chat.page) {
            if (first) { first = false; ScriptedBrain(true, { withContext(NonCancellable) { late.await() }; StepAnswer(note = "旧", moves = listOf(Move.Type(1, "旧的回答"))) }) }
            else ScriptedBrain(true, { late.complete(Unit); delay(100); StepAnswer(moves = listOf(Move.Type(1, "新的"))) }, say(Move.GiveUp("够了")))
        }
        rig.runner.start("旧任务")
        advanceTimeBy(1_000)
        rig.runner.start("新任务")
        advanceUntilIdle()
        assertEquals("新任务", rig.state.said)
        assertEquals(1, rig.phone.moves.size)
        assertEquals("新的", chat.draft)
        assertTrue(rig.state.steps.none { "旧" in it.did })
    }

    @Test
    fun stopWhileAQuestionIsOpen() = runTest {
        val chat = Chat()
        val rig = RunnerRig(this, chat.page) { ScriptedBrain(true, *send) }
        rig.runner.start(request)
        advanceTimeBy(5_000)
        val q = assertNotNull(rig.state.question)
        rig.runner.stop()
        assertNull(rig.state.question)
        assertIs<Ending.Stopped>(rig.state.ending)
        rig.runner.reply(Reply.Approve(q.id, true))
        advanceUntilIdle()
        assertTrue(chat.sent.isEmpty())
        assertIs<Ending.Stopped>(rig.state.ending)
    }

    @Test
    fun stopAtAnyMomentAndNothingMovesAfterwards() = runTest {
        // Every 50 ms of a whole task, with moves, questions, pauses and a check.
        for (at in 0L..12_000L step 50) {
            val chat = Chat()
            val rig = RunnerRig(this, chat.page) {
                ScriptedBrain(true, { delay(700); type("短信内容", "我到了")(it) }, { delay(700); tap("发送")(it) }, say(Move.Wait(500)), say(Move.ReadList), say(Move.Done("发好了。"))).also { it.onCheck = { delay(500); CheckAnswer(true) } }
            }
            rig.runner.start(request)
            advanceTimeBy(at)
            rig.state.question?.let { rig.runner.reply(Reply.Approve(it.id, true)); advanceTimeBy(at / 10) }
            rig.runner.stop()
            val moves = rig.phone.moves.size
            val state = rig.state
            assertNotNull(state.ending, "at $at")
            advanceUntilIdle()
            assertEquals(moves, rig.phone.moves.size, "moved after stop at $at")
            assertEquals(state, rig.state, "at $at")
        }
    }

    @Test
    fun stopDuringARetryPauseAndBeforeAnythingStarted() = runTest {
        val rig = RunnerRig(this, Chat().page) { ScriptedBrain(true, { throw BrainFailure(BrainFailure.Kind.Network, "offline") }) }
        rig.runner.stop()
        assertEquals(AgentState(), rig.state)
        rig.runner.start(request)
        rig.runner.stop() // before the coroutine ran at all
        advanceUntilIdle()
        assertIs<Ending.Stopped>(rig.state.ending)
        rig.runner.start(request)
        advanceTimeBy(2_500)
        assertTrue("秒后再试" in rig.state.now, rig.state.now)
        rig.runner.stop()
        advanceUntilIdle()
        assertIs<Ending.Stopped>(rig.state.ending)
    }

    @Test
    fun startAndStopFromManyThreads() = runTest {
        withContext(Dispatchers.Default) {
            val chat = Chat()
            val scope = CoroutineScope(Dispatchers.Default + Job())
            lateinit var gate: FakeGate
            val phone = FakePhone(chat.page)
            val runner = AgentRunner(
                scope, { o -> FakeGate(phone, o).also { gate = it } }, FakeReader(), { ScriptedBrain(true, { yield(); StepAnswer(moves = listOf(Move.Back)) }) },
                object : RouteWalker { override suspend fun walk(route: Route, task: TaskRecord, gate: MoveGate, onStep: (TaskRecord, String) -> Unit) = Walk.Finished(task) },
                FakeShortcuts(), FakeMaker(), FakeFiles(), FakeClock(), Platform.Android, { Settings() }, { Lang.Zh }, { emptyList() }, { emptyList() },
            )
            repeat(300) { i ->
                runner.start("任务 $i")
                if (i % 3 == 0) delay(Random.nextLong(3))
                if (i % 2 == 0) runner.start("另一个 $i")
                runner.stop()
                val s = runner.state.value
                assertIs<Ending.Stopped>(s.ending, "round $i: $s")
            }
            delay(300)
            val moves = phone.moves.size
            delay(300)
            assertEquals(moves, phone.moves.size)
            assertIs<Ending.Stopped>(runner.state.value.ending)
            assertIs<Passage.Interrupted>(gate.pass(Move.Back, FakeReader().read(phone.look(false), Lang.Zh), TaskRecord("x", "", Lang.Zh, 0), Lang.Zh))
            scope.cancel()
        }
    }

    @Test
    fun stopFromOneThreadWhileAnotherStarts() = runTest {
        withContext(Dispatchers.Default) {
            val phone = FakePhone(Chat().page)
            val scope = CoroutineScope(Dispatchers.Default + Job())
            val runner = AgentRunner(
                scope, { o -> FakeGate(phone, o) }, FakeReader(), { ScriptedBrain(true, { delay(1); StepAnswer(moves = listOf(Move.Back)) }) },
                object : RouteWalker { override suspend fun walk(route: Route, task: TaskRecord, gate: MoveGate, onStep: (TaskRecord, String) -> Unit) = Walk.Finished(task) },
                FakeShortcuts(), FakeMaker(), FakeFiles(), FakeClock(), Platform.Android, { Settings() }, { Lang.Zh }, { emptyList() }, { emptyList() },
            )
            repeat(300) { i ->
                listOf(launch { runner.start("甲 $i") }, launch { runner.start("乙 $i") }, launch { runner.stop() }).joinAll()
                runner.stop()
                assertNotNull(runner.state.value.ending, "round $i hangs: ${runner.state.value}")
            }
            scope.cancel()
        }
    }

    // ---- Questions

    @Test
    fun aReplyToAnotherQuestionIsANo() = runTest {
        val chat = Chat()
        val rig = RunnerRig(this, chat.page) { ScriptedBrain(true, *send) }
        rig.runner.start(request)
        advanceTimeBy(5_000)
        rig.runner.reply(Reply.Say("好"))
        rig.runner.reply(Reply.HandedBack(true))
        runCurrent()
        assertNotNull(rig.state.question, "replies of another kind are ignored")
        rig.runner.reply(Reply.Approve(rig.state.question!!.id + 1, true))
        advanceUntilIdle()
        assertTrue(chat.sent.isEmpty())
        assertIs<Ending.NotDone>(rig.state.ending)
    }

    @Test
    fun noAnswerIsANoAndTheTaskCanGoOnLater() = runTest {
        val chat = Chat()
        val rig = RunnerRig(this, chat.page) { ScriptedBrain(true, *send) }
        rig.runner.start(request)
        advanceUntilIdle()
        assertTrue(chat.sent.isEmpty())
        assertIs<Ending.NotDone>(rig.state.ending)
        rig.runner.dismiss()
        rig.runner.offerUnfinished()
        advanceTimeBy(1_000)
        assertTrue(request in rig.state.openQuestion!!.text)
        rig.runner.reply(Reply.Say("接着做"))
        advanceTimeBy(8_000)
        // The text is still in the field, so the second round types it again and asks again.
        rig.runner.reply(Reply.Approve(assertNotNull(rig.state.question).id, true))
        advanceUntilIdle()
        assertEquals(listOf("我到了"), chat.sent)
        assertIs<Ending.Done>(rig.state.ending)
    }

    @Test
    fun theOwnerAnswersTheModel() = runTest {
        var heard: StepInput? = null
        val rig = RunnerRig(this, Chat().page) { ScriptedBrain(true, say(Move.Ask("发给哪个王伟？", listOf("同事", "同学"))), { heard = it; StepAnswer(moves = listOf(Move.GiveUp("好"))) }) }
        rig.runner.start(request)
        advanceTimeBy(1_000)
        assertEquals(OpenQuestion("发给哪个王伟？", listOf("同事", "同学")), rig.state.openQuestion)
        rig.runner.reply(Reply.Say("同学"))
        advanceUntilIdle()
        assertEquals(listOf("同学"), heard?.task?.ownerSaid)
        assertEquals("主人说：同学", heard?.notice)
    }

    // ---- A finger, a lock, a crash

    @Test
    fun aTouchThatChangesNothingOnlyPauses() = runTest {
        val rig = RunnerRig(this, Chat().page) { ScriptedBrain(true, { delay(2_000); StepAnswer(moves = listOf(Move.GiveUp(it.notice.orEmpty()))) }) }
        rig.runner.start(request)
        advanceTimeBy(1_000)
        rig.runner.ownerTouched()
        runCurrent()
        assertEquals(Phase.Paused, rig.state.phase)
        advanceTimeBy(1_000)
        rig.runner.ownerTouched()
        advanceTimeBy(1_400)
        assertEquals(Phase.Paused, rig.state.phase)
        advanceUntilIdle()
        assertTrue("停了一下" in rig.state.ending!!.text, rig.state.ending!!.text)
    }

    @Test
    fun aTouchThatChangesThePageAsks() = runTest {
        val chat = Chat()
        val rig = RunnerRig(this, chat.page) { ScriptedBrain(true, { delay(2_000); StepAnswer(moves = listOf(Move.GiveUp("到这"))) }) }
        rig.runner.start(request)
        advanceTimeBy(1_000)
        rig.runner.ownerTouched()
        rig.phone.show(page("别处", row(1, "x")))
        advanceTimeBy(3_000)
        assertEquals("你动过屏幕，我先停手了。接着做吗？", rig.state.openQuestion?.text)
        rig.runner.reply(Reply.Say("接着做"))
        advanceUntilIdle()
        assertEquals("到这", rig.state.ending?.text)
    }

    @Test
    fun aLockStopsAndTheTaskIsOfferedOnceUnlocked() = runTest {
        val files = FakeFiles()
        val rig = RunnerRig(this, Chat().page, files) { ScriptedBrain(true, { awaitCancellation() }) }
        rig.runner.start(request)
        advanceTimeBy(1_000)
        rig.runner.phoneLocked()
        assertIs<Ending.Stopped>(rig.state.ending)
        advanceUntilIdle()
        rig.runner.dismiss()
        rig.runner.offerUnfinished()
        advanceTimeBy(100)
        rig.runner.reply(Reply.Say("算了"))
        advanceUntilIdle()
        assertEquals(Phase.Idle, rig.state.phase)
        assertTrue(files.files.keys.none { it.startsWith("tasks/") })
    }

    @Test
    fun afterACrashItLooksFirstAndRepeatsNothing() = runTest {
        val files = FakeFiles()
        val store = TaskStore(files, object : Clock { override fun nowMs() = 1_798_200_000_000 - 3 * 60_000 })
        store.save(TaskRecord("old", request, Lang.Zh, 1, log = listOf(LogLine(8, Move.Tap(2), "点「发送」", "", "sms", sure = false, risk = Risk.ReachOut)), notes = listOf("记下的")))
        var input: StepInput? = null
        val rig = RunnerRig(this, Chat().page, files) { ScriptedBrain(true, { input = it; StepAnswer(moves = listOf(Move.GiveUp("好"))) }) }
        rig.runner.offerUnfinished()
        advanceTimeBy(100)
        assertEquals(listOf("接着做", "算了"), rig.state.openQuestion?.choices)
        assertTrue(rig.phone.moves.isEmpty())
        rig.runner.reply(Reply.Say("接着做"))
        advanceUntilIdle()
        assertEquals("停了 3 分钟，屏幕可能变了。第 8 步不确定有没有做成，先看结果，不要直接重做。", input?.notice)
        assertEquals(listOf("记下的"), input?.task?.notes)
        assertTrue(files.files.keys.none { "old" in it })
    }

    @Test
    fun aFinishedTaskIsNeverOfferedAgain() = runTest {
        val files = FakeFiles()
        val slow = object : TextFiles by files { override suspend fun delete(name: String) { delay(500); files.delete(name) } }
        val rig = RunnerRig(this, Chat().page, slow) { ScriptedBrain(true, say(Move.GiveUp("好"))) }
        rig.runner.start("第一件")
        while (rig.state.ending == null) { advanceTimeBy(50); runCurrent() }
        rig.runner.start("第二件") // while the first record is still being deleted
        advanceUntilIdle()
        assertTrue(files.files.keys.none { it.startsWith("tasks/") }, "${files.files.keys}")
    }

    @Test
    fun losingControlSaysWhy() = runTest {
        val rig = RunnerRig(this, Chat().page) { ScriptedBrain(true, { awaitCancellation() }) }
        rig.runner.start(request)
        advanceTimeBy(500)
        rig.runner.controlLost("无障碍服务被关掉了")
        assertTrue("无障碍服务被关掉了" in rig.state.ending!!.text)
    }

    @Test
    fun withoutAModelItSaysWhatToDo() = runTest {
        val rig = RunnerRig(this, Chat().page) { null }
        rig.runner.start(request)
        advanceUntilIdle()
        assertTrue("设置" in rig.state.ending!!.text)
        assertTrue(rig.phone.moves.isEmpty())
    }

    // ---- Shortcuts

    private val shortcut = Shortcut(
        id = "s", name = "报平安", sentence = "给{谁}发短信说{内容}", blanks = listOf(Blank("谁", usual = "妈妈"), Blank("内容")), goals = listOf("{谁}收到「{内容}」"),
        routes = listOf(
            Route(Platform.Android, "sms", steps = listOf(RouteStep(PageMark("sms"), Move.Type(text = "{内容}"))), lastGoodMs = 5, misses = 1),
            Route(Platform.IPhone, "sms", steps = listOf(RouteStep(PageMark("sms"), Move.Back))),
        ),
    )

    private suspend fun RunnerRig.with(s: Shortcut) = also { shortcuts.save(s) }

    @Test
    fun aShortcutThatStillFitsNeedsNoModel() = runTest {
        val rig = RunnerRig(this, Chat().page) { error("no model needed") }.with(shortcut)
        var walked: TaskRecord? = null
        rig.walk = { _, t, _, onStep -> walked = t; onStep(t, "正在填内容"); assertTrue(rig.state.replaying); assertEquals("正在填内容", rig.state.now); Walk.Finished(t) }
        rig.runner.runShortcut("s", mapOf("内容" to "我到了"))
        advanceUntilIdle()
        assertEquals(Ending.Done("报平安：做好了。"), rig.state.ending)
        assertEquals("给妈妈发短信说我到了", walked?.said)
        assertEquals("妈妈收到「我到了」", walked?.goals?.single()?.text)
        assertEquals(mapOf("谁" to "妈妈", "内容" to "我到了"), walked?.blanks)
        assertEquals(0, rig.shortcuts.get("s")!!.routes.first { it.platform == Platform.Android }.misses)
        assertFalse(rig.state.canSave)
    }

    @Test
    fun whenThePageChangedTheModelTakesOverAndTheRouteIsRepaired() = runTest {
        val chat = Chat()
        val brain = ScriptedBrain(true, tap("发送"), say(Move.Done("发好了。")))
        val rig = RunnerRig(this, chat.page) { brain }.with(shortcut)
        rig.walk = { _, t, _, _ ->
            chat.draft = "我到了"
            Walk.Lost(t.copy(log = listOf(LogLine(1, Move.Type(1, "我到了"), "输入", "短信内容: 空 → 我到了", "sms")), typed = mapOf("短信内容" to "我到了")), 1, "发送按钮不见了。")
        }
        rig.maker.steps = { listOf(RouteStep(PageMark("sms"), Move.Type(text = "{内容}")), RouteStep(PageMark("sms"), Move.Tap(), Selector(Role.Button, "发送"))) }
        rig.runner.runShortcut("s", mapOf("内容" to "我到了"))
        advanceTimeBy(5_000)
        assertFalse(rig.state.replaying)
        rig.runner.reply(Reply.Approve(rig.state.question!!.id, true))
        advanceUntilIdle()
        assertEquals(listOf("我到了"), chat.sent)
        assertEquals(1, brain.inputs[0].task.log.size)
        assertTrue("不要重做" in brain.inputs[0].notice!!)
        val saved = rig.shortcuts.get("s")!!
        assertEquals(2, saved.routes.size, "the iPhone route stays")
        val mine = saved.routes.first { it.platform == Platform.Android }
        assertEquals(2, mine.steps.size)
        assertEquals(1, mine.misses, "the shortcut page must not say that no model was needed")
    }

    @Test
    fun aRepairKeepsTheOwnersNamesForTheBlanks() = runTest {
        val chat = Chat()
        val rig = RunnerRig(this, chat.page) { ScriptedBrain(true, *send) }.with(shortcut)
        rig.walk = { _, t, _, _ -> Walk.Lost(t, 0, "") }
        // The maker finds its own names.
        rig.maker.blanks = { listOf(Blank("人", usual = "妈妈"), Blank("话", usual = "我到了")) }
        rig.maker.steps = { listOf(RouteStep(PageMark("sms", "信息 · {人}"), Move.Type(text = "{话}"), Selector(Role.Input, "短信内容"))) }
        rig.runner.runShortcut("s", mapOf("内容" to "我到了"))
        advanceTimeBy(8_000)
        rig.runner.reply(Reply.Approve(rig.state.question!!.id, true))
        advanceUntilIdle()
        val step = rig.shortcuts.get("s")!!.routes.first { it.platform == Platform.Android }.steps.single()
        assertEquals(RouteStep(PageMark("sms", "信息 · {谁}"), Move.Type(text = "{内容}"), Selector(Role.Input, "短信内容")), step)
    }

    @Test
    fun aFingerDuringAReplayPausesItAndTheModelGoesOn() = runTest {
        val brain = ScriptedBrain(true, say(Move.GiveUp("到这")))
        val rig = RunnerRig(this, Chat().page) { brain }.with(shortcut)
        rig.walk = { _, t, gate, onStep ->
            var task = t
            while (gate.pass(Move.Back, FakeReader().read(gate.look(false), Lang.Zh), t, Lang.Zh) != Passage.Interrupted) {
                task = task.copy(log = task.log + LogLine(task.log.size + 1, Move.Back, "返回", "", "sms"))
                onStep(task, "正在返回")
                try { delay(100) } catch (_: kotlinx.coroutines.CancellationException) { }
            }
            Walk.Ended(task, Ending.Stopped("停了"))
        }
        rig.runner.runShortcut("s", mapOf("内容" to "x"))
        advanceTimeBy(1_050)
        rig.runner.ownerTouched()
        runCurrent()
        assertEquals(Phase.Paused, rig.state.phase)
        advanceUntilIdle()
        assertEquals("到这", rig.state.ending?.text)
        assertTrue("不要重做" in brain.inputs.single().notice!!)
        assertTrue(brain.inputs.single().task.log.size > 5)
    }

    @Test
    fun aRepairThatForgetsTheBlanksIsThrownAway() = runTest {
        val chat = Chat()
        val rig = RunnerRig(this, chat.page) { ScriptedBrain(true, *send) }.with(shortcut)
        rig.walk = { _, t, _, _ -> Walk.Lost(t, 0, "") }
        rig.runner.runShortcut("s", mapOf("内容" to "我到了"))
        advanceTimeBy(8_000)
        rig.runner.reply(Reply.Approve(rig.state.question!!.id, true))
        advanceUntilIdle()
        assertIs<Ending.Done>(rig.state.ending)
        val route = rig.shortcuts.get("s")!!.routes.first { it.platform == Platform.Android }
        assertEquals(Move.Type(text = "{内容}"), route.steps.single().move)
        assertEquals(2, route.misses)
    }

    @Test
    fun aRouteTheOwnerEndedIsNotContinued() = runTest {
        val rig = RunnerRig(this, Chat().page) { error("the model must not try again") }.with(shortcut)
        rig.walk = { _, t, _, _ -> Walk.Ended(t, Ending.NotDone("你没同意发送。")) }
        rig.runner.runShortcut("s", mapOf("内容" to "我到了"))
        advanceUntilIdle()
        assertEquals(Ending.NotDone("你没同意发送。"), rig.state.ending)
    }

    @Test
    fun anEmptyBlankIsAskedAndAMissingModelIsExplained() = runTest {
        val rig = RunnerRig(this, Chat().page) { null }.with(shortcut)
        rig.walk = { _, t, _, _ -> Walk.Lost(t, 0, "") }
        rig.runner.runShortcut("s")
        advanceTimeBy(100)
        assertEquals("内容填什么？", rig.state.openQuestion?.text)
        rig.runner.reply(Reply.Say("到家了"))
        advanceUntilIdle()
        assertEquals("给妈妈发短信说到家了", rig.state.said)
        assertTrue("没有可用的模型" in rig.state.ending!!.text)
    }

    @Test
    fun aSharedShortcutAsksBeforeItsFirstRun() = runTest {
        val rig = RunnerRig(this, Chat().page) { null }.with(shortcut.copy(origin = Origin.Imported, routes = shortcut.routes.map { it.copy(lastGoodMs = 0) }))
        rig.walk = { _, _, _, _ -> error("started without a yes") }
        rig.runner.runShortcut("s", mapOf("内容" to "x"))
        advanceUntilIdle()
        assertIs<Ending.Stopped>(rig.state.ending)
        rig.runner.runShortcut("gone")
        advanceUntilIdle()
        assertIs<Ending.NotDone>(rig.state.ending)
    }

    @Test
    fun stopWhileARouteIsWalked() = runTest {
        val rig = RunnerRig(this, Chat().page) { null }.with(shortcut)
        rig.walk = { _, t, gate, _ ->
            repeat(50) { gate.pass(Move.Back, FakeReader().read(gate.look(false), Lang.Zh), t, Lang.Zh); delay(100) }
            Walk.Finished(t)
        }
        rig.runner.runShortcut("s", mapOf("内容" to "x"))
        advanceTimeBy(1_050)
        val moves = rig.phone.moves.size
        assertTrue(moves > 5)
        rig.runner.stop()
        advanceUntilIdle()
        assertEquals(moves, rig.phone.moves.size)
        assertIs<Ending.Stopped>(rig.state.ending)
    }
}
