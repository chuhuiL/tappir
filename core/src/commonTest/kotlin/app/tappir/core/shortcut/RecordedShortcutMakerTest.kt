package app.tappir.core.shortcut

import app.tappir.core.contract.BlankKind
import app.tappir.core.contract.Ending
import app.tappir.core.contract.Lang
import app.tappir.core.contract.Move
import app.tappir.core.contract.PageMark
import app.tappir.core.contract.Point
import app.tappir.core.contract.Risk
import app.tappir.core.contract.Role
import app.tappir.core.contract.SaveDraft
import app.tappir.core.contract.Selector
import app.tappir.core.contract.TaskRecord
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordedShortcutMakerTest {
    private val home = page("com.android.launcher", "桌面")
    private val settings = page("settings", "设置", "网络", "显示")
    private val display = page("settings", "显示", "亮度", "深色主题")

    private fun draft(task: TaskRecord, ending: Ending = Ending.Done("做好了")): SaveDraft? = SmsPhone.draft(task, ending)
    private fun moves(d: SaveDraft?) = d!!.shortcut.routes.single().steps.map { it.move }

    @Test
    fun aMessageBecomesASentenceWithTwoBlanks() = runTest {
        val p = SmsPhone()
        val d = draft(p.sendAsAModelWould("给李娜发短信说我到楼下了", "李娜", "我到楼下了"))!!
        val s = d.shortcut
        assertEquals("给{谁}发短信说{内容}", s.sentence)
        assertEquals(listOf(BlankKind.Person to "李娜", BlankKind.Text to "我到楼下了"), s.blanks.map { it.kind to it.usual })
        assertEquals("发短信", s.name)
        assertEquals("💬", s.icon)
        assertEquals(listOf("给{谁}发短信说{内容}，已经发出"), s.goals)
        assertEquals(Risk.ReachOut, s.risk)
        val steps = s.routes.single().steps
        // The number of that one contact is not part of the way.
        assertEquals("{谁}", steps[3].selector!!.text)
        assertEquals("{谁}", steps[4].on.title)
        assertEquals(Move.Type(text = "{内容}"), steps[4].move)
        assertTrue(steps.none { "李娜" in it.toString() || "138" in it.toString() || "我到楼下了" in it.toString() })
        assertTrue(d.warnings.any { "先问你" in it })
    }

    @Test
    fun anEnglishMessageToo() {
        val chat = page("sms", "Anna", "Text message")
        val s = draft(taskOf("Text Anna saying I'm running late", lang = Lang.En, log = arrayOf(
            did(Move.OpenApp("Messages"), page("com.launcher3"), page("sms", "Messages")),
            did(Move.Tap(3), page("sms", "Messages"), chat, item("Anna  See you tomorrow!")),
            did(Move.Type(1, "I'm running late"), chat, on = input("Text message"), risk = Risk.Edit),
            did(Move.Tap(2), chat, on = button("Send"), risk = Risk.ReachOut),
        )))!!.shortcut
        assertEquals("Text {who} saying {text}", s.sentence)
        assertEquals("{who}", s.routes.single().steps[1].selector!!.text)
        assertFalse("tomorrow" in s.toString())
    }

    @Test
    fun aSwitchKeepsItsNameAndItsDirection() {
        val s = draft(taskOf("打开深色主题",
            did(Move.OpenApp("设置"), home, settings),
            did(Move.Tap(2), settings, display, item("显示")),
            did(Move.Tap(4), display, on = switch("深色主题"), result = "深色主题: 关 → 开", risk = Risk.Edit),
        ))!!.shortcut
        assertEquals("打开深色主题", s.sentence)
        assertEquals(emptyList(), s.blanks)
        assertEquals(Move.Tap(target = "on"), s.routes.single().steps.last().move)
        assertEquals(display, s.routes.single().steps.last().then)
    }

    @Test
    fun aSwitchWithoutAKnownDirectionIsLeftToTheModel() {
        val d = draft(taskOf("切换一下深色主题",
            did(Move.OpenPage("设置/显示"), home, display),
            did(Move.Tap(4), display, on = switch("深色主题"), result = "页面变了", risk = Risk.Edit),
        ))!!
        assertEquals(listOf(Move.OpenPage("设置/显示"), Move.ReadList), moves(d))
        assertTrue(d.warnings.any { "第 2 步" in it })
    }

    @Test
    fun detoursAreDropped() {
        val network = page("settings", "网络", "移动数据")
        val ad = page("settings", "新功能")
        val d = draft(taskOf("打开深色主题",
            did(Move.OpenApp("图库"), home, page("gallery", "图库")),                      // wrong app
            did(Move.Tap(1), page("gallery", "图库"), page("gallery", "相册"), item("相册")),
            did(Move.OpenApp("设置"), page("gallery", "相册"), settings),
            did(Move.Tap(9), settings, on = item("关于手机"), worked = false),               // did nothing
            did(Move.Tap(1), settings, network, item("网络")),                              // wrong page
            did(Move.Scroll(), network),
            did(Move.Back, network, settings),
            did(Move.Tap(2), settings, ad, item("显示")),
            did(Move.Tap(1), ad, display, button("知道了")),                                // a pop-up
            did(Move.Tap(4), display, on = switch("亮度"), result = "亮度: 关 → 开", risk = Risk.Edit),   // a slip
            did(Move.Tap(4), display, on = switch("亮度"), result = "亮度: 开 → 关", risk = Risk.Edit),
            did(Move.Tap(5), display, on = switch("深色主题"), result = "深色主题: 关 → 开", risk = Risk.Edit),
        ))!!
        assertEquals(listOf(Move.OpenApp("设置"), Move.Tap(), Move.Tap(target = "on")), moves(d))
        assertEquals("显示", d.shortcut.routes.single().steps[1].selector!!.text)
        assertEquals(9, d.droppedSteps)
    }

    @Test
    fun aSliderIsSavedByItsValue() {
        fun drag(result: String) = did(Move.Drag(Point(0.2, 0.3), Point(0.7, 0.3)), display, result = result, risk = Risk.Edit)
        val d = draft(taskOf("把屏幕亮度调到最高", did(Move.OpenPage("设置/显示"), home, display), drag("亮度: 40% → 85%"), drag("亮度: 85% → 100%")))!!
        val step = d.shortcut.routes.single().steps[1]
        assertEquals(Move.Drag(Point(0.0, 0.0), Point(1.0, 0.0), "100%"), step.move)
        assertEquals(Selector(Role.Slider, "亮度"), step.selector)
        assertEquals(1, d.droppedSteps)
        // A map or a wheel that was dragged says nothing that could be found again.
        assertEquals(Move.ReadList, moves(draft(taskOf("看看地图", did(Move.OpenApp("地图"), home, display), drag("内容的位置动了")))).last())
    }

    @Test
    fun aRoundTripThatChangedSomethingStays() {
        val sound = page("settings", "声音", "响铃")
        val d = draft(taskOf("把响铃打开，再打开深色主题",
            did(Move.OpenApp("设置"), home, settings),
            did(Move.Tap(1), settings, sound, item("声音")),
            did(Move.Tap(1), sound, on = switch("响铃"), result = "响铃: 关 → 开", risk = Risk.Edit),
            did(Move.Back, sound, settings),
            did(Move.Tap(2), settings, display, item("显示")),
            did(Move.Tap(5), display, on = switch("深色主题"), result = "深色主题: 关 → 开", risk = Risk.Edit),
        ))!!
        assertEquals(0, d.droppedSteps)
        assertEquals(6, moves(d).size)
    }

    @Test
    fun aTimeWorksForAnotherTime() {
        val s = draft(taskOf("明天早上七点半叫我起床",
            did(Move.OpenPage("时钟/新建闹钟", mapOf("小时" to "7", "分钟" to "30", "标签" to "起床")), home, page("clock", "闹钟"), risk = Risk.Edit),
        ))!!.shortcut
        assertEquals("明天{几点}叫我起床", s.sentence)
        assertEquals("早上七点半", s.blanks.single().usual)
        val move = s.routes.single().steps.single().move as Move.OpenPage
        assertEquals(mapOf("小时" to "{几点:h}", "分钟" to "{几点:m}", "标签" to "起床"), move.values)
        assertEquals("19", Blanks.fill(move.values.getValue("小时"), mapOf("几点" to "晚上七点")))
        assertEquals("⏰", s.icon)
    }

    /** Both alarms have the minute 0. The second one must not follow the first. */
    @Test
    fun twoAlarmsKeepTheirOwnMinutes() {
        val home = page("launcher", "桌面")
        val alarms = page("clock", "闹钟")
        fun values(said: String, vararg times: Pair<String, String>, lang: Lang = Lang.Zh, blanks: Map<String, String>? = null) = draft(
            taskOf(said, *times.map { (h, m) -> did(Move.OpenPage("时钟/新建闹钟", mapOf("hour" to h, "minute" to m)), home, alarms) }.toTypedArray(), lang = lang)
                .let { if (blanks == null) it else it.copy(shortcutId = "x", blanks = blanks) },
        )!!.shortcut.let { s -> s.sentence to s.routes.flatMap { r -> r.steps.mapNotNull { (it.move as? Move.OpenPage)?.values?.values?.toList() } } }

        assertEquals("明早{几点}和{几点2}各定一个闹钟" to listOf(listOf("{几点:h}", "{几点:m}"), listOf("{几点2:h}", "{几点2:m}")), values("明早七点和八点各定一个闹钟", "7" to "0", "8" to "0"))
        assertEquals("{几点}和{几点2}叫我" to listOf(listOf("{几点:h}", "{几点:m}"), listOf("{几点2:h}", "{几点2:m}")), values("七点和七点半叫我", "7" to "0", "7" to "30"))
        assertEquals(listOf(listOf("{几点2:h}", "{几点2:m}")), values("七点和八点叫我", "8" to "0", blanks = mapOf("几点" to "七点", "几点2" to "八点")).second)
        // Two blanks with one value: nobody knows which alarm is which, so nothing is guessed.
        assertEquals(emptyList(), values("七点和七点叫我", "7" to "0", blanks = mapOf("几点" to "七点", "几点2" to "七点")).second)
        // Nobody says "8:00" in English.
        assertEquals("Set an alarm for {time}" to listOf(listOf("{time:h}", "{time:m}")), values("Set an alarm for 8", "8" to "0", lang = Lang.En))
        // Typed one after the other instead.
        val form = page("clock", "新闹钟")
        val typed = draft(taskOf("七点和八点叫我", did(Move.Type(text = "8"), form, form, input("小时")), did(Move.Type(text = "00"), form, form, input("分钟")), did(Move.Tap(), form, alarms, button("保存"), risk = Risk.Edit)))
        assertEquals(listOf("{几点:h}", "{几点:mm}"), moves(typed).filterIsInstance<Move.Type>().map { it.text })
        assertEquals("七点和{几点}叫我", typed!!.shortcut.sentence)
        // "2" stands there twice. One blank for both would change the pears together with the apples.
        val shop = page("shop", "清单")
        assertEquals(emptyList(), draft(taskOf("记下买2个苹果2个梨", did(Move.Type(text = "2"), shop, shop, input("苹果"), risk = Risk.Edit)))!!.shortcut.routes)
    }

    /** "后天" is another day on every run, and so is the row of the newest message. */
    @Test
    fun whatWasTrueOnThatDayOnlyIsLeftToTheModel() {
        val home = page("launcher", "桌面")
        val note = page("notes", "备忘录", "新建")
        for ((said, text, lang) in listOf(Triple("后天去体检，记下来", "12月27日", Lang.Zh), Triple("后天去体检，记下来", "周日体检", Lang.Zh), Triple("Book the gym for tomorrow", "Dec 26", Lang.En), Triple("Book the gym for tomorrow", "Saturday", Lang.En))) {
            val d = draft(taskOf(said, did(Move.OpenApp("备忘录"), home, note), did(Move.Type(text = text), note, note, input("日期"), risk = Risk.Edit), lang = lang))!!.shortcut
            assertEquals(Move.ReadList, d.routes.single().steps.last().move, text)
            assertFalse(text in d.toString(), text)
        }
        assertFalse(moves(draft(taskOf("周日去体检，记下来", did(Move.OpenApp("备忘录"), home, note), did(Move.Type(text = "周日"), note, note, input("日期"), risk = Risk.Edit)))).last() == Move.ReadList)

        fun reply(said: String, who: String, app: String = "sms") = moves(draft(taskOf(said,
            did(Move.OpenApp("信息"), home, page(app, "对话")), did(Move.Tap(), page(app, "对话"), page(app, who), item(who)),
            did(Move.Type(text = "好的"), page(app, who), page(app, who), input("短信"), risk = Risk.Edit), did(Move.Tap(), page(app, who), page(app, who), button("发送"), risk = Risk.ReachOut))))
        assertEquals(listOf(Move.OpenApp("信息"), Move.ReadList), reply("回复最新一条短信说好的", "李娜"))
        assertEquals(listOf(Move.OpenApp("信息"), Move.ReadList), reply("Reply to the latest text with 好的", "Anna"))
        assertEquals(4, reply("回复李娜最新的短信说好的", "李娜").size)
        // In the settings the same word is about a value.
        assertEquals(4, reply("把字体调到最大，再写好的", "字体大小与样式", "com.android.settings").size)
    }

    @Test
    fun goalsFollowTheBlanks() {
        fun goals(said: String, vararg goals: String, line: app.tappir.core.contract.LogLine) =
            draft(taskOf(said, line).let { t -> t.copy(goals = goals.mapIndexed { i, g -> app.tappir.core.contract.Goal(i + 1, g) }) })!!.shortcut.goals
        val clock = page("clock", "闹钟")
        assertEquals(
            listOf("有一个{几点}的闹钟，是开的", "标签是起床"),
            goals("明天早上七点半叫我起床", "有一个 7:30的闹钟，是开的".replace(" ", ""), "标签是起床", "闹钟在 12 月 26 日响", "下一次响是星期六",
                line = did(Move.OpenPage("时钟/新建闹钟", mapOf("小时" to "7", "分钟" to "30")), home, clock)),
        )
        assertEquals(
            listOf("一个{多久}的倒计时正在走"),
            goals("倒计时五分钟", "一个5分钟的倒计时正在走", line = did(Move.OpenPage("时钟/计时器", mapOf("分钟" to "5")), home, clock)),
        )
    }

    @Test
    fun aTimerTakesMinutesFromWords() {
        val s = draft(taskOf("倒计时五分钟", did(Move.OpenPage("时钟/计时器", mapOf("分钟" to "5")), home, page("clock", "计时器"))), Ending.Done("5 分钟的倒计时开始了"))!!.shortcut
        assertEquals("倒计时{多久}", s.sentence)
        assertEquals(mapOf("分钟" to "{多久:min}"), (s.routes.single().steps.single().move as Move.OpenPage).values)
        assertEquals("倒计时", s.name)
        // The clock counts in seconds.
        val t = draft(taskOf("倒计时五分钟", did(Move.OpenPage("时钟/计时器", mapOf("seconds" to "300")), home, page("clock", "计时器"))))!!.shortcut
        assertEquals(mapOf("seconds" to "{多久:sec}"), (t.routes.single().steps.single().move as Move.OpenPage).values)
    }

    @Test
    fun anAlarmForWorkdaysKeepsItsDays() {
        val s = draft(taskOf("工作日早上七点叫我", did(Move.OpenPage("时钟/新建闹钟", mapOf("hour" to "7", "minute" to "0", "days" to "1,2,3,4,5")), home, page("clock", "闹钟"))))!!.shortcut
        assertEquals("工作日{几点}叫我", s.sentence)
        assertEquals(mapOf("hour" to "{几点:h}", "minute" to "{几点:m}", "days" to "1,2,3,4,5"), (s.routes.single().steps.single().move as Move.OpenPage).values)
    }

    @Test
    fun yesterdaysDateIsNotTappedAgain() {
        val month = page("calendar", "日历", "今天")
        val d = draft(taskOf("明天下午三点加一个牙医预约",
            did(Move.OpenApp("日历"), home, month),
            did(Move.Tap(12), month, page("calendar", "日程", "新建"), item("26")),
            did(Move.Tap(1), page("calendar", "日程", "新建"), page("calendar", "编辑", "标题"), button("新建")),
            did(Move.Type(1, "牙医"), page("calendar", "编辑", "标题"), on = input("标题"), risk = Risk.Edit),
        ))!!
        assertEquals(listOf(Move.OpenApp("日历"), Move.ReadList), moves(d))
    }

    @Test
    fun aCodeReadInAnotherAppIsReadAgainNextTime() {
        val inbox = page("sms", "对话")
        val event = page("calendar", "新建日程", "标题")
        val d = draft(taskOf("把短信里的取件码记到日历", notes = listOf("取件码 5-2-1180"), log = arrayOf(
            did(Move.OpenApp("信息"), home, inbox),
            did(Move.Tap(2), inbox, page("sms", "驿站"), item("驿站")),
            did(Move.OpenApp("日历"), page("sms", "驿站"), event),
            did(Move.Type(1, "取件码 5-2-1180"), event, on = input("标题"), risk = Risk.Edit),
            did(Move.Tap(3), event, page("calendar", "日历"), button("保存"), risk = Risk.Edit),
        )))!!
        assertEquals(listOf(Move.OpenApp("信息"), Move.Tap(), Move.ReadList), moves(d))
        assertFalse("1180" in d.shortcut.toString())
        assertTrue(d.warnings.any { "下次会不一样" in it })
    }

    @Test
    fun wordsTheModelWroteAreShownToTheOwner() {
        val chat = page("sms", "妈妈", "短信")
        val s = draft(taskOf("给妈妈发短信报平安",
            did(Move.OpenApp("信息"), home, page("sms", "对话")),
            did(Move.Tap(2), page("sms", "对话"), chat, item("妈妈，昨天 18:20")),
            did(Move.Type(1, "我到家了，一切都好"), chat, on = input("短信"), risk = Risk.Edit),
            did(Move.Tap(2), chat, on = button("发送"), risk = Risk.ReachOut),
        ))!!.shortcut
        assertEquals("给{谁}发短信报平安，写「{内容}」", s.sentence)
        assertEquals("我到家了，一切都好", s.blanks.last().usual)
        assertTrue(s.blanks.last().ask)
        assertEquals("发短信报平安", s.name)
    }

    @Test
    fun anAnswerIsNotMadeUpByWalking() {
        val day = page("calendar", "明天", "日程")
        val d = draft(taskOf("明天有几个安排？",
            did(Move.OpenApp("日历"), home, page("calendar", "日历", "今天")),
            did(Move.Tap(3), page("calendar", "日历", "今天"), day, item("明天")),
            did(Move.Home, day, home),
        ), Ending.Done("明天有 3 个安排"))!!
        assertEquals(listOf(Move.OpenApp("日历"), Move.Tap(), Move.ReadList), moves(d))
        assertTrue(d.warnings.any { "回答你" in it })
    }

    @Test
    fun aQuestionAfterTheSwitchesIsStillAQuestion() {
        val on = did(Move.Tap(4), display, on = switch("深色主题"), result = "深色主题: 关 → 开", risk = Risk.Edit)
        fun last(said: String) = moves(draft(taskOf(said, did(Move.OpenPage("设置/显示"), home, display), on))).last()
        assertEquals(Move.ReadList, last("打开深色主题，再告诉我还剩多少电"))
        assertEquals(Move.Tap(target = "on"), last("打开深色主题"))
    }

    @Test
    fun wordsOfTheOwnerBecomeBlanksAndNamesOfAppsDoNot() {
        val shop = page("music", "搜索", "搜索")
        val s = draft(taskOf("打开网易云音乐放一首晴天",
            did(Move.Tap(7), page("com.miui.home", ""), page("music", "发现", "搜索"), item("网易云音乐")),
            did(Move.Tap(1), page("music", "发现", "搜索"), shop, input("搜索")),
            did(Move.Type(1, "晴天"), shop, on = input("搜索")),
            did(Move.Tap(4), shop, page("music", "晴天", "播放"), item("晴天 - 周杰伦")),
        ))!!.shortcut
        assertEquals("打开网易云音乐放一首{什么}", s.sentence)
        assertEquals(Move.OpenApp("网易云音乐"), s.routes.single().steps[0].move)
        assertEquals("{什么}", s.routes.single().steps[3].selector!!.text)
        assertEquals("{什么}", s.routes.single().steps[3].then!!.title)
    }

    @Test
    fun aTaskThatBeganInsideAnAppStartsByOpeningIt() {
        val d = draft(taskOf("打开深色主题", did(Move.Tap(5), display, on = switch("深色主题"), result = "深色主题: 关 → 开", risk = Risk.Edit)))
        assertEquals(listOf(Move.OpenApp("settings"), Move.Tap(target = "on")), moves(d))
    }

    @Test
    fun aStepOfTheOwnerEndsTheRoute() {
        val pay = page("shop", "收银台", "付款")
        val d = draft(taskOf("把购物车里的东西买了",
            did(Move.OpenApp("商城"), home, page("shop", "购物车", "结算")),
            did(Move.Tap(1), page("shop", "购物车", "结算"), pay, button("结算")),
            did(Move.HandOver("付款"), pay),
        ))!!
        assertEquals(Move.ReadList, moves(d).last())
        assertEquals(Risk.OwnerOnly, d.shortcut.risk)
        assertTrue(d.warnings.any { "付款" in it })
    }

    @Test
    fun aTapByPositionCannotBeRepeated() {
        val d = draft(taskOf("打开深色主题",
            did(Move.OpenApp("设置"), home, settings),
            did(Move.Tap(at = Point(0.5, 0.5)), settings, display),
        ))
        assertEquals(listOf(Move.OpenApp("设置"), Move.ReadList), moves(d))
    }

    @Test
    fun nothingToSaveFromAFailureOrFromNothing() {
        val ok = taskOf("打开深色主题", did(Move.OpenPage("设置/深色主题"), home, display))
        assertNull(draft(ok, Ending.NotDone("没找到")))
        assertNull(draft(ok, Ending.Stopped("已停下")))
        assertNull(draft(taskOf("你好")))
        assertNull(draft(taskOf("打开深色主题", did(Move.Tap(1), settings, worked = false))))
        // Nobody saw it work: the sentence is worth keeping, the way is not.
        val unsure = assertNotNull(draft(ok, Ending.Done("好像做好了", certain = false)))
        assertEquals(emptyList(), unsure.shortcut.routes)
        assertEquals("打开深色主题", unsure.shortcut.sentence)
        assertEquals(1, unsure.warnings.size)
    }

    @Test
    fun aRowWithoutItsOwnWordsIsNotGuessedByItsPlace() {
        val s = draft(taskOf("给王伟打电话",
            did(Move.OpenApp("电话"), home, page("dialer", "联系人")),
            did(Move.Tap(3), page("dialer", "联系人"), page("dialer", "王伟", "通话"), Selector(Role.Item, "王伟", nth = 1, at = Point(0.5, 0.4))),
        ))!!.shortcut
        val saved = s.routes.single().steps[1].selector!!
        assertEquals(0, saved.nth)
        assertNull(saved.at)
        assertEquals("打电话", s.name)
    }

    /** Any mixture of steps: no crash, the sentence says what was said, and nothing private in the way it went. */
    @Test
    fun randomTasksKeepTheSentenceWhole() {
        val random = kotlin.random.Random(11)
        val pages = listOf(home, settings, display, page("sms", "李娜", "button:发送"), page("sms", "对话"), page("", ""))
        val selectors = listOf(item("李娜，138 0013 8000"), item("李娜"), button("发送"), button(""), input("收件人"), input("短信"), switch("蓝牙"), item("26"), item("7"), null)
        val texts = listOf("李娜", "我到楼下了", "7", "30", "07:30", "5-2-1180", "", "{谁}", "完全没说过的话")
        fun <T> List<T>.any() = this[random.nextInt(size)]
        repeat(3_000) {
            val said = listOf("给李娜发短信说我到楼下了", "七点半提醒李娜", "打开蓝牙{真的}", "Text 李娜 at 7:30").any()
            val log = List(random.nextInt(1, 9)) {
                val move = listOf(Move.Tap(1), Move.Type(1, texts.any()), Move.Back, Move.Home, Move.Enter, Move.OpenApp("信息"), Move.Scroll(), Move.Wait(), Move.ReadList,
                    Move.OpenPage("时钟/新建闹钟", mapOf("时" to texts.any())), Move.HandOver("x"), Move.Ask("?")).any()
                did(move, pages.any(), pages.any(), selectors.any(), listOf("", "蓝牙: 关 → 开", "现在是 李娜").any(), Risk.entries.any(), worked = random.nextInt(5) > 0)
            }
            val task = taskOf(said, *log.toTypedArray())
            val s = draft(task)?.shortcut ?: return@repeat
            val filled = Blanks.fill(s.sentence, Blanks.values(s.blanks))!!
            assertTrue(filled.startsWith(said), "$filled / $said")
            assertTrue(s.risk >= task.log.filter { it.worked }.maxOf { it.risk })
            val route = s.routes.singleOrNull() ?: return@repeat
            assertTrue(route.steps.dropLast(1).none { it.move == Move.ReadList })
            assertFalse(route.steps.any { st -> st.templates().any { "138" in it || "1180" in it } }, route.toString())
        }
    }

    @Test
    fun namesAreShortAndHoldNoValues() {
        fun zh(s: String) = Naming.name(s, Lang.Zh)
        fun en(s: String) = Naming.name(s, Lang.En)
        assertEquals("打开深色主题", zh("请帮我打开深色主题"))
        assertEquals("叫我起床", zh("明天{几点}叫我起床"))
        assertEquals("打车去", zh("帮我打车去{什么}"))
        assertEquals("我的捷径", zh("{什么}"))
        assertEquals("Turn on dark theme", en("please turn on dark theme"))
        assertEquals("Set an alarm", en("Set an alarm for {time}"))
        assertEquals("Start a timer", en("Start a timer for {how long}, then tell me"))
        assertEquals("Text someone", en("Text {who} that {what}"))
        assertEquals("Add milk", en("Add milk to {list}"))
        assertTrue(en("Open the settings app and look for the page with the longest name").length <= 26)
        assertEquals("⏱️", Naming.icon("倒计时{多久}"))
        assertEquals("⚡", Naming.icon("{什么}"))
    }

    @Test
    fun theHandOffStepNeedsNoPage() {
        val d = draft(taskOf("看看还剩多少电", did(Move.OpenPage("设置/电池"), home, page("settings", "电池")), did(Move.ReadList, page("settings", "电池"))))!!
        assertEquals(PageMark(""), d.shortcut.routes.single().steps.last().on)
        assertContains(d.warnings.single(), "看了页面")
    }
}
