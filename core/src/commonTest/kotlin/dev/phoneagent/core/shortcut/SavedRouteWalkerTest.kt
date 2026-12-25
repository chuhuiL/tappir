package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.RawNode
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
        assertFalse(Move.Back in p.phone.moves)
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

    /** Many lists scroll by whole pages. The last row of one page and the first of the next look like one row. */
    @Test
    fun aNamesakeOnTheNextPageIsNotTakenForTheSameRow() = runTest {
        val p = PagedPhone(listOf(row(1, "安琪"), row(2, "陈晨"), row(3, "王伟")), listOf(row(4, "王伟"), row(5, "徐来"), row(6, "周到")))
        assertIs<Walk.Lost>(p.call("王伟"))
        assertEquals("", p.opened)
        // A row that is cut in half at the edge comes again. The number proves that it is the same one.
        val q = PagedPhone(listOf(row(1, "安琪"), row(3, "王伟，139 0000 1111")), listOf(row(4, "王伟，139 0000 1111"), row(5, "徐来")))
        assertIs<Walk.Finished>(q.call("王伟"))
        assertEquals("王伟，139 0000 1111", q.opened)
    }

    @Test
    fun aNamesakeThatIsNoRowCountsToo() = runTest {
        val p = PagedPhone(listOf(row(1, "王伟", NodeKind.Button), row(2, "陈晨"), row(3, "王伟")))
        assertIs<Walk.Lost>(p.call("王伟"))
        assertEquals("", p.opened)
        // The photo inside a row says the name as well. That is one person.
        val photo = row(4, "王伟", NodeKind.Image).copy(box = row(3, "").box.copy(right = 0.2), tappable = true)
        val q = PagedPhone(listOf(row(2, "陈晨"), row(3, "王伟"), photo))
        assertIs<Walk.Finished>(q.call("王伟"))
        assertEquals("王伟", q.opened)
    }

    @Test
    fun annaIsNotHerMom() = runTest {
        for (other in listOf("Anna's mom", "Anna’s office", "Anna-Lena", "Annabel")) {
            val p = PagedPhone(listOf(row(1, "Bob"), row(2, other)))
            assertIs<Walk.Lost>(p.call("Anna"), other)
            assertEquals("", p.opened)
        }
        for (same in listOf("Anna", "Anna Smith", "Anna, 555 0100", "anna (work)")) assertIs<Walk.Finished>(PagedPhone(listOf(row(1, "Bob"), row(2, same))).call("Anna"), same)
    }

    /** The second 删除 was the alarm at 8 on that day. Today there is one more in front of it. */
    @Test
    fun aPlaceInAListIsNoProof() = runTest {
        suspend fun delete(saved: Selector, vararg rows: RawNode): Pair<Walk, List<Int>> {
            val gone = mutableListOf<Int>()
            lateinit var phone: FakePhone
            val list = FakePage("clock", "时钟", "闹钟", { rows.toList() }) { m, n -> if (m is Move.Tap || m is Move.Type) gone += n!!.ref }
            phone = FakePhone(FakePage("com.launcher", "桌面", "桌面", { emptyList() }) { m, _ -> if (m is Move.OpenApp) phone.show(list) })
            val move = if (saved.role == Role.Input) Move.Type(text = "30") else Move.Tap()
            val route = Route(Platform.Android, "clock", steps = listOf(RouteStep(PageMark(""), Move.OpenApp("时钟")), RouteStep(PageMark("clock", "闹钟"), move, saved, PageMark("clock", "闹钟"))))
            return SavedRouteWalker(TestReader { TestState() }).walk(route, TaskRecord("w", "", Lang.Zh, 0), TestGate(phone)) { _, _ -> } to gone
        }
        val (walk, gone) = delete(Selector(Role.Button, "删除", nth = 1), row(1, "删除", NodeKind.Button), row(2, "删除", NodeKind.Button), row(3, "删除", NodeKind.Button))
        assertIs<Walk.Lost>(walk)
        assertContains(walk.why, "3")
        assertEquals(emptyList(), gone)
        assertEquals(listOf(1), delete(Selector(Role.Button, "删除"), row(1, "删除", NodeKind.Button)).second)
        // The fields of a form keep their order.
        assertEquals(listOf(2), delete(Selector(Role.Input, "时间", nth = 1), row(1, "", NodeKind.Input, hint = "时间"), row(2, "", NodeKind.Input, hint = "时间")).second)
    }

    /** Phones bring an app back on the page where it was left, and that is the last page of the route. */
    @Test
    fun theSecondRunWorksAlthoughTheAppWasLeftInTheChat() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        p.resumes = true
        for ((i, who) in listOf("王强", "李娜", "李娜", "张建国").withIndex()) {
            p.goHome()
            val walk = p.walk(route, mapOf("谁" to who, "内容" to "到了$i"))
            assertIs<Walk.Finished>(walk, "run $i: ${(walk as? Walk.Lost)?.why}")
            assertEquals(i + 1, p.sent.size)
            assertTrue(p.sent.last().first.startsWith(who))
            // The way out is no part of the route.
            assertFalse(walk.task.log.any { it.move == Move.Back && it.worked })
        }
    }

    @Test
    fun aHalfWrittenTextIsNotLeftBehind() = runTest {
        val p = SmsPhone()
        val route = p.recorded()
        p.resumes = true
        p.walk(route, wang)
        p.draft = "还没写完的话"
        p.goHome(); p.phone.moves.clear()
        assertIs<Walk.Lost>(p.walk(route, wang))
        assertEquals(listOf<Move>(Move.OpenApp("信息")), p.phone.moves)
    }

    /** 7:30 is typed as 7 and 30. In the afternoon the page opens with PM chosen. */
    @Test
    fun aClockWithTwoHalvesIsNotSetToTheWrongOne() = runTest {
        suspend fun set(time: String, pmFirst: Boolean, hour: String = "{time:h}", tap: String? = null): Pair<Walk, String> {
            val c = HalfDayClock(pmFirst)
            val on = PageMark("clock", "New alarm")
            val steps = listOf(RouteStep(PageMark(""), Move.OpenApp("Clock")), RouteStep(on, Move.Type(text = hour), input("Hour")), RouteStep(on, Move.Type(text = "00"), input("Minute"))) +
                listOfNotNull(tap?.let { RouteStep(on, Move.Tap(), Selector(Role.Radio, it)) }) + RouteStep(on, Move.Tap(), button("Save"), PageMark("clock", "Alarms"))
            return SavedRouteWalker(TestReader { TestState() }).walk(Route(Platform.Android, "clock", steps = steps), TaskRecord("w", "", Lang.En, 0, blanks = mapOf("time" to time)), TestGate(c.phone)) { _, _ -> } to c.saved
        }
        assertEquals("7:00 AM", set("7:00", pmFirst = false).second)
        val (walk, saved) = set("7:00", pmFirst = true)
        assertIs<Walk.Lost>(walk)
        assertEquals(1, walk.atStep)
        assertEquals("", saved)
        assertEquals("7:00 AM", set("7:00", pmFirst = true, tap = "AM").second)
        assertEquals("", set("19:00", pmFirst = true).second)
        assertEquals("", set("12:00", pmFirst = false).second)
        assertEquals("", set("12:00", pmFirst = true, tap = "AM").second)
        // "8 in the evening": the evening stands in the sentence, so it has to be tapped.
        assertEquals("8:00 PM", set("8", pmFirst = false, hour = "{time:n}", tap = "PM").second)
        assertEquals("", set("8", pmFirst = true, hour = "{time:n}").second)
    }

    /** Without this check the alarm would be saved for one day only, and the log would say that 每天 was chosen. */
    @Test
    fun aTapThatDidNothingStopsTheWalkOnTheSamePage() = runTest {
        for (touch in listOf(Touch.Sent, Touch.Unsure)) {
            var saved = 0
            lateinit var phone: FakePhone
            val form = FakePage("alarm", "闹钟", "新闹钟", { listOf(row(1, "每天", NodeKind.Button), row(2, "完成", NodeKind.Button)) }) { _, n -> if (n?.text == "完成") saved++ }
            phone = FakePhone(FakePage("com.launcher", "桌面", "桌面", { emptyList() }) { m, _ -> if (m is Move.OpenApp) phone.show(form) })
            phone.nextTouches += listOf(Touch.Sent, touch)
            val on = PageMark("alarm", "新闹钟")
            val route = Route(Platform.Android, "alarm", steps = listOf(RouteStep(PageMark(""), Move.OpenApp("闹钟")), RouteStep(on, Move.Tap(), button("每天")), RouteStep(on, Move.Tap(), button("完成"), on)))
            val walk = SavedRouteWalker(TestReader { TestState() }).walk(route, TaskRecord("w", "", Lang.Zh, 0), TestGate(phone)) { _, _ -> }
            assertIs<Walk.Lost>(walk)
            assertEquals(1, walk.atStep)
            assertEquals(0, saved)
            assertFalse(walk.task.log.last().sure)
            assertEquals(2, phone.moves.size)
        }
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

/** A list that scrolls by whole pages, without a row in common. */
private class PagedPhone(private vararg val pages: List<RawNode>) {
    var opened = ""
    private var at = 0
    private val state = TestState(moreBelow = pages.size > 1)
    private val list: FakePage = FakePage("phone", "电话", "联系人", { pages[at] }) { m, node ->
        if (m is Move.Scroll) at = (at + if (m.direction == dev.phoneagent.core.contract.Direction.Up) -1 else 1).coerceIn(0, pages.lastIndex)
        if (m is Move.Tap) { opened = node!!.text; phone.show(FakePage("phone", "电话", "通话", { emptyList() })) }
        state.moreBelow = at < pages.lastIndex && opened.isEmpty()
    }
    private val phone: FakePhone = FakePhone(FakePage("com.launcher", "桌面", "桌面", { emptyList() }) { m, _ -> if (m is Move.OpenApp) phone.show(list) })

    suspend fun call(who: String) = SavedRouteWalker(TestReader { state }).walk(
        Route(Platform.Android, "phone", steps = listOf(
            RouteStep(PageMark(""), Move.OpenApp("电话")),
            RouteStep(PageMark("phone", "联系人"), Move.Tap(), item("{谁}"), PageMark("phone", "通话")),
        )),
        TaskRecord("w", "", Lang.Zh, 0, blanks = mapOf("谁" to who)), TestGate(phone),
    ) { _, _ -> }
}

/** Two fields and AM or PM, as on every phone that doesn't count to 24. */
private class HalfDayClock(private var pm: Boolean) {
    var saved = ""
    private var hour = ""
    private var minute = ""
    private val alarms = FakePage("clock", "Clock", "Alarms", { listOf(row(1, saved, NodeKind.Text)) })
    private val form: FakePage = FakePage("clock", "Clock", "New alarm", {
        listOf(row(1, hour, NodeKind.Input, hint = "Hour"), row(2, minute, NodeKind.Input, hint = "Minute"),
            row(3, "AM", NodeKind.Radio, checked = !pm), row(4, "PM", NodeKind.Radio, checked = pm), row(5, "Save", NodeKind.Button))
    }) { m, node ->
        if (m is Move.Type) { if (node!!.hint == "Hour") hour = m.text else minute = m.text }
        when (node?.text) { "AM" -> pm = false; "PM" -> pm = true; "Save" -> { saved = "$hour:$minute ${if (pm) "PM" else "AM"}"; phone.show(alarms) } }
    }
    val phone: FakePhone = FakePhone(FakePage("com.launcher", "Home", "Home", { emptyList() }) { m, _ -> if (m is Move.OpenApp) phone.show(form) })
}
