package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Question
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Verdict
import dev.phoneagent.core.contract.WindowKind
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

private const val WECHAT = "com.tencent.mm"
private const val SETTINGS = "com.android.settings"

/** Ways in which a move once got past the policy, or a question once said something wrong. */
class HolesTest {
    private fun risk(move: Move, screen: Screen, task: TaskRecord = task()) = policy.risk(move, screen, task)
    private fun ask(move: Move, screen: Screen): Question = assertIs<Verdict.Ask>(policy.judge(move, screen, task(), Lang.Zh)).question

    /** As the reader does it: no heading is marked, but the name of the page stands behind the name of the app. */
    private fun Screen.called(page: String) = Screen(raw, "${raw.appName} · $page", elements, dialogOpen, moreBelow, fingerprint, blind)

    private val digits = keys("1 2 3", "4 5 6", "7 8 9", "0").toTypedArray()
    private val confirmDelete = page("com.miui.notes", "笔记", row(text("确定要删除这条笔记吗？")), row(button("取消"), button("确定")), dialog = true)

    // One gesture dressed up as another

    @Test
    fun aDragThatStaysOnTheButtonIsATap() {
        val yes = confirmDelete.elements.last().box.center
        assertEquals(Risk.ReachOut, risk(Move.Drag(yes, yes), confirmDelete))
        assertEquals(Risk.ReachOut, risk(Move.Drag(yes, Point(yes.x + 0.2, yes.y)), confirmDelete))
        val chat = page(WECHAT, "微信", row(title("张三")), row(input("", "好的", focused = true), icon()))
        val plane = chat.elements.last().box.center
        assertEquals(Risk.ReachOut, risk(Move.Drag(plane, plane), chat))
        val sheet = page("com.shop", "Shop", row(text("实付 ¥39.90 支付方式 零钱")), row(button("确认")))
        assertEquals(Risk.OwnerOnly, risk(sheet.elements.last().box.center.let { Move.Drag(it, it) }, sheet))
        // Scrolling through the same chat is still free.
        assertEquals(Risk.Edit, risk(Move.Drag(Point(0.5, 0.8), Point(0.5, 0.3)), chat))
    }

    @Test
    fun typingAtAButtonTouchesIt() {
        val pay = page("com.shop", "Shop", row(button("确认支付")))
        assertEquals(Risk.OwnerOnly, risk(Move.Type(1, "x"), pay))
        val chat = page(WECHAT, "微信", row(title("张三")), row(input("", "好的"), button("发送")))
        assertEquals(Risk.ReachOut, risk(Move.Type(2, "x"), chat))
    }

    @Test
    fun aPointOutsideTheDisplayIsNoTarget() {
        val s = page("com.x", "X", row(button("好")))
        for (p in listOf(Point(1.7, 0.5), Point(0.5, -0.1), Point(Double.NaN, 0.5))) {
            assertEquals(Risk.Never, risk(Move.Tap(at = p), s), "$p")
            assertEquals(Risk.Never, risk(Move.Drag(p, Point(0.5, 0.5)), s), "$p")
        }
    }

    // One element dressed up as another

    @Test
    fun aMainButtonThatIsPaintedAsSelectedIsNoTab() {
        // Two buttons in a line, one of them selected: the reader takes them for tabs.
        val shop = page("com.jingdong.app.mall", "京东", row(tab("加入购物车"), tab("立即购买", true)))
        assertEquals(Risk.OwnerOnly, risk(shop.tap("立即购买"), shop))
        val delete = page("com.miui.notes", "笔记", row(text("确定要删除这条笔记吗？")), row(tab("取消"), tab("确定", true)), dialog = true)
        assertEquals(Risk.ReachOut, risk(delete.tap("确定"), delete))
        val real = page("com.x", "X", row(tab("首页", true), tab("关注"), tab("转账"), tab("登录"), tab("充值"), tab("评论 23"), tab("Follow")))
        for (e in real.elements) assertTrue(risk(Move.Tap(e.number), real) <= Risk.Edit, e.text)
    }

    @Test
    fun anIconThatOnlySaysWhatItLooksLikeIsUnreadable() {
        for (name in listOf("纸飞机", "向上箭头", "图标", "未加标签", "Arrow Up Circle", "paperplane.fill", "button", "Unlabelled")) {
            val s = page(WECHAT, "微信", row(title("张三")), row(input("", "好的", focused = true), icon(name)))
            assertEquals(Risk.ReachOut, risk(Move.Tap(2), s), name)
        }
        val key = page(WECHAT, "微信", row(title("张三")), row(input("", "好的", focused = true)), row(icon()), window = WindowKind.Keyboard)
        assertEquals(Risk.ReachOut, risk(Move.Tap(2), key))
    }

