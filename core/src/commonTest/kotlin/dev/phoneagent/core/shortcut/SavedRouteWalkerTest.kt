package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Touch
import dev.phoneagent.core.contract.Walk
import dev.phoneagent.core.fake.FakePage
import dev.phoneagent.core.fake.FakePhone
import dev.phoneagent.core.fake.row
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SavedRouteWalkerTest {
    private val said = "给李娜发短信说我到楼下了"
    private val wang = mapOf("谁" to "王强", "内容" to "晚点到")

    private suspend fun SmsPhone.recorded(): Route =
        SmsPhone.draft(sendAsAModelWould(said, "李娜", "我到楼下了"))!!.shortcut.routes.single().also { goHome(); sent.clear(); gate.questions.clear(); phone.moves.clear() }

    @Test
    fun aRouteRecordedWithLiNaWorksForWangQiang() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        val walk = p.walk(route, wang)
        assertIs<Walk.Finished>(walk)
        assertEquals(listOf("王强，139 0000 1111" to "晚点到"), p.sent)
        assertEquals(6, walk.task.log.size)
        assertTrue(walk.task.log.all { it.sure && it.worked && it.trace != null })
        assertEquals("晚点到", walk.task.submitted.single().fields.getValue("短信"))
        assertEquals(emptyMap(), walk.task.typed)
    }

    @Test
    fun aSendIsAQuestionOnEveryRunAndNoMeansNo() = runTest {
        var yes = true
        val p = SmsPhone { yes }
        val route = p.recorded()
        repeat(3) { p.goHome(); assertIs<Walk.Finished>(p.walk(route, wang)) }
        assertEquals(3, p.gate.questions.size)
        assertEquals(3, p.sent.size)
        yes = false
        p.goHome()
        val walk = p.walk(route, wang)
        assertIs<Walk.Ended>(walk)
        assertIs<Ending.NotDone>(walk.ending)
        assertEquals(3, p.sent.size)
        assertFalse(walk.task.log.last().worked)
    }

    @Test
    fun twoPeopleWithOneNameMakeItLostNotWrong() = runTest {
        val p = SmsPhone(listOf("李娜，138 0013 8000", "王伟，139 0000 1111", "王伟，136 5555 6666"))
        val route = p.recorded()
        val walk = p.walk(route, mapOf("谁" to "王伟", "内容" to "晚点到"))
        assertIs<Walk.Lost>(walk)
        assertEquals(3, walk.atStep)
        assertContains(walk.why, "王伟")
        assertEquals(emptyList(), p.sent)
        assertEquals(emptyList(), p.gate.questions)
        // What is done is logged, so the model goes on from the list and doesn't start again.
        assertEquals(listOf("打开「信息」", "点「开始聊天」", "在「收件人」里输入「王伟」"), walk.task.log.map { it.did })
        assertEquals(mapOf("收件人" to "王伟"), walk.task.typed)
    }

    @Test
    fun aLongerNameIsAnotherPerson() = runTest {
        val p = SmsPhone(listOf("李娜，138 0013 8000", "王伟强，139 0000 1111"))
        val walk = p.walk(p.recorded(), mapOf("谁" to "王伟", "内容" to "晚点到"))
        assertIs<Walk.Lost>(walk)
        assertEquals(3, walk.atStep)
        assertEquals(emptyList(), p.sent)
    }

    @Test
    fun aSendThatMayHaveLandedIsNeverRepeated() = runTest {
        for (touch in listOf(Touch.Unsure, Touch.Sent)) {
            val p = SmsPhone()
            val route = p.recorded()
            p.sendIsDead = true
            // The first five moves work, then the send is doubtful.
            repeat(5) { p.phone.nextTouches += Touch.Sent }
            p.phone.nextTouches += touch
            val walk = p.walk(route, wang)
            assertIs<Walk.Lost>(walk)
            assertEquals(5, walk.atStep)
            assertEquals(1, p.phone.moves.count { it is Move.Tap && it.target == "发送" }, "$touch")
            assertFalse(walk.task.log.last().sure)
            assertEquals(1, p.gate.questions.size)
        }
    }

    @Test
    fun aMissTouchedNothingSoItMayTryAgain() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        p.phone.nextTouches += listOf(Touch.Sent, Touch.Missed, Touch.Missed)
        assertIs<Walk.Finished>(p.walk(route, wang))
        assertEquals(1, p.sent.size)

        p.goHome()
        p.phone.nextTouches += listOf(Touch.Sent, Touch.Missed, Touch.Missed, Touch.Missed)
        val walk = p.walk(route, wang)
        assertIs<Walk.Lost>(walk)
        assertEquals(1, walk.atStep)
        assertEquals(1, walk.task.log.size)
    }

    @Test
    fun aChangedPageIsLostAtTheExactStepWithACompleteLog() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        p.sendLabel = "寄出"
        val walk = p.walk(route, wang)
        assertIs<Walk.Lost>(walk)
        assertEquals(5, walk.atStep)
        assertContains(walk.why, "发送")
        assertEquals(5, walk.task.log.size)
        assertEquals(listOf(1, 2, 3, 4, 5), walk.task.log.map { it.step })
        assertEquals(mapOf("短信" to "晚点到"), walk.task.typed)
        assertEquals(emptyList(), p.sent)
    }

    @Test
    fun aTextTheKeyboardChangedIsNotSent() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        p.correct = { "$it  " }
        assertIs<Walk.Finished>(p.walk(route, wang))
        p.goHome(); p.sent.clear()
        p.correct = { "玩点到" }
        val walk = p.walk(route, wang)
        assertIs<Walk.Lost>(walk)
        assertEquals(4, walk.atStep)
        assertContains(walk.why, "玩点到")
        assertEquals(emptyList(), p.sent)
    }

    @Test
    fun everyStepIsWrittenDownBeforeThePhoneIsTouched() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        val seen = mutableListOf<Triple<Int, Boolean, Int>>()
        p.walk(route, wang) { task, _ -> seen += Triple(task.log.size, task.log.last().sure, p.sent.size) }
        // The send is on record as unsure while nothing has been sent, and as done afterwards.
        assertEquals(Triple(6, false, 0), seen.first { it.first == 6 })
        assertEquals(Triple(6, true, 1), seen.last())
    }

    @Test
    fun aSlowPageIsWaitedFor() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        p.slow = 5
        assertIs<Walk.Finished>(p.walk(route, wang))
        assertEquals(1, p.sent.size)
        // A page that never comes is not waited for forever.
        p.goHome()
        p.slow = 500
        val walk = p.walk(route, wang)
        assertIs<Walk.Lost>(walk)
        assertEquals(1, walk.atStep)
        assertEquals(1, p.sent.size)
    }

    @Test
    fun aHarmlessPopUpIsClosedAndAnotherOneIsNot() = runTest {
        val clock = ClockPhone()
        var closing: (Screen) -> Move? = { s -> s.elements.firstOrNull { it.text == "知道了" }?.let { Move.Tap(it.number, target = it.text) } }
        val walker = SavedRouteWalker(clock.reader, { closing(it) })
        clock.popUp = "知道了"
        val walk = walker.walk(clock.route, clock.task(), clock.gate) { _, _ -> }
        assertIs<Walk.Finished>(walk)
        assertEquals(1, walk.task.log.count { it.did == "关掉弹窗" })

        clock.reset()
        clock.popUp = "确定删除所有闹钟"
        val lost = walker.walk(clock.route, clock.task(), clock.gate) { _, _ -> }
        assertIs<Walk.Lost>(lost)
        assertEquals("确定删除所有闹钟", clock.popUp)
    }

    @Test
    fun aSwitchThatIsAlreadyOnIsNotTurnedOff() = runTest {
        val clock = ClockPhone()
        val first = SavedRouteWalker(clock.reader).walk(clock.route, clock.task(), clock.gate) { _, _ -> }
        assertIs<Walk.Finished>(first)
        assertTrue(clock.on)
        clock.reset(on = true)
        val second = SavedRouteWalker(clock.reader).walk(clock.route, clock.task(), clock.gate) { _, _ -> }
        assertIs<Walk.Finished>(second)
        assertTrue(clock.on)
        assertEquals(0, clock.phone.moves.count { it is Move.Tap && it.target == "闹钟" })
        assertContains(second.task.log.last().result, "已经是开的")

        // A route that doesn't say on or off is not guessed at.
        clock.reset()
        val blind = clock.route.copy(steps = clock.route.steps.map { if (it.move is Move.Tap) it.copy(move = Move.Tap()) else it })
        assertIs<Walk.Lost>(SavedRouteWalker(clock.reader).walk(blind, clock.task(), clock.gate) { _, _ -> })
        assertFalse(clock.on)
    }

    @Test
    fun aRowFurtherDownIsLookedForAndANamesakeBelowIsFound() = runTest {
        val names = listOf("安琪", "白露", "陈晨", "丁一", "王强", "王伟", "吴一", "徐来", "杨柳", "王伟", "周到", "郑重")
        suspend fun call(who: String): Pair<Walk, ListPhone> {
            val p = ListPhone(names)
            return SavedRouteWalker(p.reader).walk(p.route, TaskRecord("w", "", Lang.Zh, 0, blanks = mapOf("谁" to who)), p.gate) { _, _ -> } to p
        }
        val (found, a) = call("徐来")
        assertIs<Walk.Finished>(found)
        assertEquals("徐来", a.opened)
        // One 王伟 is on the first page that shows him, the other far below.
        val (twins, b) = call("王伟")
        assertIs<Walk.Lost>(twins)
        assertEquals(1, twins.atStep)
        assertEquals("", b.opened)
        val (nobody, c) = call("孙悟空")
        assertIs<Walk.Lost>(nobody)
        assertEquals("", c.opened)
        // Looking for a namesake ends where it began: the right row is opened.
        val (single, d) = call("安琪")
        assertIs<Walk.Finished>(single)
        assertEquals("安琪", d.opened)
    }

    @Test
    fun aTaskThatHasBegunIsNotStartedAgain() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        val half = (p.walk(route, mapOf("谁" to "孙悟空", "内容" to "x")) as Walk.Lost).task
        val moves = p.phone.moves.size
        val again = p.walker.walk(route, half, p.gate) { _, _ -> }
        assertIs<Walk.Lost>(again)
        assertEquals(0, again.atStep)
        assertEquals(half, again.task)
        assertEquals(moves, p.phone.moves.size)
    }

    @Test
    fun aMissingBlankStopsItBeforeTheFirstTouch() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        val walk = p.walk(route, mapOf("谁" to "王强"))
        assertIs<Walk.Lost>(walk)
        assertEquals(0, walk.atStep)
        assertContains(walk.why, "内容")
        assertEquals(emptyList(), p.phone.moves)
    }

    @Test
    fun stopAndHandingOverEndIt() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        p.gate.answers["发送"] = { Passage.Interrupted }
        val stopped = p.walk(route, wang)
        assertIs<Walk.Ended>(stopped)
        assertIs<Ending.Stopped>(stopped.ending)
        p.goHome()
        p.gate.answers["发送"] = { Passage.HandedBack(finished = false) }
        assertIs<Walk.Ended>(p.walk(route, wang))
        p.goHome()
        var asked = 0
        p.gate.answers["发送"] = { asked++; Passage.Refused("不能动这个") }
        val refused = p.walk(route, wang)
        assertIs<Walk.Lost>(refused)
        assertEquals("不能动这个", refused.why)
        assertEquals(2, asked)
        assertFalse(refused.task.log.last().worked)
        assertEquals(emptyList(), p.sent)
        // The gate said no once because the page had moved: nothing was touched, so the second try counts.
        p.goHome()
        var first = true
        p.gate.answers["发送"] = { if (first) { first = false; Passage.Refused("屏幕已经变了") } else null }
        assertIs<Walk.Finished>(p.walk(route, wang))
        assertEquals(1, p.sent.size)
    }

    @Test
    fun theEndMustLookLikeLastTime() = runTest {
        val clock = ClockPhone()
        val other = clock.route.copy(steps = clock.route.steps.dropLast(1) + clock.route.steps.last().copy(then = PageMark("clock", "闹钟已保存")))
        val walk = SavedRouteWalker(clock.reader).walk(other, clock.task(), clock.gate) { _, _ -> }
        assertIs<Walk.Lost>(walk)
        assertEquals(2, walk.atStep)
        // All of it happened and is on record.
        assertEquals(2, walk.task.log.size)
        // An error message over the right page is not the right page.
        clock.reset()
        clock.errorAfterSwitch = true
        val error = SavedRouteWalker(clock.reader).walk(clock.route, clock.task(), clock.gate) { _, _ -> }
        assertIs<Walk.Lost>(error)
        assertEquals(2, error.atStep)
    }

    @Test
    fun aSliderIsDraggedUntilItSaysTheRightNumber() = runTest {
        var value = 40
        // The knob travels less than the width of the slider, and it moves in steps of five.
        var travel = 0.8
        lateinit var phone: FakePhone
        phone = FakePhone(FakePage("settings", "设置", "声音", {
            listOf(row(1, "媒体音量", NodeKind.Slider).copy(state = if (value < 0) "" else "$value%"), row(2, "铃声音量", NodeKind.Slider).copy(state = "10%"))
        }) { m, _ ->
            if (m is Move.Drag) {
                val share = ((m.to.x - 0.05) / 0.9 - (1 - travel) / 2) / travel
                value = ((share * 20).toInt() * 5).coerceIn(0, 100)
            }
        })
        val gate = TestGate(phone)
        val walker = SavedRouteWalker(TestReader { TestState() })
        suspend fun walk(percent: Int) = walker.walk(
            Route(Platform.Android, "settings", steps = listOf(RouteStep(page("settings", "声音"), Sliders.move(percent), Selector(Role.Slider, "媒体音量"), page("settings", "声音")))),
            TaskRecord("w", "", Lang.Zh, 0), gate,
        ) { _, _ -> }
        for (percent in listOf(100, 0, 50, 75)) {
            assertIs<Walk.Finished>(walk(percent), "$percent")
            assertTrue(value in percent - 2..percent + 2, "$value instead of $percent")
        }
        // Already there: nothing is touched, and the log can still be made into a route.
        val moves = phone.moves.size
        val same = walk(75)
        assertEquals(moves, phone.moves.size)
        assertEquals("媒体音量" to 75, Sliders.wanted(same.task.log.single()))
        // The value disappears after the first drag: that drag is on record.
        value = 50
        val hides = walker.walk(
            Route(Platform.Android, "settings", steps = listOf(RouteStep(page("settings", "声音"), Sliders.move(0), Selector(Role.Slider, "媒体音量")))),
            TaskRecord("w", "", Lang.Zh, 0), gate.also { g -> val at = g.looks + 2; g.onLook = { n -> if (n == at) value = -1 } },
        ) { _, _ -> }
        assertIs<Walk.Lost>(hides)
        assertFalse(hides.task.log.single().sure)
        gate.onLook = {}
        // A slider that doesn't move, and one that doesn't say where it is.
        travel = 1000.0
        value = 50
        assertIs<Walk.Lost>(walk(100))
        value = -1
        assertIs<Walk.Lost>(walk(100))
    }

    @Test
    fun aPageThatIsOnlyFilledInIsNotDone() = runTest {
        val home = FakePage("com.launcher", "桌面", "桌面", { emptyList() }) { _, _ -> }
        val reader = TestReader { TestState() }
        suspend fun walk(move: Move): Walk {
            lateinit var phone: FakePhone
            phone = FakePhone(FakePage(home.app, home.appName, home.title, home.nodes) { _, _ -> phone.show(FakePage("clock", "时钟", "计时器", { listOf(row(1, "开始", NodeKind.Button)) })) })
            return SavedRouteWalker(reader).walk(Route(Platform.Android, "", steps = listOf(RouteStep(PageMark(""), move))), TaskRecord("w", "", Lang.Zh, 0), TestGate(phone)) { _, _ -> }
        }
        assertIs<Walk.Finished>(walk(Move.OpenPage("设置/省电")))
        val filled = walk(Move.OpenPage("时钟/计时器", mapOf("seconds" to "300")))
        assertIs<Walk.Lost>(filled)
        assertEquals(1, filled.atStep)
    }

    @Test
    fun goingBackIsLeftOutWhenThePageIsThereAlready() = runTest {
        val clock = ClockPhone()
        fun with(page: String) = clock.route.copy(steps = listOf(clock.route.steps[0], RouteStep(PageMark("clock", page), Move.Back), clock.route.steps[1]))
        assertIs<Walk.Finished>(SavedRouteWalker(clock.reader).walk(with("计时器"), clock.task(), clock.gate) { _, _ -> })
        assertEquals(0, clock.phone.moves.count { it == Move.Back })
        assertTrue(clock.on)
        // Both pages have the same title: it can't know, so it doesn't skip.
        clock.reset()
        SavedRouteWalker(clock.reader).walk(with("闹钟"), clock.task(), clock.gate) { _, _ -> }
        assertEquals(1, clock.phone.moves.count { it == Move.Back })
    }

    @Test
    fun aDamagedStepIsLostAndDoesNotCrash() = runTest {
        val clock = ClockPhone()
        val broken = clock.route.copy(steps = listOf(clock.route.steps[0], clock.route.steps[1].copy(selector = null)))
        val walk = SavedRouteWalker(clock.reader).walk(broken, clock.task(), clock.gate) { _, _ -> }
        assertIs<Walk.Lost>(walk)
        assertEquals(1, walk.atStep)
        assertIs<Walk.Lost>(SavedRouteWalker(clock.reader).walk(broken.copy(steps = emptyList()), clock.task(), clock.gate) { _, _ -> })
    }

    @Test
    fun aRouteCanLeadToTheModelsPart() = runTest {
        val clock = ClockPhone()
        val route = clock.route.copy(steps = clock.route.steps.take(1) + RouteStep(PageMark(""), Move.ReadList))
        val walk = SavedRouteWalker(clock.reader).walk(route, clock.task(), clock.gate) { _, _ -> }
        assertIs<Walk.Lost>(walk)
        assertEquals(1, walk.atStep)
        assertEquals(listOf<Move>(Move.OpenApp("时钟")), clock.phone.moves)
    }
}

