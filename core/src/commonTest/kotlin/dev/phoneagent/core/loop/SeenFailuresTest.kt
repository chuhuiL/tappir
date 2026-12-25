package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.*
import dev.phoneagent.core.fake.FakePage
import dev.phoneagent.core.fake.row
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every test here is something a 4B model really did in our own trials on a mock phone. */
class SeenFailuresTest {
    @Test
    fun writesAWholeSentenceAsTheAppName() = runTest {
        val rig = Rig(this, page("桌面", app = "home", appName = "桌面", nodes = arrayOf(row(1, "时钟"))))
        rig.run(ScriptedBrain(true, say(Move.OpenApp("打开时钟应用")), say(Move.Done("好了"))))
        assertEquals(listOf<Move>(Move.OpenApp("时钟")), rig.phone.moves)
    }

    @Test
    fun keepsAskingForAnAppThatIsNotThere() = runTest {
        val rig = Rig(this, page("桌面", row(1, "时钟"), app = "home", appName = "桌面"))
        val brain = ScriptedBrain(false, say(Move.OpenApp("闹钟大师")))
        val end = rig.run(brain)
        assertIs<Ending.NotDone>(end?.ending)
        assertTrue(brain.inputs[1].notice!!.contains("闹钟大师"))
        assertTrue(brain.inputs.size < 10, "ended after ${brain.inputs.size} calls")
        assertTrue(rig.phone.moves.isEmpty())
    }