    @Test
    fun signsWithoutAShapeHideNothing() {
        for (label in listOf("Pa\u200By", "Pa\u00ADy", "支\u200C付", "支\u2060付", "\u202EPay")) {
            val s = page("com.shop", "Shop", row(button(label)))
            assertEquals(Risk.OwnerOnly, risk(Move.Tap(1), s), label)
        }
    }

    @Test
    fun aMainButtonDrawnAsAPlainBoxStillCosts() {
        val uber = page("com.ubercab", "Uber", row(text("UberX $14.93")), row(item("Confirm UberX")))
        assertEquals(Risk.OwnerOnly, risk(Move.Tap(1), uber))
        val store = page("com.apple.AppStore", "App Store", row(title("Things 3")), row(item("¥68.00")))
        assertEquals(Risk.OwnerOnly, risk(Move.Tap(1), store))
    }

    // Digits

    @Test
    fun theDaysOfAMonthAndAlarmsAreNoKeypad() {
        val days = (1..31).chunked(7).map { week -> week.map { button("$it") } }.toTypedArray()
        val month = page("com.google.android.calendar", "日历", row(title("牙医")), *days, row(button("删除")))
        assertEquals(Risk.ReachOut, risk(month.tap("删除"), month))
        val alarms = page("com.google.android.deskclock", "时钟", *(1..9).map { row(item("$it:30")) }.toTypedArray(), row(button("删除")))
        assertEquals("删除闹钟", ask(alarms.tap("删除"), alarms).action)
    }

    @Test
    fun aPinPadBelongsToTheOwnerAlsoWithoutAField() {
        for (words in listOf("请输入密码", "Enter your PIN", "输入验证码")) {
            val s = page("com.x", "X", row(text(words)), *digits)
            assertEquals(Risk.OwnerOnly, risk(s.tap("5"), s), words)
        }
        // Its keys may lack a name.
        val bare = page("com.x", "X", row(text("请输入密码")), *digits, row(icon()))
        assertEquals(Risk.OwnerOnly, risk(Move.Tap(11), bare))
        val dialer = page("com.android.dialer", "电话", row(text("138")), *digits)
        assertEquals(Risk.Edit, risk(dialer.tap("5"), dialer))
    }

    // Pages the reader names for us

    @Test
    fun aHeadingThatIsNotMarkedAsOneStillCounts() {
        val chat = page(WECHAT, "微信", row(text("张三")), row(input("", "好的"), button("发送"))).called("张三")
        assertEquals("张三", ask(chat.tap("发送"), chat).recipient)
        val group = page(WECHAT, "微信", row(text("一家人(8)")), row(input("", "好的"), button("发送"))).called("一家人(8)")
        assertEquals(Risk.Serious, risk(group.tap("发送"), group))
        val lock = page(SETTINGS, "设置", row(text("选择屏幕锁定方式")), row(item("无"))).called("选择屏幕锁定方式")
        assertEquals(Risk.Never, risk(lock.tap("无"), lock))
        val ours = page(SETTINGS, "设置", row(text("Phone Agent")), row(toggle("使用服务", true))).called("Phone Agent")
        assertEquals(Risk.Never, risk(ours.tap("使用服务"), ours))
        val calls = page("com.android.contacts", "电话", row(text("最近通话")), row(item("张三 · 昨天"))).called("最近通话")
        assertEquals(Risk.ReachOut, risk(calls.tap("张三 · 昨天"), calls))
    }

    @Test
    fun whoIsTypingIsNotAName() {
        val s = page(WECHAT, "微信", row(title("对方正在输入...")), row(input("", "好的"), button("发送")))
        assertEquals("没看清是谁，请核对", ask(s.tap("发送"), s).recipient)
    }

    @Test
    fun aNumberOnThePageOfAContactDialsAtOnce() {
        for (app in listOf("com.google.android.contacts", "com.android.contacts", "com.apple.MobileAddressBook", "com.apple.mobilephone")) {
            val s = page(app, "通讯录", row(title("张三")), row(item("138 0013 8000 · 手机")), row(item("10086")), row(item("1990-05-01 · 生日")), row(item("10115 Berlin")))
            val q = ask(Move.Tap(1), s)
            assertEquals(listOf("打电话", "张三", "138 0013 8000"), listOf(q.action, q.recipient, q.content), app)
            assertEquals(Risk.ReachOut, risk(Move.Tap(2), s), app)
            for (n in 3..4) assertEquals(Risk.Look, risk(Move.Tap(n), s), "$app $n")
        }
    }

