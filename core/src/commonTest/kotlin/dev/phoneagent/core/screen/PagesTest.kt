package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.WindowKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PagesTest {
    private fun same(a: Screen, b: Screen) = reader.matches(b, reader.mark(a))

    private fun alarms(vararg times: String, clock: String = "20:15", tab: String = "闹钟") = screen("clock", "时钟") {
        text(clock, top = 0.0)
        title("闹钟")
        button("更多选项", 0.85, 0.95, 0.05)
        at(0.1)
        list(700) { times.forEach { row(it, id = "alarm_row") { switch(true, id = "alarm_switch") } } }
        button("添加闹钟", 0.4, 0.6, 0.85, id = "fab")
        for ((i, t) in listOf("闹钟", "世界时钟", "计时器").withIndex())
            node(NodeKind.Tab, t, 50, i / 3.0, (i + 1) / 3.0, 0.93, edit = { copy(tappable = true, selected = t == tab) })
    }

    /** A longer phone: everything sits elsewhere and more rows fit. */
    private fun RawScreen.stretched(by: Double) =
        RawScreen(look, takenAtMs, app, appName, page, windows, nodes.map { it.copy(box = Box(it.box.left, it.box.top * by, it.box.right, it.box.bottom * by)) })

    @Test
    fun aPageIsKnownAgainWithOtherRowsAnotherClockAndAnotherPhone() {
        val monday = alarms("06:30", "07:15")
        assertTrue(same(monday, alarms("09:00", "10:00", "11:00", clock = "8:02")))
        assertTrue(same(monday, alarms()))
        assertTrue(same(monday, reader.read(monday.raw.stretched(0.8), Lang.Zh)))
    }

    @Test
    fun theOpenTabBelongsToThePage() {
        assertFalse(same(alarms("06:30"), alarms("06:30", tab = "计时器")))
    }

    @Test
    fun anotherPageOfTheSameAppIsRejected() {
        fun page(title: String, vararg rows: String) = screen("set", "设置", "com.android.settings.SubSettings") {
            button("返回", 0.02, 0.1, 0.05, "up"); text(title, 40, 0.15, top = 0.05); at(0.15); list { rows.forEach { row(it, id = "row") } }
        }
        val display = page("显示", "亮度", "深色主题")
        assertTrue(same(display, page("显示", "深色主题", "字体大小")))
        assertFalse(same(display, page("声音", "亮度", "深色主题")))
        assertFalse(same(display, page("", "音量", "铃声")))
        assertFalse(same(display, screen("other", "设置", "显示") { }))
    }

    @Test
    fun pagesWithoutATitleAreToldApartByWhatTheyHold() {
        fun page(vararg rows: String) = screen("set", "设置", "设置") { rows.forEach { row(it) } }
        val main = page("WLAN", "蓝牙", "显示", "声音")
        assertTrue(same(main, page("WLAN", "蓝牙", "移动网络", "显示", "声音")))
        assertFalse(same(main, page("亮度", "深色主题", "字体大小")))
        assertFalse(same(main, page()))
        assertFalse(same(page(), main))
    }

    @Test
    fun theWrongPersonIsAnotherPage() {
        fun chat(name: String) = screen("sms", "信息", name) { title(name); at(0.2); list { text("好的") }; field(hint = "短信", id = "input"); button("发送", id = "send") }
        assertTrue(same(chat("李强"), chat("李强")))
        assertTrue(same(chat("李强"), chat("李强(3)")))
        for ((a, b) in listOf("李强" to "赵敏", "13800138000" to "13900139000", "1班家长群" to "2班家长群", "April" to "June", "Sun" to "Mon", "周一例会" to "周二例会"))
            assertFalse(same(chat(a), chat(b)), "$a and $b")
        // Most phones report no title, only a text in the bar at the top.
        fun plain(name: String) = screen("sms", "信息") { button("返回", 0.02, 0.1, 0.05); text(name, 40, 0.15, top = 0.05); at(0.2); list { text("好的") } }
        assertFalse(same(plain("138 0013 8000"), plain("139 0013 9000")))
    }

    @Test
    fun aDateInTheTitleIsNotAnotherPage() {
        fun day(title: String) = screen("cal", "日历") { title(title); button("新建活动", id = "fab") }
        assertTrue(same(day("12月24日 周四"), day("1月3日 周日")))
        assertTrue(same(day("Thu, Dec 24"), day("Fri, Jan 1, 2027")))
        assertFalse(same(day("12月24日计划"), day("12月25日计划")))
    }

    @Test
    fun aDialogIsNotThePageBehindIt() {
        val page = Sketch(1).apply { title("闹钟"); at(0.2); row("07:15") }
        val tip = Sketch(2).apply { at(0.4); title("闹钟"); button("知道了") }
        val windows = listOf(RawWindow(2, WindowKind.Dialog, "app"), RawWindow(1, WindowKind.App, "app"))
        val plain = reader.read(raw(sketches = arrayOf(page)), Lang.Zh)
        val covered = reader.read(raw(windows = windows, sketches = arrayOf(page, tip)), Lang.Zh)
        assertFalse(same(plain, covered))
        assertFalse(same(covered, plain))
        assertTrue(same(covered, covered))
    }

    @Test
    fun aMarkHoldsNoMessagesAndNoNumbers() {
        val chats = reader.mark(reader.read(Screens.chatlistZh.raw(), Lang.Zh))
        assertEquals("微信(6)", chats.title)
        assertFalse(chats.landmarks.any { "妈妈" in it || "三点" in it }, chats.toString())
        val bare = reader.mark(screen { row("13800138000", "晚上回来吃饭吗"); row("李强", "好的") })
        assertEquals(PageMark("app", "", listOf("row:李强")), bare)
    }

    @Test
    fun recordedScreensOnlyMatchThemselves() {
        val all = listOf(Screens.settingsZh, Screens.addressZh, Screens.chatZh, Screens.alarmsZh, Screens.chatlistZh, Screens.displayEn, Screens.alarmEditEn, Screens.popupZh)
            .map { reader.read(it.raw(), Lang.Zh) }
        for (a in all) for (b in all) assertEquals(a === b, same(a, b), "${a.title} / ${b.title}")
    }

    @Test
    fun theChatOfAnotherPersonIsAnotherPageAlsoInARealApp() {
        fun chat(who: String, vararg messages: String) = reader.read(RealTrees.chat(who, *messages), Lang.Zh)
        assertTrue(same(chat("10086"), chat("10086", "你好", "余额")))
        assertFalse(same(chat("10086"), chat("10010")))
        assertFalse(same(chat("李强", "你好"), chat("王伟", "你好")))
    }

    @Test
    fun anotherWebPageIsAnotherPage() {
        fun web(title: String, name: String = "") = reader.read(RealTrees.web(title, name), Lang.Zh)
        assertTrue(same(web("订单表格", "赵敏"), web("订单表格", "李强")))
        assertFalse(same(web("订单表格", "赵敏"), web("", "")), "a page that has not loaded")
        assertFalse(same(web("", ""), web("订单表格", "赵敏")))
        assertFalse(same(web("订单表格", "赵敏"), web("退货表格", "赵敏")))
    }

    @Test
    fun aPictureWithoutAListProvesNothing() {
        val game = screen(name = "游戏", page = "游戏") { }
        assertTrue(same(game, game))
        assertFalse(same(game, screen(name = "游戏", page = "游戏") { button("开始"); button("设置") }))
    }

    @Test
    fun aHeadingThatSitsALittleLowerOnAShortPhoneIsStillTheHeading() {
        fun page(top: Double) = screen(name = "设置") { text("显示", 40, top = top); at(0.3); list { row("亮度"); row("深色主题") } }
        assertTrue(same(page(0.11), page(0.15)))
        assertFalse(same(screen(name = "设置") { text("声音", 40, top = 0.11); at(0.3); list { row("亮度"); row("深色主题") } }, page(0.15)))
    }

    @Test
    fun theCardOfAnotherContactIsAnotherPage() {
        fun card(who: String) = reader.read(RealTrees.card(who), Lang.Zh)
        assertEquals("通讯录 · 赵敏", card("赵敏").title)
        assertTrue(same(card("赵敏"), card("赵敏")))
        assertFalse(same(card("赵敏"), card("李强")))
    }

    @Test
    fun aHeadingInsideAScrollingFrameIsAHeading() {
        // Android calls the frame around the bar and the list scrollable. Some phones report no title for the window.
        fun page(title: String) = screen(name = "设置") {
            node(NodeKind.Other, height = 930, left = 0.0, right = 1.0, edit = { copy(scrollable = true) }) {
                button("返回", 0.02, 0.15, 0.06); text(title, 40, 0.2, top = 0.07); at(0.12); list(800) { row("亮度"); row("深色主题") }
            }
        }
        assertEquals("设置 · 显示", page("显示").title)
        assertFalse(same(page("显示"), page("声音")))
    }

    @Test
    fun theSettingsScrolledDownAreStillTheSettings() {
        fun page(vararg rows: String) = reader.read(RealTrees.settings(*rows), Lang.Zh)
        val top = page("网络和互联网", "应用", "通知", "模式")
        assertTrue(same(top, page("存储空间", "电池", "系统", "位置信息")))
        // Many phones call every page of the settings "设置". A back button proves nothing.
        fun inner(vararg rows: String) = screen("com.android.settings", "设置", "设置") { button("返回", 0.02, 0.12, 0.05, "back"); at(0.2); list { rows.forEach { row(it) } } }
        assertFalse(same(top, inner("亮度", "深色主题")))
        assertFalse(same(inner("亮度", "深色主题"), inner("媒体音量", "铃声")))
        assertFalse(same(inner("亮度", "深色主题"), top))
    }
}