/** One switch that says 闹钟, and maybe a pop-up in front of it. */
private class ClockPhone {
    var on = false
    var popUp: String? = null
    var errorAfterSwitch = false
    private val state = TestState()
    private val home: FakePage = FakePage("com.launcher", "桌面", "桌面", { emptyList() }) { m, _ -> if (m is Move.OpenApp) phone.show(clock) }
    private val clock: FakePage = FakePage("clock", "时钟", "闹钟", {
        popUp?.let { listOf(row(1, it, NodeKind.Button)) } ?: listOf(row(1, "闹钟", NodeKind.Toggle, checked = on))
    }) { m, _ -> if (m is Move.Tap) { if (popUp != null) popUp = null else { on = !on; state.dialogOpen = errorAfterSwitch } } }
    val phone: FakePhone = FakePhone(home)
    val gate = TestGate(phone)
    val reader = TestReader { state }
    val route = Route(Platform.Android, "clock", steps = listOf(
        RouteStep(PageMark(""), Move.OpenApp("时钟")),
        RouteStep(PageMark("clock", "闹钟"), Move.Tap(target = "on"), switch("闹钟"), PageMark("clock", "闹钟")),
    ))

    fun task() = TaskRecord("w", "", Lang.Zh, 0)
    fun reset(on: Boolean = false) { this.on = on; popUp = null; errorAfterSwitch = false; state.dialogOpen = false; phone.moves.clear(); phone.show(home) }
}

/** A list of names, four rows to a page. */
private class ListPhone(private val names: List<String>) {
    var opened = ""
    private var top = 0
    private val state = TestState(moreBelow = true)
    private val list: FakePage = FakePage("phone", "电话", "联系人", { names.drop(top).take(4).mapIndexed { i, n -> row(i + 1, n) } }) { m, node ->
        if (m is Move.Scroll) top = (top + if (m.direction == dev.phoneagent.core.contract.Direction.Up) -3 else 3).coerceIn(0, names.size - 4)
        if (m is Move.Tap) { opened = node!!.text; phone.show(FakePage("phone", "电话", opened, { emptyList() })) }
        state.moreBelow = top < names.size - 4 && opened.isEmpty()
    }
    val phone: FakePhone = FakePhone(FakePage("com.launcher", "桌面", "桌面", { emptyList() }) { m, _ -> if (m is Move.OpenApp) phone.show(list) })
    val gate = TestGate(phone)
    val reader = TestReader { state }
    val route = Route(Platform.Android, "phone", steps = listOf(
        RouteStep(PageMark(""), Move.OpenApp("电话")),
        RouteStep(PageMark("phone", "联系人"), Move.Tap(), item("{谁}"), PageMark("phone", "{谁}")),
    ))
}