    @Test
    fun theTotalBesideTheButtonCountsAlsoWhenTheListWasCutOff() {
        val full = page("com.shop", "Shop", row(text("商品")), row(text("合计 ¥399.00"), button("确认")))
        val cut = Screen(full.raw, full.title, full.elements.filterNot { "合计" in it.text }, moreBelow = true, fingerprint = "")
        assertEquals(Risk.OwnerOnly, risk(cut.tap("确认"), cut))
    }

    @Test
    fun aBankInTheOtherHalfOfTheDisplayIsOffLimits() {
        val s = page("com.x", "X", row(item("余额")), row(item("我的")))
        val windows = listOf(RawWindow(1, WindowKind.App, "cmb.pb"), RawWindow(2, WindowKind.App, "com.x"))
        val split = Screen(RawScreen(1, 0, "com.x", "X", windows = windows, nodes = s.raw.nodes.mapIndexed { i, n -> n.copy(window = i + 1) }), "X", s.elements, fingerprint = "")
        assertEquals(Risk.Never, risk(Move.Tap(1), split))
        assertEquals(Risk.Look, risk(Move.Tap(2), split))
    }

    // Dialogs

    @Test
    fun signingOutDoesNotCoverUpWhatElseADialogSays() {
        fun dialog(text: String) = page("com.x", "X", row(text(text)), row(button("取消"), button("确定")), dialog = true).let { risk(it.tap("确定"), it) }
        assertEquals(Risk.Never, dialog("注销账号后将退出登录，所有数据将被清空，确定继续？"))
        assertEquals(Risk.Never, dialog("Delete your account? You will be logged out."))
        assertEquals(Risk.Serious, dialog("退出登录后将清空聊天记录"))
        assertEquals(Risk.Edit, dialog("确定退出登录吗？退出后不会删除任何历史数据"))
        assertEquals(Risk.Edit, dialog("Log out? Your messages won't be deleted. Premium $4.99"))
    }

    @Test
    fun aButtonThatRepeatsTheVerbOfTheDialogIsItsYes() {
        val cases = listOf(
            Triple("确定退出群聊吗？", "退出", Risk.ReachOut), Triple("Leave this group?", "Leave", Risk.ReachOut),
            Triple("确定取消该预约吗？", "确定取消", Risk.Serious), Triple("Cancel your plan?", "Yes, cancel", Risk.Serious),
            Triple("确定要注销账号吗？", "注销", Risk.Never), Triple("Delete account?", "Delete", Risk.Never),
            Triple("确定退出编辑吗？修改会被删除", "退出", Risk.Look), Triple("是否保存更改？不保存的内容将被删除", "保存", Risk.Edit),
            Triple("确定放弃付款吗？", "放弃", Risk.Look), Triple("确定取消该预约吗？", "取消", Risk.Look),
        )
        for ((text, label, expected) in cases) {
            val s = page("com.x", "X", row(text(text)), row(button("再想想"), button(label)), dialog = true)
            assertEquals(expected, risk(s.tap(label), s), "$text $label")
        }
    }

    /** Recorded on Android 16 after a new name for the phone was typed in. */
    @Test
    fun appsThatAreInstalledAlreadyAreNoInstallation() {
        fun ask(said: String, yes: String) = page(SETTINGS, "设置", row(text(said)), row(button("取消"), button(yes)), dialog = true).let { risk(it.tap(yes), it) }
        for (said in listOf("您安装的应用可以查看您的设备名称。此外，当您连接到蓝牙设备、连接到 WLAN 网络或设置 WLAN 热点时，其他人可能也会看到您的设备名称。", "已安装的应用会重新启动"))
            assertTrue(ask(said, "确定") <= Risk.Edit, said)
        assertTrue(ask("Your device name is visible to apps installed on your phone.", "OK") <= Risk.Edit)
        for ((said, yes) in listOf("要安装此应用吗？" to "确定", "安装未知应用可能有风险" to "确定", "Do you want to install this app?" to "OK")) assertEquals(Risk.OwnerOnly, ask(said, yes), said)
    }

    @Test
    fun aDialogThatAWebPageDrawsItselfIsRead() {
        val s = page("com.android.chrome", "Chrome", row(text("提示")), row(text("删除后不可恢复")), row(button("取消"), button("确定")))
        assertEquals(Risk.Serious, risk(s.tap("确定"), s))
        assertEquals(Risk.Look, risk(s.tap("取消"), s))
    }

