package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.*
import dev.phoneagent.core.fake.FakeClock
import dev.phoneagent.core.fake.FakeFiles
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PiecesTest {
    private fun sources(vararg heard: String) = Sources().apply { heard.forEach(::heard) }

    @Test
    fun aNumberMayBeWrittenDifferentlyThanWhereItWasSeen() {
        val s = sources("李强 138 0013-8000", "验证 ＡＢ１２３４", "合计 1,234 元", "写给 Kevin@Example.com")
        for (ok in listOf("13800138000", "138-0013-8000", "1234", "kevin@example.com", "ab1234")) assertNull(s.unknownIn(ok, 2026), ok)
        for (bad in listOf("13900139000", "138 0013 8001", "kevin@example.org", "XY98Z7", "13 80 01 38 00 1")) assertNotNull(s.unknownIn(bad, 2026), bad)
    }

    @Test
    fun ordinaryTextNeedsNoSource() {
        for (ok in listOf("明天 14:00 开会，304会议室", "2026-12-28", "2027年1月3日", "买 3 个，每个 25 元", "iPhone17", "7,8,9,10")) assertNull(sources().unknownIn(ok, 2026), ok)
    }

    private fun sent(said: String, first: LogLine) = TaskRecord("t", said, Lang.Zh, 0, log = listOf(first), submitted = listOf(Submitted(first.step, "sms", mapOf("短信内容" to "我晚点到家"))))

    private fun line(title: String) = LogLine(5, Move.Tap(2), "点「发送」", "", "sms", trace = Trace(PageMark("sms", title)))

    @Test
    fun theSameWordsMayGoToASecondPersonTheOwnerNamed() {
        val task = sent("给妈妈和爸爸发短信说我晚点到家", line("信息 · 妈妈"))
        assertNull(Repeats.whileTyping(task, "sms", "信息 · 爸爸", listOf("我晚点到家")))
        assertNotNull(Repeats.whileTyping(task, "sms", "信息 · 妈妈", listOf("我晚点到家")))
        // Same person, another way in.
        assertNotNull(Repeats.whileTyping(task, "sms", "新信息", listOf("妈妈", "我晚点到家")))
    }

    @Test
    fun aSecondPersonNobodyNamedIsARepeat() {
        val task = sent("给妈妈发短信说我晚点到家", line("信息 · 妈妈"))
        assertNotNull(Repeats.whileTyping(task, "sms", "信息 · 老板", listOf("我晚点到家")))
        assertNotNull(Repeats.whileTyping(task, "sms", "发短信", listOf("我晚点到家")))
    }

    @Test
    fun twoEventsInTheSameRoomAreNotTheSameEvent() {
        val task = TaskRecord("t", "加两个会", Lang.Zh, 0, submitted = listOf(Submitted(4, "cal", mapOf("标题" to "周会", "地点" to "304会议室"))))
        assertNull(Repeats.whileTyping(task, "cal", "新建", listOf("304会议室")))
        assertNull(Repeats.beforeSubmit(task, "cal", "新建", listOf("月会", "304会议室")))
        assertNotNull(Repeats.beforeSubmit(task, "cal", "新建", listOf("周会", "304会议室")))
    }

    @Test
    fun theNextButtonOfAPageThatAsksMoreIsNotARepeat() {
        val saved = LogLine(4, Move.Tap(2), "点「保存」", "", "contacts", trace = Trace(PageMark("contacts"), Selector(Role.Button, "保存")))
        val task = TaskRecord("t", "", Lang.Zh, 0, log = listOf(saved), submitted = listOf(Submitted(4, "contacts", mapOf("姓名" to "赵敏"))))
        assertNotNull(Repeats.sameButton(task, "contacts", "保存"))
        assertNull(Repeats.sameButton(task, "contacts", "完成"))
        assertNull(Repeats.sameButton(task.copy(log = listOf(saved, saved.copy(step = 5))), "contacts", "保存"), "it did something else since")
    }

    @Test
    fun appNames() {
        val apps = listOf(AppInfo("a", "日历"), AppInfo("b", "时钟", listOf("Clock")), AppInfo("c", "微信"), AppInfo("d", "微信读书"))
        assertEquals("b", Names.app("clock", apps)?.id)
        assertEquals("c", Names.app("微信", apps)?.id)
        assertEquals("d", Names.app("打开微信读书", apps)?.id)
        assertEquals("a", Names.app(" 日 历 ", apps)?.id)
        assertNull(Names.app("支付宝", apps))
        assertNull(Names.app("", apps))
    }

    private fun element(text: String, role: Role = Role.Button, hint: String = "", id: String = "") = Element(1, 1, role, text, hint, viewId = id, box = Box(0.0, 0.0, 1.0, 1.0), canTap = true)

    @Test
    fun aTargetThatIsSomethingElse() {
        assertTrue(Names.mismatch("发送", element("附件")))
        assertFalse(Names.mismatch("发送按钮", element("发送")))
        assertFalse(Names.mismatch("Send button", element("发送")), "another language says nothing")
        assertFalse(Names.mismatch("Send button", element("Send message")))
        assertTrue(Names.mismatch("Send button", element("Attach")))
        assertFalse(Names.mismatch("返回", element("", id = "com.x:id/nav_up")))
    }

    @Test
    fun equalRowsAreCountedAndBarsAreNot() {
        fun screen(vararg rows: Pair<Double, String>) = Screen(
            RawScreen(0, 0, "a", "a"), "a",
            rows.map { (y, t) -> Element(1, 1, Role.Item, t, box = Box(0.0, y, 1.0, y + 0.1)) }, fingerprint = rows.joinToString(),
        )
        val list = ListRows()
        list.add(screen(0.0 to "闹钟", 0.1 to "7:00", 0.2 to "7:00", 0.3 to "8:00", 0.9 to "底栏"))
        list.add(screen(0.0 to "闹钟", 0.1 to "8:00", 0.2 to "9:00", 0.3 to "9:30", 0.9 to "底栏"))
        list.add(screen(0.0 to "闹钟", 0.1 to "8:00", 0.2 to "9:00", 0.3 to "9:30", 0.9 to "底栏"))
        assertEquals(listOf("闹钟", "7:00", "7:00", "8:00", "9:00", "9:30", "底栏"), list.all)
    }

    @Test
    fun spendingStartsAgainEveryDay() = runTest {
        val clock = FakeClock()
        val files = FakeFiles()
        Spending(files, clock).add(300)
        Spending(files, clock).add(200)
        assertEquals(500, Spending(files, clock).today())
        clock.ms += 24 * 60 * 60_000
        assertEquals(0, Spending(files, clock).today())
        files.files["spending.txt"] = "broken"
        assertEquals(0, Spending(files, clock).today())
    }

    @Test
    fun aRecordSurvivesTheDiskAndAnOldOrBrokenOneIsDropped() = runTest {
        val clock = FakeClock()
        val files = FakeFiles()
        val store = TaskStore(files, clock)
        val task = TaskRecord("a", "说", Lang.Zh, 1, log = listOf(LogLine(1, Move.Back, "返回", "现在是 A", "x", trace = Trace(PageMark("x")))), submitted = listOf(Submitted(1, "x", mapOf("a" to "b"))))
        store.save(task)
        files.files["tasks/zzz.json"] = "{"
        assertEquals(task, TaskStore(files, clock).unfinished()?.task)
        assertEquals(setOf("tasks/a.json"), files.files.keys)
        clock.ms += 25 * 60 * 60_000L
        assertNull(TaskStore(files, clock).unfinished())
        assertTrue(files.files.isEmpty())
    }

    @Test
    fun aLateSaveDoesNotBringATaskBack() = runTest {
        val files = FakeFiles()
        val store = TaskStore(files, FakeClock())
        val task = TaskRecord("a", "说", Lang.Zh, 1)
        store.save(task)
        store.delete("a")
        store.save(task)
        assertTrue(files.files.isEmpty())
    }

    @Test
    fun blanksAreFilledOnce() {
        assertEquals("给{内容}发短信说好", ShortcutRuns.fill("给{谁}发短信说{内容}", mapOf("谁" to "{内容}", "内容" to "好")))
        assertEquals("{没有}", ShortcutRuns.fill("{没有}", emptyMap()))
    }

    @Test
    fun aRouteWithTheNameBakedInIsNotKept() {
        val shortcut = Shortcut(id = "s", name = "n", sentence = "给{谁}发", blanks = listOf(Blank("谁")))
        fun route(text: String) = Route(Platform.Android, "sms", steps = listOf(RouteStep(PageMark("sms"), Move.Tap(), Selector(Role.Item, text))))
        val values = mapOf("谁" to "妈妈")
        assertTrue(ShortcutRuns.keepsBlanks(route("{谁}"), shortcut, values))
        assertFalse(ShortcutRuns.keepsBlanks(route("妈妈"), shortcut, values))
        assertFalse(ShortcutRuns.keepsBlanks(route("{收件人}"), shortcut, values), "a blank nobody can fill")
    }

    @Test
    fun aSpokenYesIsAYesAndEverythingElseIsNot() {
        val zh = Words(Lang.Zh)
        val en = Words(Lang.En)
        for (yes in listOf("继续", "接着做吧", "好啊", "好的。", "可以的", "嗯嗯", "行吧")) assertTrue(zh.agrees(yes, zh.resume), yes)
        for (yes in listOf("Continue", "yes please", "Sure!", "OK")) assertTrue(en.agrees(yes, en.resume), yes)
        for (no in listOf(null, "", "吧", "算了", "不继续", "好了", "先不要", "不对", "no", "please", "not ok", "Never mind")) {
            assertFalse(zh.agrees(no, zh.resume), "$no")
            assertFalse(en.agrees(no, en.resume), "$no")
        }
        assertFalse(zh.agrees("不对", zh.useIt))
    }

    @Test
    fun theDateTheModelIsTold() {
        val at = kotlinx.datetime.LocalDateTime(2026, 12, 25, 20, 5)
        assertEquals("2026年12月25日 星期五 20:05", Words(Lang.Zh).now(at))
        assertEquals("Friday, December 25, 2026, 20:05", Words(Lang.En).now(at))
    }
}
