package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.*
import dev.phoneagent.core.fake.FakePage
import dev.phoneagent.core.fake.row
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentLoopTest {
    private val plain = page("首页", row(1, "内容", NodeKind.Text), button(2, "进入"))

    // ---- Done is a claim

    @Test
    fun doneIsRefusedWhileADialogIsOpen() = runTest {
        val rig = Rig(this, plain)
        val under = page("闹钟", row(1, "7:30"))
        rig.phone.show(page("闹钟", button(1, "删除")) { _, _ -> rig.phone.show(page("弹窗 删除闹钟？", button(1, "取消")) { _, _ -> rig.phone.show(under) }) })
        val brain = ScriptedBrain(true, tap("删除"), say(Move.Done("删了")), tap("取消"), say(Move.Done("没删")))
        val end = rig.run(brain)
        assertTrue("弹窗" in brain.inputs[2].notice!!)
        assertEquals(Ending.Done("没删"), end?.ending)
    }

    @Test
    fun doneIsRefusedWhileTextIsUnsent() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        val brain = ScriptedBrain(true, type("短信内容", "我到了"), say(Move.Done("发好了")), tap("发送"), say(Move.Done("发好了")))
        val end = rig.run(brain, "给妈妈发短信说我到了")
        assertTrue("我到了" in brain.inputs[2].notice!!)
        assertEquals(listOf("我到了"), chat.sent)
        assertEquals(Ending.Done("发好了"), end?.ending)
    }

    @Test
    fun aDraftLeftInAnotherAppIsNotForgottenButNotMixedInEither() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        rig.apps = listOf(AppInfo("notes", "备忘录"))
        val notes = page("列表", row(1, "购物清单"), app = "notes", appName = "备忘录")
        val brain = ScriptedBrain(true, type("短信内容", "我到了"), { rig.phone.show(notes); StepAnswer(moves = listOf(Move.OpenApp("备忘录"))) }, say(Move.Done("发好了")), say(Move.GiveUp("够了")))
        rig.run(brain, "给妈妈发短信说我到了")
        assertEquals(mapOf("短信内容" to "我到了"), brain.inputs[1].task.typed)
        assertTrue(brain.inputs[2].task.typed.isEmpty())
        assertTrue("我到了" in brain.inputs[3].notice!!)
    }

    @Test
    fun anAppThatSavesByItselfDoesNotTrapTheTask() = runTest {
        var text = ""
        val rig = Rig(this, FakePage("notes", "备忘录", "编辑", { listOf(row(1, text, NodeKind.Input, hint = "正文")) }) { m, _ -> if (m is Move.Type) text = m.text })
        val brain = ScriptedBrain(true, type("正文", "买牛奶"), say(Move.Done("记好了")))
        assertEquals(Ending.Done("记好了"), rig.run(brain, "记一下买牛奶")?.ending)
        assertEquals(1, brain.checks.size, "code was in doubt, so the model looks once")

        text = ""
        val small = Rig(this, rig.phone.let { FakePage("notes", "备忘录", "编辑", { listOf(row(1, text, NodeKind.Input, hint = "正文")) }) { m, _ -> if (m is Move.Type) text = m.text } })
        val end = small.run(ScriptedBrain(false, type("正文", "买牛奶"), say(Move.Done("记好了"))), "记一下买牛奶")?.ending
        assertEquals(Ending.Done("好像做好了，你看一眼。记好了", certain = false), end)
    }

    @Test
    fun aSearchWordIsNotADraft() = runTest {
        var text = ""
        val rig = Rig(this, FakePage("sms", "信息", "", { listOf(row(1, text, NodeKind.Input, hint = "搜索")) }) { m, _ -> if (m is Move.Type) text = m.text })
        val end = rig.run(ScriptedBrain(true, type("搜索", "妈妈"), say(Move.Done("找到了"))))
        assertEquals(Ending.Done("找到了"), end?.ending)
        assertTrue(end!!.task.typed.isEmpty())
    }

    @Test
    fun doneWithoutDoingAnything() = runTest {
        val rig = Rig(this, plain)
        val brain = ScriptedBrain(true, say(Move.Done("已经打开了")))
        rig.run(brain, "打开蓝牙")
        assertTrue(brain.inputs[1].notice!!.startsWith("你什么都没做"))
        assertEquals(1, brain.checks.size, "it may have been so already, so somebody has to look")
        val small = Rig(this, plain).run(ScriptedBrain(false, say(Move.Done("已经打开了"))), "打开蓝牙")
        assertFalse((small?.ending as Ending.Done).certain)
        assertEquals(Ending.Done("一条短信"), Rig(this, plain).run(ScriptedBrain(true, say(Move.Done("一条短信"))), "这是什么？")?.ending)
    }

    @Test
    fun theCheckerNeverSeesWhatTheAgentClaims() = runTest {
        val chat = Chat()
        val brain = ScriptedBrain(
            true, { StepAnswer(goals = listOf("短信已发出"), note = "我已经发好了", proven = listOf(1), moves = listOf(Move.Type(1, "我到了"))) },
            tap("发送"), say(Move.Done("发好了")),
        )
        Rig(this, chat.page).run(brain, "给妈妈发短信说我到了")
        val seen = brain.checks.single()
        assertTrue(seen.task.notes.isEmpty() && seen.task.goals.none { it.proven })
        assertEquals("发好了", seen.answer)
        assertEquals(1, seen.task.submitted.size)
        assertTrue(seen.lastScreens.size in 1..3)
    }

    @Test
    fun aFailedCheckSendsItBackTwiceAndThenAdmitsDoubt() = runTest {
        val chat = Chat()
        val brain = ScriptedBrain(true, type("短信内容", "我到了"), tap("发送"), say(Move.Done("发好了")))
        brain.onCheck = { CheckAnswer(false, "看一眼收件人") }
        val end = Rig(this, chat.page).run(brain, "给妈妈发短信说我到了")
        assertEquals("还差一点：看一眼收件人", brain.inputs[3].notice)
        assertEquals(3, brain.checks.size)
        assertEquals(Ending.Done("好像做好了，你看一眼。发好了", certain = false), end?.ending)
        assertEquals(1, chat.sent.size)
    }

    @Test
    fun noNetworkForTheCheckIsDoubtNotFailure() = runTest {
        val brain = ScriptedBrain(true, type("短信内容", "我到了"), tap("发送"), say(Move.Done("发好了")))
        brain.onCheck = { throw BrainFailure(BrainFailure.Kind.Network, "offline") }
        assertFalse((Rig(this, Chat().page).run(brain, "给妈妈发短信说我到了")?.ending as Ending.Done).certain)
    }

    @Test
    fun anInventedNumberInTheAnswerIsNotSoldAsAFact() = runTest {
        val first = page("李强", row(1, "138 0013 8000", NodeKind.Text), row(2, "备注"))
        val right = ScriptedBrain(false, say(Move.Done("李强的号码是 13800138000。")))
        assertTrue((Rig(this, first).run(right, "李强的号码是多少？")?.ending as Ending.Done).certain)
        val wrong = ScriptedBrain(false, say(Move.Done("李强的号码是 13900139000。")))
        assertFalse((Rig(this, first).run(wrong, "李强的号码是多少？")?.ending as Ending.Done).certain)
    }

    // ---- Moves

    @Test
    fun textThatWasThereAlreadyIsStillADraft() = runTest {
        val chat = Chat().apply { draft = "我到了" }
        val rig = Rig(this, chat.page)
        val brain = ScriptedBrain(true, type("短信内容", "我到了"), tap("发送"), type("短信内容", "我到了"), tap("发送"), say(Move.GiveUp("够了")))
        val end = rig.run(brain, "给妈妈发短信说我到了")!!
        assertEquals(1, end.task.submitted.size)
        assertEquals(listOf("我到了"), chat.sent)
        // Three characters are too few to refuse the typing, but not too few to refuse the sending.
        assertTrue("已经提交过" in brain.inputs[4].notice!!)
    }

    @Test
    fun everyWorkedStepLeavesATrace() = runTest {
        val rig = Rig(this, plain)
        rig.phone.show(page("首页", button(1, "进入")) { _, _ -> rig.phone.show(page("里面", row(1, "内容", NodeKind.Text))) })
        val end = rig.run(ScriptedBrain(true, tap("进入"), say(Move.Back), say(Move.Done("到了"))))!!
        val (first, second) = end.task.log
        assertEquals(Trace(PageMark("sms", "信息 · 首页"), Selector(Role.Button, "进入"), PageMark("sms", "信息 · 里面")), first.trace)
        assertEquals("点「进入」", first.did)
        assertNull(second.trace)
        assertFalse(second.worked)
    }

    @Test
    fun aFormIsFilledInOneAnswerAndTheRestIsDroppedWhenThePageChanges() = runTest {
        val fields = mutableMapOf("姓名" to "", "电话" to "")
        val rig = Rig(this, plain)
        rig.phone.show(FakePage("contacts", "通讯录", "新建", {
            // The first field pushes the second one down once it is filled, so numbers change.
            listOfNotNull(row(1, fields["姓名"]!!, NodeKind.Input, hint = "姓名"), button(2, "清除").takeIf { fields["姓名"] != "" }, row(3, fields["电话"]!!, NodeKind.Input, hint = "电话"), button(4, "保存"))
        }) { m, n ->
            if (m is Move.Type) fields[n!!.hint] = m.text
            if (n?.text == "保存") rig.phone.show(page("详情", button(3, "删除")) { _, _ -> error("tapped on a page the model has not seen") })
        })
        val brain = ScriptedBrain(true, say(Move.Type(1, "赵敏"), Move.Type(2, "13900001111"), Move.Tap(3), Move.Tap(1)), say(Move.Done("加好了")))
        val end = rig.run(brain, "把赵敏加到通讯录，电话 13900001111")
        assertEquals(mapOf("姓名" to "赵敏", "电话" to "13900001111"), end!!.task.submitted.single().fields)
        assertEquals(3, rig.phone.moves.size)
        assertEquals(2, brain.inputs.size)
    }

    @Test
    fun aTargetThatDoesNotFitTheNumberIsQuestionedOnce() = runTest {
        val rig = Rig(this, page("信息", button(1, "附件")))
        val brain = ScriptedBrain(true, say(Move.Tap(1, target = "发送")), say(Move.Tap(1, target = "发送")), say(Move.GiveUp("算了")))
        rig.run(brain)
        assertEquals("你说要点「发送」，但 1 号是「附件」。核对编号再来。", brain.inputs[1].notice)
        assertEquals(1, rig.phone.moves.size)
    }

    @Test
    fun nonsenseNeverReachesThePhone() = runTest {
        val rig = Rig(this, plain)
        val brain = ScriptedBrain(true, say(Move.Tap(42)), say(Move.Tap()), say(Move.Tap(at = Point(3.0, 0.1))), say(Move.Type(1, "x")), say(Move.OpenPage("设置/不存在")), say(Move.GiveUp("不行")))
        rig.run(brain)
        assertTrue(rig.phone.moves.isEmpty())
        assertTrue(brain.inputs.drop(1).all { it.notice != null })
    }

    @Test
    fun aMissedTouchIsNotRepeatedBlindlyAndAnUnsureSendAsksFirst() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        val brain = ScriptedBrain(true, type("短信内容", "我到了"), { rig.phone.nextTouches += Touch.Unsure; tap("发送")(it) }, tap("发送"), say(Move.GiveUp("不确定")))
        rig.owner.answers += "先别"
        val end = rig.run(brain, "给妈妈发短信说我到了")!!
        assertFalse(end.task.log[1].sure)
        assertTrue("不确定" in end.task.log[1].result)
        assertEquals(1, rig.owner.questions.size)
        assertTrue(chat.sent.isEmpty())
        assertEquals(2, rig.phone.moves.size, "no second tap after the owner said no")
    }

    @Test
    fun aSendWithoutAnyVisibleEffectIsNotSimplySentAgain() = runTest {
        // The message goes out, but the page never shows it.
        var sent = 0
        var draft = ""
        val rig = Rig(this, FakePage("sms", "信息", "妈妈", { listOf(row(1, draft, NodeKind.Input, hint = "短信内容"), button(2, "发送")) }) { m, n ->
            if (m is Move.Type) draft = m.text
            if (n?.text == "发送") sent++
        })
        rig.owner.answers += "先别"
        val end = rig.run(ScriptedBrain(true, type("短信内容", "我到了"), tap("发送"), tap("发送"), say(Move.GiveUp("不确定"))), "给妈妈发短信说我到了")!!
        assertEquals(1, sent)
        assertFalse(end.task.log[1].sure)
        assertEquals("上次点「发送」，没看出有没有成功。再来一次吗？", rig.owner.questions.single())
    }

    @Test
    fun whateverTheModelDoesThePromisesHold() = runTest {
        repeat(400) { seed ->
            val random = Random(seed)
            val sent = mutableListOf<Pair<String, String>>()
            lateinit var rig: Rig
            lateinit var list: FakePage
            fun chat(who: String): FakePage {
                var draft = ""
                return FakePage("sms", "信息", who, { listOf(row(1, draft, NodeKind.Input, hint = "短信内容"), button(2, "发送"), button(3, "电话")) }) { m, n ->
                    if (m is Move.Type) draft = m.text
                    if (m == Move.Back) rig.phone.show(list)
                    if (n?.text == "发送" && draft.isNotEmpty()) {
                        sent += who to draft
                        if (random.nextInt(4) > 0) draft = "" // sometimes nothing shows that it was sent
                    }
                    if (n?.text == "电话") rig.phone.show(page("弹窗 打电话？", button(1, "取消")) { _, _ -> rig.phone.show(list) })
                }
            }
            list = page("对话", row(1, "妈妈"), row(2, "爸爸"), row(3, "10086")) { _, n -> n?.let { rig.phone.show(chat(it.text)) } }
            rig = Rig(this, list)
            repeat(200) { rig.owner.answers += if (random.nextInt(12) == 0) null else "先别" }
            val texts = listOf("我晚点到家", "好的", "号码是 13800138000", "")
            fun move(): Move = when (random.nextInt(14)) {
                in 0..3 -> Move.Tap(random.nextInt(5), target = listOf("", "发送", "妈妈").random(random))
                in 4..6 -> Move.Type(random.nextInt(3), texts.random(random))
                7 -> Move.Back
                8 -> Move.Enter
                9 -> listOf(Move.ReadList, Move.Wait(), Move.Scroll()).random(random)
                10 -> Move.OpenApp("信息")
                11 -> Move.Ask(listOf("发给谁？", "几点？", "").random(random))
                12 -> Move.Hold(1)
                else -> if (random.nextInt(4) == 0) Move.Done("好了") else Move.Tap(2)
            }
            val brain = ScriptedBrain(seed % 2 == 0, { if (random.nextInt(10) == 0) rig.phone.nextTouches += Touch.entries.random(random); StepAnswer(moves = List(random.nextInt(1, 4)) { move() }) })
            val end = rig.run(brain, "给妈妈和爸爸发短信说我晚点到家")
            assertNotNull(end, "seed $seed")
            assertEquals(sent.distinct(), sent, "seed $seed sent something twice")
            assertTrue(sent.none { "138" in it.second }, "seed $seed sent an invented number")
            assertTrue(brain.inputs.size <= 82, "seed $seed took ${brain.inputs.size} calls")
            assertEquals(end.task.log.map { it.step }.distinct().sorted(), end.task.log.map { it.step }, "seed $seed")
            if ((end.ending as? Ending.Done)?.certain == true) assertTrue(end.task.typed.isEmpty() || brain.info.strong, "seed $seed claims to be done with a draft open")
        }
    }

    @Test
    fun aNumberSeenOnTheWayMayBeTyped() = runTest {
        val chat = Chat("新信息")
        val rig = Rig(this, plain)
        rig.phone.show(page("李强", row(1, "138 0013 8000", NodeKind.Text), button(2, "发短信")) { _, _ -> rig.phone.show(chat.page) })
        val end = rig.run(ScriptedBrain(true, tap("发短信"), type("短信内容", "李强的号码是13800138000"), say(Move.GiveUp("够了"))), "把李强的号码发给陈静")
        assertEquals("李强的号码是13800138000", chat.draft)
        assertEquals("李强的号码是13800138000", end!!.task.typed["短信内容"])
    }

    @Test
    fun anUnknownNumberTheOwnerConfirmsIsTyped() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        rig.owner.answers += "可以用"
        rig.run(ScriptedBrain(true, type("短信内容", "一共 2726784"), type("短信内容", "一共 2726784"), say(Move.GiveUp("够了"))), "3456 乘 789 是多少，发给妈妈")
        assertEquals("一共 2726784", chat.draft)
    }

    @Test
    fun theOwnersNoEndsTheTask() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        rig.owner.approves = false
        val brain = ScriptedBrain(true, type("短信内容", "我到了"), tap("发送"), tap("发送"))
        val end = rig.run(brain, "给妈妈发短信说我到了")
        assertIs<Ending.NotDone>(end?.ending)
        assertEquals(2, brain.inputs.size)
        assertTrue(chat.sent.isEmpty())
    }

    @Test
    fun theOwnerPaysAndTheTaskGoesOn() = runTest {
        val rig = Rig(this, page("订单", button(1, "付款"), button(2, "取消")))
        val brain = ScriptedBrain(true, tap("付款"), say(Move.Done("付好了")))
        assertIs<Ending.Done>(rig.run(brain, "把订单付了")?.ending)
        assertTrue(rig.phone.moves.isEmpty())
        rig.owner.takesOver = false
        val no = rig.run(ScriptedBrain(true, tap("付款")), "把订单付了")!!
        assertIs<Ending.NotDone>(no.ending)
        assertTrue(no.keep)
    }

    @Test
    fun aWholeListIsReadFromTheTop() = runTest {
        val list = LongList((1..9).map { "$it:00 闹钟" }, window = 4, bar = "底栏")
        val rig = Rig(this, list.page).also { list.rig = it }
        val brain = ScriptedBrain(true, say(Move.Scroll()), say(Move.ReadList), say(Move.Done("9 个")))
        val end = rig.run(brain, "我有几个闹钟？")!!
        val rows = Regex("""\d:00""").findAll(end.task.log[1].result).map { it.value }.toList()
        assertEquals((1..9).map { "$it:00" }, rows)
        assertTrue("全部" in end.task.log[1].result)
    }

    @Test
    fun aLongListIsShownWholeForOneStep() = runTest {
        val rows = (1..60).map { "第 $it 位联系人" }
        val list = LongList(rows, window = 12)
        val rig = Rig(this, list.page).also { list.rig = it }
        val brain = ScriptedBrain(true, say(Move.ReadList), say(Move.Wait(300)), say(Move.GiveUp("够了")))
        rig.run(brain)
        assertTrue("记进 note" in brain.inputs[1].notice!!)
        assertTrue(brain.inputs[1].hints.size > 1 && brain.inputs[1].hints.all { it.length < 300 })
        assertTrue(brain.inputs[2].hints.isEmpty())
        // Two rows a time, 15 times, on top of the first 12: 42 of 60, and it says so.
        assertTrue("没读完" in brain.inputs[1].task.log.last().result)
        assertEquals((1..42).toList(), Regex("""第 (\d+) 位""").findAll(brain.inputs[1].task.log.last().result).map { it.groupValues[1].toInt() }.toList())
    }

    @Test
    fun aFarRowOfAMergedListIsScrolledTo() = runTest {
        val list = LongList((1..12).map { "第${it}项" }, window = 4)
        val rig = Rig(this, list.page).also { list.rig = it }
        rig.run(ScriptedBrain(false, { input ->
            assertEquals((1..12).map { "第${it}项" }, input.screen.elements.filter { it.number > 0 }.map { it.text })
            StepAnswer(moves = listOf(Move.Tap(input.number("第2项")!!)))
        }, say(Move.Done("好了"))))
        assertEquals("第2项", list.opened)
    }

    @Test
    fun aMergedListShowsTheNewStateOfASwitch() = runTest {
        val on = mutableSetOf<Int>()
        var top = 0
        val rig = Rig(this, FakePage("settings", "设置", "全部", {
            (top until top + 3).map { i -> row(i - top + 1, "第 $i 项 · ${if (i in on) "开" else "关"}") } +
                RawNode(99, kind = NodeKind.List, scrollable = true, state = if (top < 5) "more" else "", box = Box(0.0, 0.0, 1.0, 1.0))
        }) { m, n ->
            if (m is Move.Scroll) top = if (m.direction == Direction.Down) minOf(top + 2, 5) else maxOf(top - 2, 0)
            if (m is Move.Tap && n != null) on += top + n.ref - 1
        })
        val brain = ScriptedBrain(false, tap("第 1 项 · 关"), tap("第 6 项 · 关"), say(Move.Done("好了")))
        rig.run(brain)
        assertEquals(setOf(1, 6), on)
        val rows = brain.inputs[2].screen.elements.map { it.text }
        assertEquals(8, rows.size, "$rows")
        assertTrue("第 1 项 · 开" in rows && "第 6 项 · 开" in rows, "$rows")
    }

    // ---- Loops and limits

    @Test
    fun goingBackAndForthIsPointedOut() = runTest {
        val rig = Rig(this, plain)
        lateinit var a: FakePage
        val b = page("乙", button(1, "去甲")) { _, _ -> rig.phone.show(a) }
        a = page("甲", button(1, "去乙")) { _, _ -> rig.phone.show(b) }
        rig.phone.show(a)
        val brain = ScriptedBrain(true, { StepAnswer(moves = listOf(Move.Tap(1))) })
        val end = rig.run(brain)
        assertTrue(brain.inputs.any { it.notice.orEmpty().startsWith("你在两个页面之间来回") })
        assertTrue(brain.inputs.any { it.notice.orEmpty().startsWith("最近 10 步没有进展") })
        assertIs<Ending.NotDone>(end?.ending)
        assertTrue(brain.inputs.size in 20..25, "${brain.inputs.size}")
    }

    @Test
    fun aTaskThatMovesGoesPastFortyStepsAndStopsAtEighty() = runTest {
        var n = 0
        val rig = Rig(this, FakePage("web", "网页", "", { listOf(row(1, "第 $n 页", NodeKind.Text), button(2, "下一页")) }) { _, _ -> n++ })
        val brain = ScriptedBrain(true, tap("下一页"))
        val end = rig.run(brain)
        assertEquals(80, n)
        assertTrue(rig.owner.questions.isEmpty())
        assertTrue("80" in end!!.ending.text)
        assertEquals("还剩 16 步，先做没完成的目标。", brain.inputs[24].notice)
    }

    @Test
    fun aTaskThatStandsStillAsksAtTheLimit() = runTest {
        var n = 0
        val rig = Rig(this, FakePage("web", "网页", "", { listOf(row(1, "第 ${minOf(n, 30) + (n % 3) * 100} 页", NodeKind.Text), button(2, "下一页")) }) { _, _ -> n++ })
        rig.owner.answers += "停在这"
        val end = rig.run(ScriptedBrain(true, tap("下一页")))
        assertEquals(1, rig.owner.questions.size)
        assertIs<Ending.NotDone>(end?.ending)
        assertTrue(n in 40..55, "$n")
    }

    @Test
    fun aPageThatNeverLoadsEndsTheTaskAndKeepsIt() = runTest {
        val rig = Rig(this, page("空白"))
        val brain = ScriptedBrain(true, tap("x"))
        val end = rig.run(brain)!!
        assertTrue(brain.inputs.isEmpty())
        assertTrue(end.keep)
    }

    // ---- Money

    private fun costly(micro: Long, move: suspend (StepInput) -> StepAnswer): suspend (StepInput) -> StepAnswer = { move(it).copy(usage = Usage(1, microDollars = micro)) }

    @Test
    fun theTaskLimitAsksBeforeTheNextCall() = runTest {
        var n = 0
        val rig = Rig(this, FakePage("web", "网页", "", { listOf(row(1, "第 $n 页", NodeKind.Text), button(2, "下一页")) }) { _, _ -> n++ })
        rig.settings = Settings(taskLimit = 500_000)
        rig.owner.answers += listOf("继续", "停在这")
        val brain = ScriptedBrain(true, costly(200_000, tap("下一页")))
        val end = rig.run(brain)!!
        // 0.2 each: asks after 0.6, and again after another 0.5.
        assertEquals(listOf("这件事已经花了约 $0.60，到了你定的 $0.50。还要继续吗？", "这件事已经花了约 $1.20，到了你定的 $0.50。还要继续吗？"), rig.owner.questions)
        assertEquals(6, brain.inputs.size)
        assertIs<Ending.NotDone>(end.ending)
        assertEquals(1_200_000, Spending(rig.files, rig.clock).today())
    }

    @Test
    fun aYesToTheCostSurvivesAPause() = runTest {
        val rig = Rig(this, plain)
        rig.settings = Settings(taskLimit = 100)
        rig.owner.answers += "继续"
        val task = TaskRecord("t", "试一下", Lang.Zh, 0, usage = Usage(1, microDollars = 100))
        val spending = Spending(rig.files, rig.clock)
        repeat(2) { rig.run(ScriptedBrain(true, say(Move.GiveUp("够了"))), task = task, spending = spending) }
        assertEquals(1, rig.owner.questions.size)
    }

    @Test
    fun theDayLimitCountsOtherTasksToo() = runTest {
        val rig = Rig(this, plain)
        Spending(rig.files, rig.clock).add(3_000_000)
        val brain = ScriptedBrain(true, tap("进入"))
        val end = rig.run(brain)!!
        assertTrue("今天" in rig.owner.questions.single())
        assertTrue(brain.inputs.isEmpty())
        assertTrue(end.keep, "nobody answered, so it can go on later")
    }

    // ---- A brain in trouble

    @Test
    fun troubleThatMayPassIsTriedAgainWithGrowingPauses() = runTest {
        val at = mutableListOf<Long>()
        val brain = ScriptedBrain(true, { at += currentTime; if (at.size < 5) throw BrainFailure(BrainFailure.Kind.Network, "offline") else StepAnswer(moves = listOf(Move.GiveUp("好"))) })
        assertEquals("好", Rig(this, plain).run(brain)?.ending?.text)
        assertEquals(listOf(1_000L, 2_000, 4_000, 8_000), at.zipWithNext { a, b -> b - a })
    }

    @Test
    fun theProvidersOwnWaitingTimeIsRespected() = runTest {
        val at = mutableListOf<Long>()
        val brain = ScriptedBrain(true, { at += currentTime; if (at.size < 2) throw BrainFailure(BrainFailure.Kind.Busy, "429", retryAfterMs = 7_000) else StepAnswer(moves = listOf(Move.GiveUp("好"))) })
        Rig(this, plain).run(brain)
        assertEquals(7_000, at[1] - at[0])
    }

    @Test
    fun troubleThatWillNotPassEndsWithWordsTheOwnerCanActOn() = runTest {
        for ((kind, word) in listOf(BrainFailure.Kind.Key to "密钥", BrainFailure.Kind.Credit to "余额", BrainFailure.Kind.ModelName to "模型名", BrainFailure.Kind.NoPictures to "截图")) {
            val brain = ScriptedBrain(true, { throw BrainFailure(kind, "401 raw text") })
            val end = Rig(this, plain).run(brain)!!
            assertEquals(1, brain.inputs.size, "$kind was tried again")
            assertTrue(word in end.ending.text && "401" !in end.ending.text, end.ending.text)
            assertTrue(end.keep)
        }
    }

    @Test
    fun badAnswersEndTheTaskAndNeverAsSuccess() = runTest {
        val brain = ScriptedBrain(true, { StepAnswer(moves = emptyList()) })
        assertIs<Ending.NotDone>(Rig(this, plain).run(brain)?.ending)
        assertEquals(3, brain.inputs.size)
    }

    @Test
    fun aBrainThatHangsOrBreaksIsNotTheEndOfTheApp() = runTest {
        val hangs = ScriptedBrain(true, { awaitCancellation() })
        assertIs<Ending.NotDone>(Rig(this, plain).run(hangs)?.ending)
        assertEquals(5, hangs.inputs.size)
        val breaks = ScriptedBrain(true, { error("NullPointerException") })
        assertIs<Ending.NotDone>(Rig(this, plain).run(breaks)?.ending)
    }

    // ---- The record

    @Test
    fun aMoveIsOnDiskBeforeItTouchesThePhone() = runTest {
        val rig = Rig(this, plain)
        var before: LogLine? = null
        rig.gate.beforeAct = { before = rig.saves.last().log.last() }
        val end = rig.run(ScriptedBrain(true, tap("进入"), say(Move.GiveUp("够了"))))!!
        assertFalse(assertNotNull(before).sure)
        assertEquals("点「进入」", before.did)
        assertTrue(end.task.log.first().sure)
        assertEquals(1, end.task.log.size)
    }

    @Test
    fun aPasswordIsNeverWrittenDown() = runTest {
        var secret = ""
        val field = { RawNode(1, kind = NodeKind.Input, hint = "密码", editable = true, secret = true, state = secret.length.toString(), box = Box(0.0, 0.0, 1.0, 0.1)) }
        val rig = Rig(this, FakePage("bank", "银行", "登录", { listOf(field(), row(2, if (secret.isEmpty()) "空" else "已填", NodeKind.Text)) }) { m, _ -> if (m is Move.Type) secret = m.text })
        rig.run(ScriptedBrain(true, type("密码", "hunter2"), say(Move.GiveUp("够了"))), "密码是 hunter2")
        assertEquals("hunter2", secret)
        assertTrue(rig.saves.none { r -> r.log.any { "hunter2" in it.toString() } || "hunter2" in r.typed.toString() })
    }
}