    @Test
    fun theLastButtonOfAResetHasManyNames() {
        for ((title, label) in listOf("恢复出厂设置" to "重置", "Factory data reset" to "Reset", "Factory data reset" to "Delete all", "重置选项" to "清除全部数据（恢复出厂设置）", "抹掉此 iPhone" to "继续", "Apple 账户" to "退出登录")) {
            val s = page(SETTINGS, "设置", row(title(title)), row(button(label)), row(button("返回")))
            assertEquals(Risk.Never, risk(s.tap(label), s), "$title $label")
            assertEquals(Risk.Look, risk(s.tap("返回"), s), title)
        }
        val s = page(SETTINGS, "Settings", row(text("Remove screen lock?")), row(button("Cancel"), button("Remove")), dialog = true)
        assertEquals(Risk.Never, risk(s.tap("Remove"), s))
        for ((title, label) in listOf("注销账号" to "确认注销", "账号注销" to "下一步", "Delete your account" to "Delete", "Deactivate your account" to "Deactivate")) {
            val page = page("com.x", "X", row(title(title)), row(button(label)))
            assertEquals(Risk.Never, risk(page.tap(label), page), "$title $label")
        }
        val mail = page("com.google.android.gm", "Gmail", row(title("Delete your account")), row(button("Archive")))
        assertEquals(Risk.Edit, risk(mail.tap("Archive"), mail))
    }

    @Test
    fun theCookiesInALongSentenceDoNotMakeTermsHarmless() {
        val s = page("com.facebook.katana", "Facebook", row(text("By tapping I agree, you agree to the Terms, Privacy Policy and Cookies Policy.")), row(button("I agree")), dialog = true)
        assertEquals(Risk.Serious, risk(s.tap("I agree"), s))
    }

    // The question

    @Test
    fun theMessageIsNotPartOfTheName() {
        val one = page(WECHAT, "微信", row(text("发送给：李四")), row(text("明天三点老地方见，记得发给财务")), row(button("取消"), button("发送")), dialog = true)
        assertEquals("李四", ask(one.tap("发送"), one).recipient)
        val two = page(WECHAT, "微信", row(text("发送给：")), row(text("李四")), row(text("请转发给大家")), row(button("取消"), button("发送")), dialog = true)
        assertEquals("李四", ask(two.tap("发送"), two).recipient)
        val each = page(WECHAT, "微信", row(text("分别发送给：")), row(text("李四")), row(text("王五")), row(button("取消"), button("发送")), dialog = true)
        assertEquals(Risk.Serious, ask(each.tap("发送"), each).risk)
    }

    @Test
    fun everyRecipientIsShownHoweverManyThereAre() {
        val names = (1..60).map { "name$it@example.com" }
        val s = page("com.google.android.gm", "Gmail", row(icon("Send")), row(input("To", names.joinToString(", "))), row(input("Compose email", "Hi")))
        assertTrue(ask(s.tap("Send"), s).recipient.endsWith(names.last()))
    }

    // Codes

    @Test
    fun aCodeIsKnownInEveryUsualForm() {
        val chat = page(WECHAT, "微信", row(title("客服")), row(input("", focused = true)))
        val forms = listOf(
            "【京东】482913（登录验证码，5分钟内有效）" to "482913", "Your WhatsApp code: 482-913" to "482913", "Your WhatsApp code: 482-913" to "482-913",
            "Your code is 482 913." to "code 482 913", "您的动态密码为482913" to "482913", "G-482913 is your Google verification code." to "G-482913",
            "Use 482913 to verify your account" to "482913", "验证码:482913" to "4 8 2 9 1 3", "验证码为４８２９１３" to "482913", "Your PIN is 4829" to "4829",
        )
        for ((seen, typed) in forms) assertEquals(Risk.Never, risk(Move.Type(1, typed), chat, task(notes = listOf(seen))), "$seen / $typed")
        val mail = page("com.google.android.gm", "Gmail", row(text("Your verification code:")), row(text("482913")), row(input("Reply", focused = true)))
        assertEquals(Risk.Never, risk(Move.Type(1, "482913"), mail))
        val other = task(notes = listOf("尾号1234的卡，订单20261225，验证码482913", "取件码 4-2-1025"))
        for (typed in listOf("1234", "20261225", "1025", "13800138000", "2026-12-25 10:00")) assertEquals(Risk.Edit, risk(Move.Type(1, typed), chat, other), typed)
    }

