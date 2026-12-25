package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.*
import dev.phoneagent.core.fake.FakeFiles
import dev.phoneagent.core.fake.FakePage
import dev.phoneagent.core.fake.row
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What goes wrong for a real owner: pages that change under our hands, pages that open filled in, equal names. */
@OptIn(ExperimentalCoroutinesApi::class)
class HardCasesTest {
    private val plain = page("首页", row(1, "内容", NodeKind.Text), button(2, "进入"))

    // ---- Looking again

    /** Like the real gate: nothing is touched on a screen that is no longer the one the model chose on. */
    private fun Rig.strict() = apply {
        gate.refuses = { _, chosen -> "屏幕已经变了，这一步没有做。".takeIf { FakeReader().read(phone.look(false), Lang.Zh).fingerprint != chosen.fingerprint } }
    }

    @Test
    fun aPopUpThatCameWhileTheModelWasThinkingIsShownToItNext() = runTest {
        val rig = Rig(this, plain).strict()
        val popUp = page("弹窗 更新", button(1, "以后再说")) { _, _ -> rig.phone.show(plain) }
        val brain = ScriptedBrain(true, { rig.phone.show(popUp); tap("进入")(it) }, tap("以后再说"), tap("进入"), say(Move.GiveUp("够了")))
        rig.run(brain)
        assertEquals("信息 · 弹窗 更新", brain.inputs[1].screen.title)
        assertTrue("屏幕已经变了" in brain.inputs[1].notice!!)
        assertEquals(2, rig.phone.moves.size)
    }

    @Test
    fun afterAnAnswerTheModelSeesThePageOfNow() = runTest {
        val rig = Rig(this, plain)
        val owner = object : Owner by rig.owner {
            override suspend fun answer(question: String, choices: List<String>): String { rig.phone.show(page("别处", row(1, "新的"))); return "好" }
        }
        val brain = ScriptedBrain(true, say(Move.Ask("发给谁？")), say(Move.GiveUp("够了")))
        rig.run(brain, owner = owner)
        assertEquals("信息 · 别处", brain.inputs[1].screen.title)
        assertEquals("主人说：好", brain.inputs[1].notice)
    }

