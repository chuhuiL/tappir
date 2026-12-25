package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.Picture
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.WindowKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompareTest {
    private fun did(before: Screen, after: Screen, move: Move = Move.Tap(1), typed: Map<String, String> = emptyMap(), lang: Lang = Lang.Zh) =
        reader.compare(before, after, move, typed, lang)

    private fun tap(s: Screen, text: String) = Move.Tap(s.named(text).number, target = text)

    private fun chat(field: String, vararg messages: String, name: String = "赵敏", send: String = "发送") = screen("sms", "信息", name) {
        list(700) { messages.forEach { text(it) } }
        at(0.9)
        field(field, hint = "短信内容", right = 0.8)
        button(send, 0.85, 0.95, 0.9)
    }

    private fun dialog(text: String, vararg buttons: String, app: String = "app") = reader.read(
        raw(app, "应用", windows = listOf(RawWindow(1, WindowKind.Dialog, app)), sketches = arrayOf(Sketch(1).apply { at(0.4); text(text); buttons.forEach { button(it) } })), Lang.Zh,
    )

    // Submitted text

    @Test
    fun aSentMessageComesFirst() {
        val before = chat("我晚十分钟到", "你到哪了")
        val c = did(before, chat("", "你到哪了", "我晚十分钟到"), tap(before, "发送"), mapOf("短信内容" to "我晚十分钟到"))
        assertEquals("输入框里的字已经提交，页面上出现了「我晚十分钟到」", c.line)
        assertEquals(mapOf("短信内容" to "我晚十分钟到"), c.submitted)
        assertFalse(c.nothing || c.pageChanged)
        assertTrue(did(before, chat("", "你到哪了", "我晚十分钟到"), Move.Enter, mapOf("短信内容" to "我晚十分钟到"), Lang.En).line.startsWith("The typed text was submitted and now shows on the page: “我晚十分钟到”"))
    }

    @Test
    fun theNewMessageIsQuotedAndNotAnOlderOneThatSaysTheSame() {
        val before = chat("我晚十分钟到", "你好，我晚十分钟到，先吃别等我")
        val c = did(before, chat("", "你好，我晚十分钟到，先吃别等我", "我晚十分钟到"), tap(before, "发送"), mapOf("短信内容" to "我晚十分钟到"))
        assertEquals("输入框里的字已经提交，页面上出现了「我晚十分钟到」", c.line)
    }

    @Test
    fun aMessageThatIsNotShownYetIsStillReportedAsSubmitted() {
        val before = chat("我晚十分钟到", "你到哪了", send = "")
        val button = before.elements.last()
        val c = did(before, chat("", "你到哪了", send = ""), Move.Tap(button.number), mapOf("短信内容" to "我晚十分钟到"))
        assertEquals("输入框里的字已经提交：短信内容=我晚十分钟到", c.line)
    }

    @Test
    fun aMessageThatFailedSaysSo() {
        val before = chat("我晚十分钟到")
        val after = screen("sms", "信息", "赵敏") { list(700) { row("我晚十分钟到", "发送失败，点按重试") }; at(0.9); field(hint = "短信内容", right = 0.8); button("发送", 0.85, 0.95, 0.9) }
        val c = did(before, after, tap(before, "发送"), mapOf("短信内容" to "我晚十分钟到"))
        assertEquals("输入框里的字已经提交，页面上出现了「我晚十分钟到」；新出现：我晚十分钟到 · 发送失败，点按重试", c.line)
    }

    @Test
    fun agreeingToGiveUpADraftIsNotSubmitting() {
        val question = dialog("放弃这次编辑？", "取消", "确定", app = "contacts")
        assertNull(did(question, list, tap(question, "确定"), typed).submitted)
        val save = dialog("还有未保存的内容", "不保存", "保存", app = "contacts")
        assertNull(did(save, list, tap(save, "不保存"), typed).submitted)
        assertEquals(typed, did(save, list, tap(save, "保存"), typed).submitted)
    }

    @Test
    fun theNextPageOfALongFormIsNotTheEndOfIt() {
        val first = screen(name = "注册", page = "第一步") { field("赵敏", description = "姓名"); button("继续") }
        val second = screen(name = "注册", page = "第二步") { field(description = "地址"); button("完成") }
        assertNull(did(first, second, tap(first, "继续"), mapOf("姓名" to "赵敏")).submitted)
        val all = mapOf("姓名" to "赵敏", "地址" to "北京")
        assertEquals(all, did(second, screen(name = "注册") { text("欢迎") }, tap(second, "完成"), all).submitted)
    }

    private fun contact(name: String, phone: String, extra: String? = null) = screen("contacts", "通讯录", "新建联系人") {
        title("新建联系人")
        button("取消", 0.05, 0.2, 0.05); button("保存", 0.8, 0.95, 0.05)
        at(0.2)
        field(name, description = "姓名"); field(phone, description = "电话")
        extra?.let { text(it) }
        row("所在地区")
    }

    private val filled = contact("赵敏", "13800138000")
    private val typed = mapOf("姓名" to "赵敏", "电话" to "13800138000")
    private val list = screen("contacts", "通讯录", "通讯录") { title("通讯录"); at(0.2); list { row("李强"); row("妈妈") } }

    @Test
    fun aSavedFormNamesEveryField() {
        val c = did(filled, list, tap(filled, "保存"), typed)
        assertEquals("输入框里的字已经提交：姓名=赵敏，电话=13800138000；现在是 通讯录", c.line)
        assertEquals(typed, c.submitted)
        assertTrue(c.pageChanged)
        assertEquals("The typed text was submitted: 姓名=赵敏, 电话=13800138000. Now on 通讯录", did(filled, list, tap(filled, "保存"), typed, Lang.En).line)
    }

    @Test
    fun aCancelledFormIsNotSubmitted() {
        for (move in listOf(tap(filled, "取消"), Move.Back)) {
            val c = did(filled, list, move, typed)
            assertEquals("现在是 通讯录；没有看到刚才输入的字被提交", c.line)
            assertNull(c.submitted)
        }
        // The list showed a "妈妈" all along.
        assertNull(did(contact("妈妈", ""), list, Move.Back, mapOf("姓名" to "妈妈")).submitted)
    }

    @Test
    fun aFormThatIsLeftToPickSomethingIsNotSubmitted() {
        val regions = screen("contacts", "通讯录", "选择地区") { title("选择地区"); at(0.2); list { row("北京"); row("上海") } }
        assertNull(did(filled, regions, tap(filled, "所在地区"), typed).submitted)
    }

    @Test
    fun aRefusedFormReportsTheReason() {
        val c = did(filled, contact("赵敏", "13800138000", "号码格式不对"), tap(filled, "保存"), typed)
        assertEquals("新出现：号码格式不对", c.line)
        assertNull(c.submitted)
    }

    @Test
    fun aQuestionBeforeSendingIsNotYetSent() {
        val before = chat("我晚十分钟到")
        val question = dialog("确定发送「我晚十分钟到」？", "取消", "确定", app = "sms")
        assertEquals("弹出窗口「确定发送「我晚十分钟到」？」", did(before, question, tap(before, "发送"), mapOf("短信内容" to "我晚十分钟到")).line)
        val c = did(question, chat("", "我晚十分钟到"), tap(question, "确定"), mapOf("短信内容" to "我晚十分钟到"))
        assertTrue(c.line.startsWith("输入框里的字已经提交"), c.line)
        assertNull(did(question, before, tap(question, "取消"), mapOf("短信内容" to "我晚十分钟到")).submitted)
    }

    @Test
    fun aNoteThatSavesItselfIsSubmittedWhenTheListShowsIt() {
        val note = screen("notes", "备忘录", "新备忘录") { field("周五下午三点交房租", description = "内容") }
        fun notes(row: String) = screen("notes", "备忘录", "备忘录") { title("备忘录"); at(0.2); list { row(row, "刚刚") } }
        assertEquals("输入框里的字已经提交，页面上出现了「周五下午三点交房租」；现在是 备忘录", did(note, notes("周五下午三点交房租"), Move.Back, mapOf("内容" to "周五下午三点交房租")).line)
        assertNull(did(note, notes("[草稿] 周五下午三点交房租"), Move.Back, mapOf("内容" to "周五下午三点交房租")).submitted)
    }

    @Test
    fun clearingOrSearchingIsNotSubmitting() {
        fun search(content: String) = screen { node(NodeKind.Other) { field(content, hint = "收件人", right = 0.95); at(0.05); node(NodeKind.Image, height = 40, left = 0.85, right = 0.94, edit = { copy(tappable = true) }) }; row("李强") }
        val c = did(search("李"), search(""), Move.Tap(2), mapOf("收件人" to "李"))
        assertEquals("收件人: 李 → 空", c.line)
        assertNull(c.submitted)

        val before = screen { field("王伟", hint = "搜索"); row("王伟") }
        assertNull(did(before, screen(page = "王伟") { title("王伟") }, Move.Tap(2), mapOf("搜索" to "王伟")).submitted)
    }

    @Test
    fun choosingWhoGetsItIsNotSending() {
        val before = screen("sms", "信息", "新对话") { field("李强", hint = "收件人"); row("使用这个号码") }
        val after = screen("sms", "信息", "新对话") { button("李强", 0.05, 0.3); field(hint = "收件人") }
        assertNull(did(before, after, Move.Enter, mapOf("收件人" to "李强")).submitted)
    }

    @Test
    fun regroupedNumbersAreTheSameText() {
        val before = contact("", "13800138000")
        val after = screen("contacts", "通讯录", "赵敏") { title("赵敏"); at(0.2); row("138 0013 8000", "手机") }
        assertTrue(did(before, after, tap(before, "保存"), mapOf("电话" to "13800138000")).line.startsWith("输入框里的字已经提交，页面上出现了「138 0013 8000」"))
        // Still there, only regrouped by the field itself.
        assertNull(did(before, contact("", "138 0013 8000"), tap(before, "保存"), mapOf("电话" to "13800138000")).submitted)
    }

    // Pages, dialogs and apps

    @Test
    fun newPagesDialogsAndAppsAreNamed() {
        val display = screen("set", "设置", "显示") { title("显示"); at(0.2); row("深色主题") }
        val main = screen("set", "设置", "设置") { title("设置"); at(0.2); row("显示"); row("声音") }
        assertEquals("现在是 设置 · 显示", did(main, display).line)
        assertEquals("换到了 设置 · 显示", did(list, display, Move.OpenPage("设置/显示")).line)
        val pop = dialog("新功能", "知道了", app = "set")
        assertEquals("弹出窗口「新功能」", did(main, pop).line)
        assertEquals("弹窗关了，现在是 设置", did(pop, main).line)
        assertEquals("The pop-up closed. Now on 设置", did(pop, main, lang = Lang.En).line)
        assertTrue(listOf(did(main, display), did(main, pop), did(pop, main)).all { it.pageChanged && !it.nothing })
    }

    @Test
    fun anotherPageUnderTheSameTitleIsNotSilent() {
        val c = did(screen(name = "设置", page = "设置") { row("显示"); row("声音") }, screen(name = "设置", page = "设置") { row("亮度"); row("深色主题") })
        assertEquals("现在是 设置，新出现：亮度、深色主题", c.line)
        assertTrue(c.pageChanged)
    }

    // States and texts

    private fun settings(on: Boolean, summary: String = "日落后开启", wlan: String = "已连接 Home-5G") = screen(name = "设置", page = "显示") {
        title("显示"); at(0.2)
        row("深色主题", summary) { switch(on, tappable = false) }
        row("WLAN", wlan)
        node(NodeKind.Radio, "大号", edit = { copy(tappable = true, checked = on) })
        node(NodeKind.Slider, "", edit = { copy(description = "亮度", state = if (on) "70%" else "50%") })
    }

    @Test
    fun stateChangesAreReportedWithTheirName() {
        assertEquals("深色主题: 关 → 开；大号: 未选 → 选中；亮度: 50% → 70%", did(settings(false, "已关闭"), settings(true, "已开启")).line)
        assertEquals("深色主题: on → off. 大号: selected → not selected. 亮度: 70% → 50%", did(settings(true), settings(false), lang = Lang.En).line)
        fun row(on: Boolean) = screen { row("深色主题", if (on) "已开启，直到日出" else "已关闭") { switch(on) } }
        assertEquals("深色主题: 关 → 开", did(row(false), row(true)).line)
        assertEquals("WLAN: 已连接 Home-5G → 未连接", did(settings(true), settings(true, wlan = "未连接")).line)
    }

    @Test
    fun theSecondOfTwoEqualSwitchesIsNotTakenForTheFirst() {
        fun alarms(first: Boolean, second: Boolean) = screen { row("07:00", "起床") { switch(first) }; row("07:00", "吃药") { switch(second) } }
        assertEquals("07:00 · 吃药: 开 → 关", did(alarms(true, true), alarms(true, false)).line)
        assertEquals("07:00 · 起床: 开 → 关", did(alarms(true, false), alarms(false, false)).line)
        val left = screen { row("07:00", "吃药") { switch(false) } }
        assertEquals("消失了：07:00 · 起床", did(alarms(true, false), left).line)
    }

    @Test
    fun rowsThatStartWithTheSameWordAreNotMixedUp() {
        fun day(vararg events: String) = screen { list { events.forEach { row("今天", it) } } }
        assertEquals("新出现：今天 · 牙医", did(day("组会"), day("牙医"), Move.Scroll()).line)
        assertEquals("消失了：今天 · 组会", did(day("组会", "牙医", "健身"), day("牙医", "健身")).line)
    }

    @Test
    fun aRowThatIsGoneAndARowThatIsNewAreNamed() {
        fun alarms(vararg times: String) = screen(name = "时钟", page = "闹钟") { title("闹钟"); at(0.2); list { times.forEach { row(it) } } }
        assertEquals("消失了：07:15", did(alarms("06:30", "07:15", "08:30"), alarms("06:30", "08:30")).line)
        assertEquals("新出现：07:30", did(alarms("06:30", "08:30"), alarms("06:30", "07:30", "08:30")).line)
        val swapped = did(alarms("06:30", "08:30"), alarms("08:30", "06:30"))
        assertFalse(swapped.nothing, swapped.line)
    }

    @Test
    fun typingShowsTheNewContent() {
        assertEquals("姓名: 空 → 赵敏", did(contact("", ""), contact("赵敏", ""), Move.Type(3, "赵敏")).line)
        val again = did(filled, filled, Move.Type(filled.named("姓名").number, "赵敏"))
        assertEquals("「姓名」里本来就是「赵敏」", again.line)
        assertTrue(again.nothing)
    }

    @Test
    fun aFilledPasswordFieldIsNotCalledUnchanged() {
        val s = screen { field(description = "密码", secret = true) }
        val c = did(s, s, Move.Type(1, "geheim"))
        assertFalse(c.nothing)
        assertFalse("geheim" in c.line)
    }

    @Test
    fun aCursorInAFieldIsAChange() {
        val c = did(screen { field(hint = "搜索") }, screen { field(hint = "搜索", focused = true) })
        assertEquals("光标在「搜索」里", c.line)
        assertFalse(c.nothing)
    }

    @Test
    fun theKeyboardOverAFormIsNotANewPage() {
        fun form(focused: Boolean, rows: Int) = screen(name = "通讯录", page = "新建联系人") {
            field(description = "姓名", focused = focused)
            repeat(rows) { field(description = "栏目" + "甲乙丙丁戊己庚辛"[it]) }
        }
        val c = did(form(false, 8), form(true, 0))
        assertFalse(c.pageChanged)
        assertTrue(c.line.startsWith("光标在「姓名」里"), c.line)
    }

    @Test
    fun aButtonThatWakesUpIsAChange() {
        fun page(ready: Boolean) = screen { button("发送").let { b -> nodes[0] = b.copy(enabled = ready) } }
        assertEquals("「发送」现在可以用了", did(page(false), page(true)).line)
    }

    // Nothing, or not quite nothing

    @Test
    fun onlyAClockThatGoesOnIsNothing() {
        fun page(clock: String, at: Long) = screen(at = at) { text(clock, 40, top = 0.3); button("开始") }
        val same = did(page("20:15", 0), page("20:16", 5000))
        assertEquals("屏幕没有变化", same.line)
        assertTrue(same.nothing)
        // The same kind of text, but a finger on the wheel did this.
        val set = did(page("07:15", 0), page("08:15", 2000), Move.Drag(Point(0.5, 0.5), Point(0.5, 0.4)))
        assertEquals("07:15 → 08:15", set.line)
        assertFalse(set.nothing)
    }

    @Test
    fun aTimeThatSomeoneSetIsNeverTakenForAClock() {
        val now = 1_798_200_000_000 // 12:00 in UTC
        fun alarm(time: String, countdown: String, at: Long) = screen(at = now + at) { text(time, 40, top = 0.3); text(countdown); row(time, "起床") }
        val minute = did(alarm("07:15", "19 小时 15 分钟后响铃", 0), alarm("07:16", "19 小时 16 分钟后响铃", 2000))
        assertFalse(minute.nothing)
        assertTrue("07:15" in minute.line && "07:16" in minute.line, minute.line)
        val wheel = did(screen(at = now) { text("19 小时 15 分钟后响铃") }, screen(at = now + 2000) { text("20 小时 5 分钟后响铃") })
        assertEquals("19 小时 15 分钟后响铃 → 20 小时 5 分钟后响铃", wheel.line)
        assertTrue(did(alarm("12:00", "8 小时 5 分钟后响铃", 0), alarm("12:01", "8 小时 4 分钟后响铃", 60_000)).nothing)
        assertTrue(did(screen(at = now) { button("跳过 5") }, screen(at = now + 2000) { button("跳过 3") }).nothing)
    }

    @Test
    fun scrollingNamesTheNewRowsAndTheEnd() {
        fun rows(from: Int) = screen { list { repeat(6) { row("第${from + it}行") } } }
        assertEquals("新出现：第7行、第8行、第9行、第10行 等 5 项", did(rows(1), rows(6), Move.Scroll()).line)
        assertFalse(did(rows(1), rows(7), Move.Scroll()).pageChanged)
        val end = did(rows(1), rows(1), Move.Scroll(Direction.Down))
        assertEquals("没有滚动，可能已经到头了", end.line)
        assertTrue(end.nothing)
    }

    @Test
    fun somethingThatOnlyMovedIsNotNothing() {
        fun page(top: Double) = screen { at(top); row("音乐") }
        assertFalse(did(page(0.2), page(0.4), Move.Drag(Point(0.5, 0.2), Point(0.5, 0.4))).nothing)
    }

    @Test
    fun withoutAListOnlyEqualPicturesAreNothing() {
        fun game(vararg jpeg: Byte) = reader.read(RawScreen(1, 0, "game", "游戏", picture = Picture(jpeg, 10, 10)), Lang.Zh)
        assertTrue(did(game(1, 2, 3), game(1, 2, 3)).nothing)
        val c = did(game(1, 2, 3), game(1, 2, 4))
        assertEquals("这一屏没有元素列表，变化要看截图", c.line)
        assertFalse(c.nothing)
        assertFalse(did(game(), reader.read(RawScreen(2, 0, "game", "游戏"), Lang.Zh)).nothing, "no picture to compare")
    }

    @Test
    fun aLockedPhoneIsReported() {
        val s = screen { row("一") }
        val locked = reader.read(RawScreen(2, 0, "app", "应用", nodes = s.raw.nodes, locked = true), Lang.Zh)
        assertEquals("手机锁屏了", did(s, locked).line)
    }

    // Forms that a person fills in

    @Test
    fun aCommentIsSubmittedAlsoWhenTheNameStaysInItsField() {
        fun post(comment: String, vararg shown: String) = screen("web", "论坛", "帖子") {
            title("帖子"); at(0.1); field("小明", description = "昵称"); field(comment, description = "评论"); button("发表"); shown.forEach { text(it) }
        }
        val before = post("写得真好", "第一条")
        val c = did(before, post("", "第一条", "写得真好"), tap(before, "发表"), mapOf("昵称" to "小明", "评论" to "写得真好"))
        assertEquals("输入框里的字已经提交，页面上出现了「写得真好」", c.line)
        assertEquals(mapOf("评论" to "写得真好"), c.submitted)
    }

    @Test
    fun aMessageIsSentAlsoWhenTheRecipientStaysInItsField() {
        fun sms(body: String, vararg shown: String) = screen("sms", "信息", "新信息") {
            title("新信息"); at(0.1); field("李强", description = "收件人"); shown.forEach { text(it) }; at(0.9); field(body, hint = "短信", right = 0.8); button("发送", 0.85, 0.95, 0.9)
        }
        val before = sms("我晚十分钟到")
        val c = did(before, sms("", "我晚十分钟到"), tap(before, "发送"), mapOf("收件人" to "李强", "短信" to "我晚十分钟到"))
        assertTrue(c.line.startsWith("输入框里的字已经提交"), c.line)
        assertEquals("我晚十分钟到", c.submitted?.get("短信"))
    }

    @Test
    fun aRealWebFormThatStaysFilledInButSaysThanksIsSubmitted() {
        val before = reader.read(RealTrees.web("订单表格", "赵敏"), Lang.Zh)
        val after = reader.read(RealTrees.web("订单表格", "赵敏", "已提交：赵敏 / 7 /"), Lang.Zh)
        assertEquals(mapOf("姓名" to "赵敏"), did(before, after, tap(before, "提交"), mapOf("姓名" to "赵敏")).submitted)
        assertNull(did(before, before, tap(before, "提交"), mapOf("姓名" to "赵敏")).submitted)
    }

    @Test
    fun aPageThatOnlyShowsTheTextForCheckingHasNotSentIt() {
        val first = screen(name = "快递", page = "寄件") { title("寄件"); at(0.1); field("13800138000", description = "电话"); button("下一步"); row("寄往", "北京") }
        val check = screen(name = "快递", page = "确认信息") { title("确认信息"); at(0.1); text("电话"); text("13800138000"); button("提交订单") }
        for (button in listOf("下一步", "寄往 · 北京")) {
            val c = did(first, check, tap(first, button), mapOf("电话" to "13800138000"))
            assertNull(c.submitted, button)
            assertTrue(c.line.startsWith("现在是 快递 · 确认信息"), c.line)
        }
    }

    @Test
    fun choosingATimeForALongFormIsNotSavingIt() {
        // The title was typed further up and has been scrolled away.
        fun form(time: String) = Sketch(1).apply { title("新建活动"); button("保存", 0.8, 0.95, 0.05); at(0.2); row("开始", time); row("结束", "15:00"); row("重复", "从不") }
        val app = RawWindow(1, WindowKind.App, "app")
        // Android doesn't report the page behind a dialog, other phones do.
        for (ok in listOf("确定", "完成")) for (reported in listOf(true, false)) {
            val picker = Sketch(2).apply { at(0.4); text("选择时间"); button("取消"); button(ok) }
            val behind = if (reported) arrayOf(form("13:00"), picker) else arrayOf(picker)
            val before = reader.read(raw(windows = listOfNotNull(RawWindow(2, WindowKind.Dialog, "app"), app.takeIf { reported }), sketches = behind), Lang.Zh)
            val after = reader.read(raw(windows = listOf(app), sketches = arrayOf(form("14:00"))), Lang.Zh)
            val c = did(before, after, tap(before, ok), mapOf("标题" to "周会"))
            assertNull(c.submitted, ok)
            assertEquals("弹窗关了，现在是 应用 · 新建活动", c.line)
        }
    }

    /** Both recorded on Android 16. The next 确定 was refused as a repeat, and the task could never be finished. */
    @Test
    fun okInAPopUpWithAFieldSavesNothingWhileMoreIsAsked() {
        fun popUp(build: Sketch.() -> Unit) = reader.read(raw(windows = listOf(RawWindow(2, WindowKind.Dialog, "app")), sketches = arrayOf(Sketch(2).apply { at(0.3) }.apply(build))), Lang.Zh)
        val rename = popUp { text("设备名称"); field("Kitchen Phone", hint = "设备名称"); button("取消"); button("确定") }
        val warning = popUp { text("您安装的应用可以查看您的设备名称。"); button("取消"); button("确定") }
        assertNull(did(rename, warning, tap(rename, "确定"), mapOf("设备名称" to "Kitchen Phone")).submitted)

        val date = popUp { text("1990年3月8日"); field("1990", hint = "年"); button("取消"); button("确定") }
        val form = screen("app", "应用", "修改联系人") { button("保存", 0.8, 0.95, 0.05); at(0.2); row("生日", "1990年3月8日") }
        assertNull(did(date, form, tap(date, "确定"), mapOf("年" to "1990")).submitted)
    }

    @Test
    fun okInAPopUpWithAFieldStillSavesWhenNothingFollows() {
        val folder = reader.read(raw(windows = listOf(RawWindow(2, WindowKind.Dialog, "app")), sketches = arrayOf(Sketch(2).apply { at(0.3); text("新建文件夹"); field("报销", hint = "名称"); button("取消"); button("确定") })), Lang.Zh)
        val list = screen("app", "应用", "下载") { row("报销"); row("发票.pdf"); button("搜索") }
        assertEquals(mapOf("名称" to "报销"), did(folder, list, tap(folder, "确定"), mapOf("名称" to "报销")).submitted)
    }

    @Test
    fun aReceiptThatADialogHadHiddenIsNoNews() {
        // Android doesn't report the chat behind the dialog, so all of it looks new once the dialog is gone.
        val draft = "我晚十分钟到"
        val question = dialog("要把图片存到手机吗？", "取消", "保存", app = "sms")
        for (field in listOf(draft, "")) {
            val chat = screen("sms", "信息", "赵敏") { list(700) { text("你到哪了"); text("已送达") }; at(0.9); if (field.isNotEmpty()) field(field, hint = "短信内容", right = 0.8); button("发送", 0.85, 0.95, 0.9) }
            assertNull(did(question, chat, tap(question, "保存"), mapOf("短信内容" to draft)).submitted, "field: $field")
        }
    }

    @Test
    fun aFormThatWasRefusedIsNotSubmitted() {
        // The phone groups the number in a way of its own.
        fun contact(error: String?) = screen("c", "Contacts", "New contact") { title("New contact"); at(0.1); field(description = "Name"); field("(555) 123-4567", description = "Phone"); error?.let { text(it) }; button("Save") }
        val before = contact(null)
        val c = did(before, contact("Name is required"), tap(before, "Save"), mapOf("Phone" to "5551234567"), Lang.En)
        assertEquals("New: Name is required", c.line)
        assertNull(c.submitted)
        // The page jumps up to the empty field, and the filled one is out of sight.
        val long = screen(page = "报名") { title("报名"); at(0.1); field("吃素", description = "备注"); button("提交") }
        val top = screen(page = "报名") { title("报名"); at(0.1); field(description = "姓名"); text("请填写姓名") }
        assertNull(did(long, top, tap(long, "提交"), mapOf("备注" to "吃素")).submitted)
    }

    @Test
    fun fieldsThatOnlySoundLikeSearchOrRecipientCount() {
        for (name in listOf("To-do", "Research topic")) {
            fun page(text: String, vararg rows: String) = screen(lang = Lang.En) { title("My list"); at(0.1); rows.forEach { row(it) }; field(text, hint = name); button("Add") }
            assertEquals(mapOf(name to "Buy milk"), did(page("Buy milk"), page("", "Buy milk"), Move.Enter, mapOf(name to "Buy milk"), Lang.En).submitted, name)
        }
    }

    @Test
    fun aRowCalledSavedRepliesIsNoReceipt() {
        val mail = screen(page = "Compose") { title("Compose"); at(0.1); field("Hello Bob, see you", description = "Body"); button("More") }
        val more = screen(page = "Templates") { title("Templates"); at(0.1); row("Saved replies"); row("Greeting") }
        assertNull(did(mail, more, tap(mail, "More"), mapOf("Body" to "Hello Bob, see you"), Lang.En).submitted)
    }

    @Test
    fun aPasswordIsNeverWrittenOut() {
        val form = Sketch(1).apply { title("账号"); at(0.2); field(description = "新密码", secret = true); button("保存") }
        val sure = Sketch(2).apply { at(0.4); text("确定保存？"); button("确定") }
        val page = reader.read(raw(sketches = arrayOf(form)), Lang.Zh)
        val question = reader.read(raw(windows = listOf(RawWindow(2, WindowKind.Dialog, "app"), RawWindow(1, WindowKind.App, "app")), sketches = arrayOf(form, sure)), Lang.Zh)
        for ((before, button) in listOf(page to "保存", question to "确定")) {
            val c = did(before, list, tap(before, button), mapOf("新密码" to "hunter2"))
            assertFalse("hunter2" in c.toString(), c.toString())
        }
    }

    // Small changes that must not be lost

    @Test
    fun aSwitchIsReportedAlsoWhenTheHeadingCounts() {
        fun alarms(on: Boolean) = screen(name = "时钟") { text("已开启 ${if (on) 2 else 1} 个闹钟", 40, top = 0.05); at(0.2); row("07:15", "起床") { switch(on) }; row("08:15", "吃药") { switch(true) } }
        val c = did(alarms(true), alarms(false), Move.Tap(2))
        assertTrue("07:15: 开 → 关" in c.line, c.line)
        assertFalse(c.pageChanged)
    }

    @Test
    fun theWheelOfANewAlarmStartsAtThePresentTime() {
        val now = 1_798_200_000_000 + 15_000 // 12:00:15 in UTC
        fun wheel(time: String, at: Long) = screen(at = now + at) { title("新建闹钟"); at(0.2); text(time, 40); button("保存") }
        for (next in listOf("12:01", "11:59")) {
            val c = did(wheel("12:00", 0), wheel(next, 2000), Move.Drag(Point(0.5, 0.5), Point(0.5, 0.4)))
            assertEquals("12:00 → $next", c.line)
        }
    }

    @Test
    fun secondsThatWereSetAreNotACountdown() {
        fun timer(seconds: Int, at: Long) = screen(at = 1_798_200_000_000 + at) { text("$seconds 秒", 40); button("加"); button("减") }
        assertEquals("30 秒 → 35 秒", did(timer(30, 0), timer(35, 2000)).line)
        assertEquals("30 秒 → 31 秒", did(timer(30, 0), timer(31, 2000)).line)
        assertEquals("30 秒 → 20 秒", did(timer(30, 0), timer(20, 2000), Move.Tap(2)).line)
        assertTrue(did(timer(30, 0), timer(28, 2000)).nothing, "this one runs by itself")
    }

    @Test
    fun theKeyboardThatClosesIsAChange() {
        // Told that nothing happened, a model goes back once more and loses the draft.
        fun form(keyboard: Boolean) = reader.read(raw(windows = listOfNotNull(RawWindow(2, WindowKind.Keyboard, "ime").takeIf { keyboard }, RawWindow(1, WindowKind.App, "app")),
            sketches = arrayOf(Sketch(1).apply { title("新建"); at(0.2); field("赵敏", description = "姓名", focused = true) })), Lang.Zh)
        val c = did(form(true), form(false), Move.Back)
        assertEquals("键盘收起来了", c.line)
        assertFalse(c.nothing)
        assertEquals("The keyboard opened", did(form(false), form(true), lang = Lang.En).line)
    }

    @Test
    fun aLongTextThatChangedAtItsEndShowsTheEnd() {
        val start = "今天开会讨论了三件事，第一件是预算，第二件是人手，第三件是春节前后的排班"
        fun note(text: String) = screen { field(text, description = "正文") }
        val c = did(note(start), note("$start。已经通知大家"), Move.Type(1, "$start。已经通知大家"))
        assertTrue("已经通知大家" in c.line, c.line)
        val (from, to) = c.line.substringAfter(": ").split(" → ")
        assertTrue(from != to, c.line)
    }

    @Test
    fun aChangeBelowTheEndOfOurListIsNotDenied() {
        fun page(last: String) = screen { repeat(100) { i -> text(if (i == 99) last else "第${i}行", height = 8) } }
        val c = did(page("甲"), page("乙"))
        assertFalse(c.nothing)
        assertEquals("列出来的内容没变，屏幕别的地方变了", c.line)
    }

    @Test
    fun anotherPictureOfAboutTheSameSizeIsNotNothing() {
        fun photo(size: Int, fill: Byte) = reader.read(RawScreen(1, 0, "g", "相册", nodes = Sketch().apply { button("返回") }.nodes, picture = Picture(ByteArray(size) { fill }, 10, 10)), Lang.Zh)
        val swipe = Move.Drag(Point(0.8, 0.5), Point(0.2, 0.5))
        assertFalse(did(photo(100_000, 1), photo(105_000, 2), swipe).nothing)
        assertTrue(did(photo(100_000, 1), photo(100_200, 2), swipe).nothing, "only the clock went on")
    }
}