    @Test
    fun sendsTheSameMessageAgainAndAgain() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        val write = type("短信内容", "我晚十分钟到")
        val brain = ScriptedBrain(true, write, tap("发送"), write, tap("发送"), write, tap("发送"), write)
        val end = rig.run(brain, "给妈妈发短信说我晚十分钟到")
        assertEquals(listOf("我晚十分钟到"), chat.sent)
        assertEquals(mapOf("短信内容" to "我晚十分钟到"), brain.inputs[2].task.submitted.single().fields)
        assertTrue(brain.inputs[2].task.log.last().result.startsWith("已提交"))
        // Refused every time, not only the first.
        assertTrue(brain.inputs.drop(3).all { "第 2 步" in it.notice.orEmpty() })
        assertEquals(1, rig.owner.approved.size)
        assertTrue((end?.ending as Ending.NotDone).partly)
    }

    @Test
    fun aSmallBrainThatWouldSendItAgainIsNotEvenOfferedTheField() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        // Writes and sends for as long as it can, and says done only when nothing else is left.
        val brain = ScriptedBrain(false, { input ->
            val field = input.number("短信内容")
            val send = input.number("发送")
            StepAnswer(moves = listOf(if (chat.draft.isEmpty() && field != null) Move.Type(field, "我晚十分钟到") else if (chat.draft.isNotEmpty() && send != null) Move.Tap(send) else Move.Done("发好了。")))
        })
        val end = rig.run(brain, "给妈妈发短信说我晚十分钟到")
        assertEquals(listOf("我晚十分钟到"), chat.sent)
        assertEquals(Ending.Done("发好了。"), end?.ending)
        assertEquals(4, brain.inputs.size)
    }

    @Test
    fun savesAContactThreeTimesBecauseTheListDoesNotShowIt() = runTest {
        val saved = mutableListOf<String>()
        var name = ""
        lateinit var rig: Rig
        lateinit var form: FakePage
        val list = page("列表", row(1, "阿强"), button(9, "新建"), app = "contacts", appName = "通讯录") { _, n -> if (n?.text == "新建") rig.phone.show(form) }
        form = FakePage("contacts", "通讯录", "新建联系人", { listOf(row(1, name, NodeKind.Input, hint = "姓名"), button(2, "保存")) }) { m, n ->
            if (m is Move.Type) name = m.text
            if (n?.text == "保存") { if (name.isNotEmpty()) saved += name; name = ""; rig.phone.show(list) }
        }
        rig = Rig(this, list)
        val round = arrayOf(tap("新建"), type("姓名", "赵敏"), tap("保存"))
        rig.run(ScriptedBrain(true, *round, *round, *round), "把赵敏加到通讯录")
        assertEquals(listOf("赵敏"), saved)
    }

    @Test
    fun aSecondEmptyOrPartialCopyIsAlsoACopy() {
        val task = TaskRecord("t", "把赵敏加到通讯录", Lang.Zh, 0, submitted = listOf(Submitted(3, "contacts", mapOf("姓名" to "赵敏", "电话" to "13900001111"))))
        assertEquals(3, Repeats.beforeSubmit(task, "contacts", "新建联系人", listOf("赵敏"))?.step)
        assertNull(Repeats.beforeSubmit(task, "contacts", "新建联系人", listOf("李强")))
        assertNull(Repeats.beforeSubmit(task, "calendar", "新建", listOf("赵敏")))
    }

    @Test
    fun inventsAPhoneNumber() = runTest {
        val chat = Chat("新信息")
        val rig = Rig(this, chat.page)
        val brain = ScriptedBrain(false, type("短信内容", "李强的号码是13800138000"))
        rig.owner.answers += "不对"
        rig.run(brain, "把李强的号码发给陈静")
        assertTrue(rig.phone.moves.isEmpty(), "typed an invented number: ${rig.phone.moves}")
        assertTrue("13800138000" in brain.inputs[1].notice!!)
        assertEquals(1, rig.owner.questions.size, "asked more than once: ${rig.owner.questions}")
    }

    @Test
    fun doneIsNotRefusedBecauseAGoalWasNotTicked() = runTest {
        val rig = Rig(this, page("显示", row(1, "深色主题", NodeKind.Toggle, checked = false)))
        rig.phone.show(page("显示", row(1, "深色主题", NodeKind.Toggle, checked = false)) { _, _ -> rig.phone.show(page("显示", row(1, "深色主题", NodeKind.Toggle, checked = true))) })
        val brain = ScriptedBrain(true, { StepAnswer(goals = listOf("深色主题已打开"), moves = listOf(Move.Tap(1))) }, say(Move.Done("深色主题打开了。")))
        val end = rig.run(brain, "打开深色主题")
        assertEquals(Ending.Done("深色主题打开了。"), end?.ending)
        assertFalse(end!!.task.goals.single().proven)
        assertTrue(brain.checks.isEmpty(), "one switch that code saw change needs no check")
    }

    @Test
    fun pressesADeadButtonEveryTime() = runTest {
        val rig = Rig(this, page("显示", button(1, "应用"), button(2, "帮助")))
        // Always the first button it is offered by that name; when it is gone, it goes back.
        val brain = ScriptedBrain(false, { StepAnswer(moves = listOf(it.number("应用")?.let { n -> Move.Tap(n) } ?: Move.Back)) })
        rig.run(brain)
        assertEquals(emptySet(), brain.inputs[1].dead)
        assertEquals(setOf(1), brain.inputs[2].dead)
        assertTrue(brain.inputs[2].notice!!.contains("应用"))
        // Back did nothing either, so it is taken away as well.
        assertFalse(MoveKind.Back in brain.inputs[4].allowed)
    }

    @Test
    fun twoLostTapsDoNotCloseTheOnlyWayForGood() = runTest {
        var taps = 0
        val rig = Rig(this, page("首页", button(1, "进入"), button(2, "帮助")))
        rig.phone.show(page("首页", button(1, "进入"), button(2, "帮助")) { _, n -> if (n?.text == "进入" && ++taps == 3) rig.phone.show(page("里面", row(1, "内容", NodeKind.Text))) })
        // Stubborn: always the same number, whatever it is told.
        val end = rig.run(ScriptedBrain(false, { if ("里面" in it.screen.title) StepAnswer(moves = listOf(Move.Done("到了"))) else StepAnswer(moves = listOf(Move.Tap(1))) }))
        assertEquals(3, taps)
        assertIs<Ending.Done>(end?.ending)
    }

    @Test
    fun theGoalOfASmallBrainIsTheRequestAndNothingElse() = runTest {
        val rig = Rig(this, page("闹钟", row(1, "7:30")))
        val brain = ScriptedBrain(false, { StepAnswer(goals = listOf("闹钟每天重复"), moves = listOf(Move.GiveUp("不会"))) })
        val end = rig.run(brain, "明天早上七点半叫我")
        assertEquals(listOf(Goal(1, "明天早上七点半叫我")), brain.inputs.single().task.goals)
        assertEquals(listOf(Goal(1, "明天早上七点半叫我")), end?.task?.goals)
    }

    @Test
    fun aSmallBrainIsNeverItsOwnJudge() = runTest {
        val chat = Chat()
        val rig = Rig(this, chat.page)
        val brain = ScriptedBrain(false, type("短信内容", "我到了"), tap("发送"), say(Move.Done("发好了。")))
        brain.onCheck = { CheckAnswer(false, "不对") }
        assertEquals(Ending.Done("发好了。"), rig.run(brain, "给妈妈发短信说我到了")?.ending)
        assertTrue(brain.checks.isEmpty())
    }

    @Test
    fun neverScrollsAListThatGoesOn() = runTest {
        val list = LongList(listOf("显示", "声音", "通知", "电池", "存储", "隐私", "位置", "关于手机"), window = 3)
        val rig = Rig(this, list.page)
        list.rig = rig
        val end = rig.run(ScriptedBrain(false, tap("声音"), { StepAnswer(moves = listOf(Move.Done("打开了"))) }), "打开声音设置")
        assertEquals("声音", list.opened)
        assertIs<Ending.Done>(end?.ending)
    }

    @Test
    fun writesToTheFirstOfTwoPeopleWithTheSameName() = runTest {
        val opened = mutableListOf<String>()
        val rig = Rig(this, page("联系人", row(1, "王伟 13900001111"), row(2, "王伟 13900002222"), row(3, "王芳 13900003333")) { _, n -> opened += n!!.text })
        rig.owner.answers += "王伟 13900002222"
        val brain = ScriptedBrain(false, tap("王伟 13900001111"), tap("王伟 13900002222"), say(Move.GiveUp("够了")))
        rig.run(brain, "给王伟发短信说明天见")
        assertEquals(listOf("王伟 13900001111", "王伟 13900002222"), rig.owner.choices.single())
        assertEquals(listOf("王伟 13900002222"), opened)
    }

    @Test
    fun asksTheSameQuestionFifteenTimes() = runTest {
        val rig = Rig(this, page("信息", row(1, "妈妈")))
        rig.owner.answers += listOf("139", "139", "139")
        val brain = ScriptedBrain(false, say(Move.Ask("发送失败，号码是多少？")))
        val end = rig.run(brain)
        assertEquals(1, rig.owner.questions.size)
        assertFalse(MoveKind.Ask in brain.inputs[1].allowed)
        assertIs<Ending.NotDone>(end?.ending)
    }
}

/** Shows [window] rows at a time and scrolls by two. */
class LongList(private val rows: List<String>, private val window: Int, private val bar: String? = null) {
    lateinit var rig: Rig
    var opened: String? = null
    var top = 0
    val page = FakePage("settings", "设置", "全部", {
        val shown = rows.drop(top).take(window)
        listOfNotNull(row(0, "全部设置", NodeKind.Title)) + shown.mapIndexed { i, t -> row(i + 1, t) } + listOfNotNull(bar?.let { row(15, it, NodeKind.Text) }) +
            RawNode(99, kind = NodeKind.List, scrollable = true, state = if (top + window < rows.size) "more" else "", box = Box(0.0, 0.0, 1.0, 1.0))
    }) { move, node ->
        if (move is Move.Scroll) top = if (move.direction == Direction.Down) minOf(top + 2, maxOf(rows.size - window, 0)) else maxOf(top - 2, 0)
        if (move is Move.Tap && node != null) { opened = node.text; rig.phone.show(page(node.text, row(1, "内容", NodeKind.Text), app = "settings", appName = "设置")) }
    }
}