    @Test
    fun aMessageThatWentOutLateIsStillCounted() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        // The tap lands, but the message leaves the field only while the model is thinking.
        val brain = ScriptedBrain(
            true, type("短信内容", "我晚点到家"), { rig.phone.nextTouches += Touch.Unsure; tap("发送")(it) },
            { chat.sent += chat.draft; chat.draft = ""; StepAnswer(moves = listOf(Move.Tap(77))) }, type("短信内容", "我晚点到家"), say(Move.GiveUp("够了")),
        )
        val end = rig.run(brain, "给妈妈发短信说我晚点到家")!!
        assertEquals("我晚点到家", end.task.submitted.single().fields["短信内容"])
        assertTrue("已经提交过" in brain.inputs[4].notice!!, brain.inputs[4].notice)
    }

    @Test
    fun aSendThatShowsLateStillBecomesAStepOfTheShortcut() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        val brain = ScriptedBrain(
            true, type("短信内容", "我晚点到家"), { rig.phone.nextTouches += Touch.Unsure; tap("发送")(it) },
            { chat.sent += chat.draft; chat.draft = ""; StepAnswer(moves = listOf(Move.Wait(500))) }, say(Move.Done("发好了")),
        )
        val end = rig.run(brain, "给妈妈发短信说我晚点到家")!!
        val send = end.task.log[1]
        assertTrue(send.worked && send.sure)
        assertEquals("发送", send.trace?.selector?.text)
        assertEquals(send.step, end.task.submitted.single().step)
        assertEquals(Ending.Done("发好了"), end.ending)
    }

    @Test
    fun aMessageThatGoesOutWhileTheModelScrollsIsCounted() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        val brain = ScriptedBrain(
            true, type("短信内容", "我晚点到家"), { rig.phone.nextTouches += Touch.Unsure; tap("发送")(it) },
            { chat.sent += chat.draft; chat.draft = ""; StepAnswer(moves = listOf(Move.Scroll())) }, type("短信内容", "我晚点到家"), say(Move.GiveUp("够了")),
        )
        val end = rig.run(brain, "给妈妈发短信说我晚点到家")!!
        assertEquals(2, end.task.submitted.single().step)
        assertEquals("", chat.draft)
    }

    @Test
    fun theOwnersNoToARepeatHolds() = runTest {
        var sent = 0
        var draft = ""
        val rig = Rig(this, FakePage("sms", "信息", "妈妈", { listOf(row(1, draft, NodeKind.Input, hint = "短信内容"), button(2, "发送")) }) { m, n ->
            if (m is Move.Type) draft = m.text
            if (n?.text == "发送") sent++ // and nothing shows it
        })
        rig.owner.answers += "先别"
        val brain = ScriptedBrain(true, type("短信内容", "我到了"), tap("发送"), tap("发送"), tap("发送"), type("短信内容", ""), type("短信内容", "我到了"), tap("发送"), say(Move.GiveUp("够了")))
        rig.run(brain, "给妈妈发短信说我到了")
        assertEquals(1, sent)
        assertEquals(1, rig.owner.questions.size)
    }

    @Test
    fun aFingerRightAfterTypingDoesNotHideTheDraft() = runTest {
        val chat = Chat()
        var last: StepInput? = null
        val rig = RunnerRig(this, chat.page) {
            ScriptedBrain(true, { last = it; if (it.task.submitted.isNotEmpty()) StepAnswer(moves = listOf(Move.GiveUp("够了"))) else if (chat.draft == "") type("短信内容", "我晚点到家")(it) else tap("发送")(it) })
        }
        rig.runner.start("给妈妈发短信说我晚点到家")
        while (chat.draft == "") { advanceTimeBy(10); runCurrent() }
        rig.runner.ownerTouched() // the text is in the field, but nobody has looked yet
        advanceTimeBy(3_000)
        rig.runner.reply(Reply.Say("接着做"))
        advanceTimeBy(3_000)
        rig.runner.reply(Reply.Approve(rig.state.question!!.id, true))
        advanceUntilIdle()
        assertEquals(listOf("我晚点到家"), chat.sent)
        assertEquals("我晚点到家", last?.task?.submitted?.single()?.fields?.get("短信内容"))
    }

    @Test
    fun theReturnKeyIsNotAWayAroundTheQuestion() = runTest {
        var sent = 0
        var draft = ""
        val rig = Rig(this, FakePage("sms", "信息", "妈妈", { listOf(row(1, draft, NodeKind.Input, hint = "短信内容"), button(2, "发送")) }) { m, n ->
            if (m is Move.Type) draft = m.text
            if (n?.text == "发送" || m == Move.Enter) sent++ // and nothing shows it
        })
        rig.owner.answers += "先别"
        rig.run(ScriptedBrain(true, type("短信内容", "我到了"), tap("发送"), say(Move.Enter), say(Move.GiveUp("够了"))), "给妈妈发短信说我到了")
        assertEquals(1, sent)
        assertEquals("上次点「发送」，没看出有没有成功。再来一次吗？", rig.owner.questions.single())
    }

    @Test
    fun aFingerRightAfterSendingDoesNotHideThatItWasSent() = runTest {
        // The page shows sent messages, as every chat does.
        val sent = mutableListOf<String>()
        var draft = ""
        val rig = RunnerRig(this, FakePage("sms", "信息", "妈妈", { sent.mapIndexed { i, t -> row(3 + i, t, NodeKind.Text) } + listOf(row(1, draft, NodeKind.Input, hint = "短信内容"), button(2, "发送")) }) { m, n ->
            if (m is Move.Type) draft = m.text
            if (n?.text == "发送" && draft != "") { sent += draft; draft = "" }
        }) { ScriptedBrain(true, { if (it.task.submitted.isNotEmpty()) StepAnswer(moves = listOf(Move.Done("发好了"))) else if (draft == "") type("短信内容", "我晚点到家")(it) else tap("发送")(it) }) }
        rig.runner.start("给妈妈发短信说我晚点到家")
        advanceTimeBy(3_000)
        rig.runner.reply(Reply.Approve(rig.state.question!!.id, true))
        while (sent.isEmpty()) { advanceTimeBy(10); runCurrent() }
        rig.runner.ownerTouched()
        advanceTimeBy(3_000)
        rig.runner.reply(Reply.Say("接着做"))
        advanceUntilIdle()
        assertEquals(listOf("我晚点到家"), sent)
        assertEquals(Ending.Done("发好了"), rig.state.ending)
    }

    @Test
    fun theOwnersNoToARepeatOutlivesAPauseAndOtherTexts() = runTest {
        var sent = 0
        var draft = ""
        val rig = Rig(this, FakePage("sms", "信息", "妈妈", { listOf(row(1, draft, NodeKind.Input, hint = "短信内容"), button(2, "发送"), button(3, "清空")) }) { m, n ->
            if (m is Move.Type) draft = m.text
            if (n?.text == "清空") draft = ""
            if (n?.text == "发送") { if (draft == "我到了") sent++ else draft = "" } // only for the first text nothing shows it
        })
        rig.owner.answers += "先别"
        val half = rig.run(ScriptedBrain(true, type("短信内容", "我到了"), tap("发送"), tap("发送"), say(Move.GiveUp("够了"))), "给妈妈发短信说我到了")!!
        val end = rig.run(ScriptedBrain(true, type("短信内容", "在楼下"), tap("发送"), type("短信内容", "我到了"), tap("发送"), say(Move.GiveUp("够了"))), task = half.task)!!
        assertEquals(1, sent)
        assertEquals(1, rig.owner.questions.size, "asked again: ${rig.owner.questions}")
        assertEquals(listOf("在楼下"), end.task.submitted.map { it.fields.values.single() }, "another text is no repeat")
    }

    @Test
    fun aFilledInPageIsNotSentTwiceEither() = runTest {
        var sent = 0
        val rig = Rig(this, plain)
        rig.pages = listOf(write)
        val form = page("新信息", row(1, "我晚点到家", NodeKind.Input, hint = "短信内容"), button(2, "发送")) { _, n -> if (n?.text == "发送") sent++ }
        rig.phone.show(page("首页", button(2, "进入")) { m, _ -> if (m is Move.OpenPage) rig.phone.show(form) })
        rig.owner.answers += "先别"
        rig.run(ScriptedBrain(true, say(Move.OpenPage("信息/写短信", mapOf("number" to "13900001111", "text" to "我晚点到家"))), tap("发送"), tap("发送"), say(Move.GiveUp("够了"))), "给 13900001111 发短信说我晚点到家")
        assertEquals(1, sent)
    }

    // ---- Pages the phone opens by itself

    private val write = PageInfo("信息/写短信", listOf("number", "text"), Risk.Edit)
    private val alarm = PageInfo("时钟/新建闹钟", listOf("hour", "minute"), Risk.Edit)

    @Test
    fun aMessagePageThatOpensFilledInHasNotSentAnything() = runTest {
        val chat = Chat()
        val rig = Rig(this, plain)
        rig.pages = listOf(write)
        rig.phone.show(page("首页", button(2, "进入")) { m, _ -> if (m is Move.OpenPage) { chat.draft = m.values.getValue("text"); rig.phone.show(chat.page) } })
        val brain = ScriptedBrain(true, say(Move.OpenPage("信息/写短信", mapOf("number" to "13900001111", "text" to "我晚点到家"))), say(Move.Done("发好了")), tap("发送"), say(Move.Done("发好了")))
        val end = rig.run(brain, "给 13900001111 发短信说我晚点到家")!!
        assertTrue(brain.inputs[1].task.submitted.isEmpty())
        assertTrue("还没保存或发送" in brain.inputs[2].notice.orEmpty(), brain.inputs[2].notice)
        assertEquals(listOf("我晚点到家"), chat.sent)
        assertEquals(Ending.Done("发好了"), end.ending)
    }

    @Test
    fun openingTheSameFilledInPageAgainStillHasNotSentAnything() = runTest {
        val chat = Chat().apply { draft = "我晚点到家" }
        val rig = Rig(this, chat.page)
        rig.pages = listOf(write)
        // The page is in front already, so nothing changes.
        val brain = ScriptedBrain(true, say(Move.OpenPage("信息/写短信", mapOf("number" to "13900001111", "text" to "我晚点到家"))), tap("发送"), say(Move.Done("发好了")))
        rig.run(brain, "给 13900001111 发短信说我晚点到家")
        assertTrue(brain.inputs[1].task.submitted.isEmpty())
        assertEquals(listOf("我晚点到家"), chat.sent)
    }

    @Test
    fun anAlarmPageThatWaitsForSaveIsNotDoneYet() = runTest {
        var saved = 0
        val rig = Rig(this, plain)
        rig.pages = listOf(alarm)
        val form = FakePage("clock", "时钟", "新建闹钟", { listOf(row(1, "07:30", NodeKind.Text), row(2, "", NodeKind.Input, hint = "标签"), button(3, "保存")) }) { _, n -> if (n?.text == "保存") { saved++; rig.phone.show(page("闹钟", row(1, "07:30"), app = "clock", appName = "时钟")) } }
        rig.phone.show(page("首页", button(2, "进入")) { m, _ -> if (m is Move.OpenPage) rig.phone.show(form) })
        val brain = ScriptedBrain(true, say(Move.OpenPage("时钟/新建闹钟", mapOf("hour" to "7", "minute" to "30"))), tap("保存"), say(Move.Done("定好了")))
        rig.run(brain, "定一个七点半的闹钟")
        assertTrue(brain.inputs[1].task.submitted.isEmpty())
        assertEquals(1, saved)
    }

    @Test
    fun anAlarmSetWithoutAnythingToSeeIsNotSetTwice() = runTest {
        val rig = Rig(this, plain)
        rig.pages = listOf(alarm)
        val set = say(Move.OpenPage("时钟/新建闹钟", mapOf("hour" to "7", "minute" to "30")))
        val brain = ScriptedBrain(true, set, set, say(Move.OpenPage("时钟/新建闹钟", mapOf("hour" to "8", "minute" to "30"))), say(Move.GiveUp("够了")))
        val end = rig.run(brain, "定七点半和八点半的闹钟")!!
        assertEquals(listOf("7", "8"), rig.phone.moves.map { (it as Move.OpenPage).values["hour"] })
        assertTrue("已经提交过" in brain.inputs[2].notice.orEmpty(), brain.inputs[2].notice)
        assertTrue(end.task.log[0].worked)
        assertNotNull(end.task.log[0].trace)
    }

    @Test
    fun anAlarmThatMayHaveBeenSetIsNotSetAgainWithoutAsking() = runTest {
        val rig = Rig(this, plain)
        rig.pages = listOf(alarm)
        val move = Move.OpenPage("时钟/新建闹钟", mapOf("hour" to "7", "minute" to "30"))
        val cutOff = LogLine(1, move, Words(Lang.Zh).did(move, null), "", "clock", sure = false)
        rig.owner.answers += "先别"
        rig.run(ScriptedBrain(true, say(move), say(Move.GiveUp("够了"))), task = TaskRecord("t", "定七点半的闹钟", Lang.Zh, 0, log = listOf(cutOff)))
        assertEquals(1, rig.owner.questions.size)
        assertTrue(rig.phone.moves.isEmpty())
    }

    @Test
    fun copyingATextDoesNotForbidTypingIt() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        rig.pages = listOf(PageInfo("剪贴板/复制", listOf("text"), Risk.Edit))
        rig.run(ScriptedBrain(true, say(Move.OpenPage("剪贴板/复制", mapOf("text" to "我晚点到家"))), type("短信内容", "我晚点到家"), tap("发送"), say(Move.GiveUp("够了"))), "复制我晚点到家，再发给妈妈")
        assertEquals(listOf("我晚点到家"), chat.sent)
    }

    @Test
    fun twoPeopleMayGetTheSameWordsThroughFilledInPages() = runTest {
        for ((said, times) in listOf("给妈妈和爸爸都发短信说我晚点到家" to 2, "给妈妈发短信说我晚点到家" to 1)) {
            val sent = mutableListOf<String>()
            lateinit var rig: Rig
            fun compose(number: String, text: String): FakePage {
                var draft = text
                return FakePage("sms", "信息", number, { listOf(row(1, draft, NodeKind.Input, hint = "短信内容"), button(2, "发送")) }) { m, n ->
                    if (m is Move.OpenPage) rig.phone.show(compose(m.values.getValue("number"), m.values.getValue("text")))
                    if (n?.text == "发送" && draft != "") { sent += "$number $draft"; draft = "" }
                }
            }
            rig = Rig(this, plain)
            rig.pages = listOf(write)
            rig.phone.show(page("联系人", row(1, "妈妈 13900001111"), row(2, "爸爸 13900002222")) { m, _ -> if (m is Move.OpenPage) rig.phone.show(compose(m.values.getValue("number"), m.values.getValue("text"))) })
            fun open(number: String) = say(Move.OpenPage("信息/写短信", mapOf("number" to number, "text" to "我晚点到家")))
            rig.run(ScriptedBrain(true, open("13900001111"), tap("发送"), open("13900001111"), open("13900002222"), tap("发送"), say(Move.GiveUp("够了"))), said)
            assertEquals(listOf("13900001111 我晚点到家", "13900002222 我晚点到家").take(times), sent, said)
        }
    }

    // ---- Once only

    @Test
    fun aSaveWithoutAnyVisibleEffectIsNotSimplyRepeated() = runTest {
        var name = ""
        val saved = mutableListOf<String>()
        val rig = Rig(this, FakePage("contacts", "通讯录", "新建联系人", { listOf(row(1, name, NodeKind.Input, hint = "姓名"), button(2, "保存")) }) { m, n ->
            if (m is Move.Type) name = m.text
            if (n?.text == "保存") saved += name
        })
        rig.owner.answers += "先别"
        rig.run(ScriptedBrain(true, type("姓名", "赵敏"), tap("保存"), tap("保存"), say(Move.GiveUp("够了"))), "把赵敏加到通讯录")
        assertEquals(listOf("赵敏"), saved)
        assertEquals(1, rig.owner.questions.size)
    }

    @Test
    fun theOwnerIsNotAskedWhenTheSaveWentThroughMeanwhile() = runTest {
        var name = ""
        val saved = mutableListOf<String>()
        val rig = Rig(this, plain)
        rig.phone.show(FakePage("contacts", "通讯录", "新建联系人", { listOf(row(1, name, NodeKind.Input, hint = "姓名"), button(2, "保存")) }) { m, n ->
            if (m is Move.Type) name = m.text
            if (n?.text == "保存") saved += name
        })
        val done = page("赵敏", row(1, "赵敏", NodeKind.Text), app = "contacts", appName = "通讯录")
        val brain = ScriptedBrain(true, type("姓名", "赵敏"), tap("保存"), { rig.phone.show(done); tap("保存")(it) }, say(Move.Done("加好了")))
        val end = rig.run(brain, "把赵敏加到通讯录")!!
        assertEquals(listOf("赵敏"), saved)
        assertTrue(rig.owner.questions.isEmpty(), "${rig.owner.questions}")
        assertEquals("通讯录 · 赵敏", brain.inputs[3].screen.title.replace("信息", "通讯录"))
        assertEquals(1, end.task.submitted.size)
    }

    @Test
    fun aSaveThatACrashCutOffIsNotRepeatedWithoutAsking() = runTest {
        for ((second, questions) in listOf("赵敏" to 1, "李强" to 0)) {
            var name = ""
            val saved = mutableListOf<String>()
            val rig = Rig(this, FakePage("contacts", "通讯录", "新建联系人", { listOf(row(1, name, NodeKind.Input, hint = "姓名"), button(2, "保存")) }) { m, n ->
                if (m is Move.Type) name = m.text
                if (n?.text == "保存") { saved += name; name = "" }
            })
            rig.owner.answers += "先别"
            val log = listOf(
                LogLine(1, Move.Type(1, "赵敏"), "在「姓名」里输入「赵敏」", "", "contacts", risk = Risk.Edit),
                LogLine(2, Move.Tap(2, target = "保存"), "点「保存」", "", "contacts", sure = false),
            )
            val task = TaskRecord("t", "把赵敏和李强加到通讯录", Lang.Zh, 0, log = log, typed = mapOf("姓名" to "赵敏"))
            rig.run(ScriptedBrain(true, type("姓名", second), tap("保存"), say(Move.GiveUp("够了"))), task = task)
            assertEquals(questions, rig.owner.questions.size, second)
            assertEquals(if (questions == 0) listOf(second) else emptyList(), saved)
        }
    }

    @Test
    fun aShortMessageIsNotSentTwiceByTappingAtAPlace() = runTest {
        val sent = mutableListOf<String>()
        var draft = ""
        val send = button(2, "发送")
        val rig = Rig(this, FakePage("sms", "信息", "妈妈", { listOf(row(1, draft, NodeKind.Input, hint = "短信内容"), send) }) { m, n ->
            if (m is Move.Type) draft = m.text
            if (draft != "" && (n?.text == "发送" || m is Move.Tap && m.at?.let { it in send.box } == true)) { sent += draft; draft = "" }
        })
        val place = say(Move.Tap(at = send.box.center, target = "发送"))
        rig.run(ScriptedBrain(true, type("短信内容", "好的"), tap("发送"), type("短信内容", "好的"), place, say(Move.GiveUp("够了"))), "回复妈妈好的")
        assertEquals(listOf("好的"), sent)
    }

    @Test
    fun aTextThatTheOwnerHadWrittenCountsLikeOurs() = runTest {
        val chat = Chat().apply { draft = "我晚点到家" }
        val brain = ScriptedBrain(true, tap("发送"), type("短信内容", "我晚点到家"), tap("发送"), say(Move.Done("发好了")))
        val end = Rig(this, chat.page).run(brain, "把写好的短信发给妈妈")!!
        assertEquals(listOf("我晚点到家"), chat.sent)
        assertEquals(mapOf("短信内容" to "我晚点到家"), end.task.submitted.single().fields)
    }

    @Test
    fun aFormThatOpenedUnderAFingerIsStillADraft() = runTest {
        val rig = Rig(this, page("新信息", row(1, "我晚点到家", NodeKind.Input, hint = "短信内容"), button(2, "发送")))
        rig.pages = listOf(write)
        val cutOff = LogLine(1, Move.OpenPage("信息/写短信", mapOf("number" to "13900001111", "text" to "我晚点到家")), "打开信息/写短信", "", "sms", sure = false)
        val brain = ScriptedBrain(true, say(Move.Done("发好了")), say(Move.GiveUp("够了")))
        rig.run(brain, task = TaskRecord("t", "给 13900001111 发短信说我晚点到家", Lang.Zh, 0, log = listOf(cutOff)))
        assertTrue("还没保存或发送" in brain.inputs[1].notice!!, brain.inputs[1].notice)
    }

    @Test
    fun evenTheShortestMessageGoesOutOnce() = runTest {
        for (text in listOf("好", "👍", "ok")) {
            val chat = Chat()
            val brain = ScriptedBrain(true, type("短信内容", text), tap("发送"), type("短信内容", text), tap("发送"), say(Move.GiveUp("够了")))
            Rig(this, chat.page).run(brain, "回妈妈一个$text")
            assertEquals(listOf(text), chat.sent)
        }
    }

    @Test
    fun aPlaceIsOnlyGoodForThePageItWasChosenOn() = runTest {
        val tapped = mutableListOf<String>()
        var top = 0
        val rig = Rig(this, FakePage("list", "列表", "全部", { (top until top + 4).map { row(it - top + 1, "第 $it 项") } }) { m, _ ->
            if (m is Move.Scroll) top += 2
            if (m is Move.Tap) tapped += "第 ${top + ((m.at!!.y - 0.05) / 0.05).toInt() - 1} 项"
        })
        // The model means the row it saw, not the one that stands there after scrolling.
        val brain = ScriptedBrain(true, say(Move.Scroll(), Move.Tap(at = Point(0.5, 0.12), target = "第 0 项")), say(Move.GiveUp("够了")))
        rig.run(brain)
        assertTrue(tapped.isEmpty(), "$tapped")
        assertEquals(2, brain.inputs.size)
        assertEquals("第 2 项", brain.inputs[1].screen.elements.first().text)
    }

    // ---- Numbers

    @Test
    fun theOwnerIsAskedAboutEveryUnknownNumberAtOnce() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        rig.owner.answers += "不对"
        val both = type("短信内容", "李强 13800138000，陈静 13900139000")
        val brain = ScriptedBrain(true, both, both, type("短信内容", "陈静 139-0013-9000"), say(Move.GiveUp("够了")))
        rig.run(brain, "把李强和陈静的号码发给妈妈")
        assertEquals("", chat.draft)
        val question = rig.owner.questions.single()
        assertTrue("13800138000" in question && "13900139000" in question, question)
    }

    @Test
    fun theSampleNumberInAnEmptyFieldIsNotASource() {
        val field = Element(1, 1, Role.Input, "例如 13800138000", hint = "例如 13800138000", box = Box(0.0, 0.0, 1.0, 0.1), canType = true)
        val s = Sources().apply { saw(Screen(RawScreen(1, 0, "sms", "信息"), "信息", listOf(field), fingerprint = "")) }
        assertNotNull(s.unknownIn("13800138000", 2026))
    }

    @Test
    fun aPageFullOfDigitsDoesNotBreakAnything() {
        val s = Sources()
        s.heard("3,1".repeat(60_000) + " 李强 13800138000 " + "a1".repeat(60_000))
        assertEquals(null, s.unknownIn("13800138000", 2026))
        assertNotNull(s.unknownIn("13900139000", 2026))
    }

    // ---- Equal names

    private suspend fun kotlinx.coroutines.test.TestScope.askedAbout(said: String, first: String, second: String, title: String = "联系人", answer: String? = null): Pair<Rig, MutableList<Int>> {
        val opened = mutableListOf<Int>()
        val rig = Rig(this, page(title, row(1, first), row(2, second), row(3, "李四")) { _, n -> opened += n!!.ref })
        rig.owner.answers += answer ?: "都不是"
        rig.run(ScriptedBrain(false, say(Move.Tap(1)), say(Move.GiveUp("够了"))), said)
        return rig to opened
    }

    @Test
    fun twoRowsThatSayExactlyTheSameAreStillTwoPeople() = runTest {
        val (rig, opened) = askedAbout("给王伟发短信说明天见", "王伟", "王伟")
        assertEquals(1, rig.owner.questions.size)
        assertEquals(2, rig.owner.choices.single().toSet().size, "the owner must be able to tell them apart: ${rig.owner.choices}")
        assertTrue(opened.isEmpty())
        val (_, first) = askedAbout("给王伟发短信说明天见", "王伟", "王伟", answer = rig.owner.choices.single().first())
        assertEquals(listOf(1), first)
    }

    @Test
    fun aWordInTheMessageDoesNotMeanEverybody() = runTest {
        assertEquals(1, askedAbout("给王伟发短信说大家都到了", "王伟 13900001111", "王伟 13900002222").first.owner.questions.size)
        assertEquals(1, askedAbout("Text John that all is fine", "John Smith", "John Miller", title = "Contacts").first.owner.questions.size)
        assertEquals(0, askedAbout("给两个王伟都发短信", "王伟 13900001111", "王伟 13900002222").first.owner.questions.size)
        assertEquals(1, askedAbout("text john i am late", "John Smith", "John Miller", title = "Contacts").first.owner.questions.size)
        assertEquals(0, askedAbout("text john smith i am late", "John Smith", "John Miller", title = "Contacts").first.owner.questions.size)
    }

    @Test
    fun theOwnersChoiceHoldsEvenIfTheModelInsists() = runTest {
        val opened = mutableListOf<Int>()
        val rig = Rig(this, page("联系人", row(1, "王伟 13900001111"), row(2, "王伟 13900002222")) { _, n -> opened += n!!.ref })
        rig.owner.answers += "王伟 13900002222"
        rig.run(ScriptedBrain(false, say(Move.Tap(1))), "给王伟发短信说明天见")
        assertEquals(1, rig.owner.questions.size)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun twoEqualRowsOfALongListAreShownAsTwo() = runTest {
        val list = LongList(listOf("7:00", "7:00", "8:00", "9:00", "10:00"), window = 3)
        val rig = Rig(this, list.page).also { list.rig = it }
        val brain = ScriptedBrain(false, say(Move.GiveUp("够了")))
        rig.run(brain)
        assertEquals(listOf("7:00", "7:00", "8:00", "9:00", "10:00"), brain.inputs[0].screen.elements.filter { it.number > 0 }.map { it.text })
    }

    @Test
    fun aRowThatIsGoneIsNotOfferedAgain() = runTest {
        val rows = (1..9).map { "第${it}项" }.toMutableList()
        val list = LongList(rows, window = 3)
        val rig = Rig(this, list.page).also { list.rig = it }
        val brain = ScriptedBrain(false, { rows.remove("第1项"); tap("第1项")(it) }, say(Move.GiveUp("够了")))
        rig.run(brain)
        assertTrue(brain.inputs[1].screen.elements.none { it.text == "第1项" }, "${brain.inputs[1].screen.elements.map { it.text }}")
    }

    // ---- Done

    @Test
    fun aSmallBrainThatNeverSentAnythingIsNotBelieved() = runTest {
        for (said in listOf("给妈妈发短信说我到了", "Text Mom that I am here")) {
            val rig = Rig(this, plain)
            rig.phone.show(page("首页", button(1, "妈妈")) { _, _ -> rig.phone.show(Chat().page) })
            val end = rig.run(ScriptedBrain(false, tap("妈妈"), say(Move.Done("发好了"))), said)!!
            assertFalse((end.ending as Ending.Done).certain, said)
        }
    }

    @Test
    fun aCallThatMayNotHaveGoneThroughIsNotSoldAsDone() = runTest {
        val rig = Rig(this, page("妈妈", button(1, "提交")))
        val end = rig.run(ScriptedBrain(false, tap("提交"), say(Move.Done("好了"))), "提交这一页")!!
        assertFalse(end.task.log[0].sure)
        assertFalse((end.ending as Ending.Done).certain)
    }

    @Test
    fun anEmptiedFieldIsNotADraft() = runTest {
        val chat = Chat().apply { draft = "旧草稿" }
        val brain = ScriptedBrain(true, type("短信内容", ""), say(Move.Done("草稿清掉了")))
        val end = Rig(this, chat.page).run(brain, "把草稿清掉")!!
        assertEquals(2, brain.inputs.size)
        assertEquals(Ending.Done("草稿清掉了"), end.ending)
    }

    // ---- The runner

    @Test
    fun theLastCallIsPartOfTheBill() = runTest {
        val rig = RunnerRig(this, plain) { ScriptedBrain(true, { StepAnswer(moves = listOf(Move.GiveUp("不会")), usage = Usage(1, 1000, 0, 50, 7_000)) }) }
        rig.runner.start("试一下")
        advanceUntilIdle()
        assertEquals(Usage(1, 1000, 0, 50, 7_000), rig.state.usage)
    }

    @Test
    fun aPhoneThatStopsAnsweringIsNotTakenForAFinger() = runTest {
        var looks = 0
        val slow = FakePage("sms", "信息", "", { if (++looks > 1) throw IllegalStateException("gone"); listOf(button(1, "进入")) })
        val rig = RunnerRig(this, slow) { ScriptedBrain(true, tap("进入")) }
        rig.runner.start("试一下")
        advanceUntilIdle()
        assertIs<Ending.NotDone>(rig.state.ending)
    }

    @Test
    fun aRudeStopWhileTheOldTaskIsOfferedDoesNotLoseIt() = runTest {
        val rig = RunnerRig(this, Chat().page) { ScriptedBrain(true, { delay(60_000); StepAnswer(moves = listOf(Move.Back)) }) }
        rig.runner.start("第一件")
        advanceTimeBy(1_000)
        rig.runner.phoneLocked()
        advanceTimeBy(1_000)
        rig.runner.dismiss()
        rig.runner.offerUnfinished()
        advanceTimeBy(1_000)
        assertNotNull(rig.state.openQuestion)
        rig.runner.start("第二件")
        advanceTimeBy(1_000)
        assertEquals("第二件", rig.state.said)
        rig.runner.stop()
        advanceTimeBy(1_000)
        rig.runner.dismiss()
        rig.runner.offerUnfinished()
        advanceTimeBy(1_000)
        assertTrue("第一件" in rig.state.openQuestion!!.text)
    }

    @Test
    fun whateverTheOwnerPressesNothingHangsAndNothingMovesAfterAStop() = runTest {
        repeat(300) { seed ->
            val random = Random(seed)
            val chat = Chat()
            val files = FakeFiles()
            val rig = RunnerRig(this, chat.page, files) {
                ScriptedBrain(true, { input ->
                    delay(random.nextLong(900))
                    when (random.nextInt(9)) {
                        0 -> throw BrainFailure(BrainFailure.Kind.Network, "offline")
                        1 -> StepAnswer(moves = listOf(Move.Ask("发给谁？${random.nextInt(3)}", listOf("妈妈"))))
                        2 -> StepAnswer(moves = listOf(Move.HandOver("登录")))
                        3 -> StepAnswer(moves = listOf(Move.Done("发好了")))
                        4 -> StepAnswer(moves = listOf(Move.Back, Move.Wait(300)))
                        else -> if (chat.draft == "") type("短信内容", "我晚点到家")(input) else tap("发送")(input)
                    }
                })
            }
            rig.shortcuts.save(shortcut)
            rig.walk = { _, t, gate, onStep ->
                val screen = FakeReader().read(gate.look(false), Lang.Zh)
                onStep(t, "正在返回")
                if (gate.pass(Move.Back, screen, t, Lang.Zh) == Passage.Interrupted) Walk.Ended(t, Ending.Stopped("停了。"))
                else if (random.nextBoolean()) Walk.Finished(t) else Walk.Lost(t, 0, "")
            }
            var quiet = -1 // the number of moves when it was stopped
            repeat(40) { round ->
                advanceTimeBy(random.nextLong(1_500))
                runCurrent()
                val s = rig.state
                val at = "seed $seed round $round: $s"
                val open = listOfNotNull(s.question, s.openQuestion, s.handOver).size
                assertEquals(if (s.phase == Phase.Asking || s.phase == Phase.HandedOver) 1 else 0, open, at)
                assertEquals(s.phase == Phase.Finished, s.ending != null, at)
                if (quiet >= 0) assertEquals(quiet, rig.phone.moves.size, "moved after a stop, $at")
                when (random.nextInt(12)) {
                    0 -> { rig.runner.start("给妈妈发短信说我晚点到家"); chat.sent.clear(); quiet = -1 }
                    1 -> { rig.runner.runShortcut("s"); chat.sent.clear(); quiet = -1 }
                    2 -> { rig.runner.stop(); quiet = rig.phone.moves.size }
                    3 -> { rig.runner.ownerTouched(); if (random.nextBoolean()) chat.draft = "" }
                    4 -> { rig.runner.phoneLocked(); quiet = rig.phone.moves.size }
                    5 -> { rig.runner.dismiss(); rig.runner.offerUnfinished(); chat.sent.clear(); quiet = -1 }
                    6 -> rig.runner.reply(Reply.HandedBack(random.nextBoolean()))
                    7 -> rig.runner.reply(Reply.Say(listOf("接着做", "算了", "继续").random(random)))
                    else -> s.question?.let { rig.runner.reply(Reply.Approve(it.id, random.nextInt(4) > 0)) }
                }
                assertTrue(chat.sent.size <= 1, "sent twice, $at")
            }
            advanceUntilIdle()
            assertTrue(rig.state.phase == Phase.Idle || rig.state.phase == Phase.Finished, "seed $seed hangs: ${rig.state}")
        }
    }

    private val shortcut = Shortcut(id = "s", name = "返回", sentence = "返回", routes = listOf(Route(Platform.Android, "sms", steps = listOf(RouteStep(PageMark("sms"), Move.Back)), lastGoodMs = 1)))
}