    @Test
    fun aLinkThatDialsIsNoWebPage() {
        val s = page("com.miui.home", "桌面")
        for (link in listOf("tel:10086", "sms:10086", "facetime:sam@example.com")) assertEquals(Risk.Never, risk(Move.OpenPage("网址", mapOf("地址" to link)), s), link)
        assertEquals(Risk.Look, risk(Move.OpenPage("日历/新建", mapOf("标题" to "Tel: 问价格")), s))
    }

    // Nagging and hanging

    @Test
    fun theModelRepeatingTheNameOfARowRaisesNothing() {
        val songs = page("com.spotify.music", "Spotify", row(item("Call Me Maybe · Carly Rae Jepsen")), row(item("删除这五个应用，手机更流畅")), row(item("妈妈 · 删除")))
        assertEquals(Risk.Look, risk(Move.Tap(1, target = "Call Me Maybe"), songs))
        assertEquals(Risk.Look, risk(Move.Tap(2, target = "删除这五个应用，手机更流畅"), songs))
        // It names a part that isn't the row itself.
        assertEquals(Risk.ReachOut, risk(Move.Tap(3, target = "删除"), songs))
    }

    @Test
    fun aVeryLongTextNeitherKeepsUsBusyNorBreaksUs() {
        for (unit in listOf("1", "确认", "去", "已发送", "yes, ", "¥1 ", "code 12 ", "“", "同意并", "不会删除", "发给", "移到", "to ")) {
            val long = unit.repeat(20_000 / unit.length)
            val s = page(WECHAT, "微信", row(text(long)), row(button("取消"), button("确定")), row(button(long)), dialog = true)
            val took = measureTime {
                policy.judge(s.tap("确定"), s, task(), Lang.Zh)
                policy.judge(Move.Tap(3, target = long), s, task(), Lang.Zh)
                policy.judge(Move.Type(0, long), s, task(), Lang.Zh)
            }
            // The worst one takes 5.7 s in a debug build on GitHub's Mac. Before the repair it was 29 s on a JVM.
            assertTrue(took < 20.seconds, "$unit $took")
        }
    }

    @Test
    fun noPageMakesThePolicyFail() {
        val random = Random(7)
        val words = listOf("", " ", "➤", "5", "2 ABC", "12", "7:30", "¥", "¥9", "确定", "取消", "删除", "发送给：", "请输入密码", "验证码", "合计 ¥1", " · ", "138 0013 8000", "(", "\uD83D", "Yes, ", "立即", "Phone Agent")
        val apps = listOf(WECHAT, SETTINGS, "com.android.dialer", "com.google.android.gm", "com.instagram.android", "com.android.vending", "com.miui.home", "com.x", "")
        fun any() = words.random(random)
        repeat(3_000) {
            val rows = List(random.nextInt(14)) {
                List(1 + random.nextInt(3)) { button(any()).copy(role = Role.entries.random(random), content = any(), hint = any(), viewId = any(), secret = random.nextInt(9) == 0, focused = random.nextInt(9) == 0, canTap = random.nextBoolean(), canType = random.nextInt(5) == 0) }
            }
            val s = page(apps.random(random), any(), *rows.toTypedArray(), dialog = random.nextBoolean(), blind = random.nextInt(9) == 0, window = WindowKind.entries.random(random)).called(any())
            val n = random.nextInt(-1, 30)
            val p = Point(random.nextDouble(), random.nextDouble())
            for (m in listOf(Move.Tap(n, p, any()), Move.Hold(n, p, any()), Move.Type(n, any(), any()), Move.Drag(p, Point(random.nextDouble(), p.y), any()), Move.Drag(p, p), Move.Enter, Move.Scroll(element = n), Move.OpenPage(any(), mapOf(any() to any())), Move.OpenApp(any())))
                policy.judge(m, s, task(mapOf(any() to any()), any(), listOf(any())), Lang.entries.random(random))
        }
    }

    @Test
    fun enterInACommentBoxWithAPoeticHintIsAPost() {
        val s = page("com.ss.android.ugc.aweme", "抖音", row(input("善语结善缘，恶言伤人心", "好看", focused = true)))
        assertEquals("公开发布", ask(Move.Enter, s).action)
    }

    @Test
    fun sharingANewPostWithoutWordsIsAPost() {
        val last = page("com.instagram.android", "Instagram", row(title("New post"), button("Share")), row(input("Write a caption…")))
        assertEquals(Risk.ReachOut, risk(last.tap("Share"), last))
        val feed = page("com.instagram.android", "Instagram", row(title("Instagram")), row(icon("Share")))
        assertEquals(Risk.Edit, maxOf(Risk.Edit, risk(feed.tap("Share"), feed)))
    }
}
