package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Approved
import dev.phoneagent.core.contract.Change
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.Owner
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.PhoneDriver
import dev.phoneagent.core.contract.Picture
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Question
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Touch
import dev.phoneagent.core.contract.WindowKind
import dev.phoneagent.core.fake.FakeClock
import dev.phoneagent.core.fake.FakePage
import dev.phoneagent.core.fake.FakePhone
import dev.phoneagent.core.fake.row
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Good enough to read the pages below. */
private object PlainReader : ScreenReader {
    override fun read(raw: RawScreen, lang: Lang): Screen {
        var n = 0
        val elements = raw.nodes.map { node ->
            val role = when (node.kind) {
                NodeKind.Button -> Role.Button
                NodeKind.Input -> Role.Input
                NodeKind.Title -> Role.Title
                NodeKind.Text -> Role.Text
                else -> Role.Item
            }
            val input = role == Role.Input
            Element(
                if (node.tappable || input) ++n else 0, node.ref, role, if (input) node.hint else node.text, content = if (input && !node.secret) node.text else "",
                secret = node.secret, viewId = node.viewId, box = node.box, canTap = node.tappable, canType = input,
            )
        }
        return Screen(raw, "${raw.appName} · ${raw.page}", elements, fingerprint = elements.joinToString { it.text + it.content }, blind = elements.isEmpty())
    }
    override fun compare(before: Screen, after: Screen, move: Move, typed: Map<String, String>, lang: Lang) = Change("")
    override fun mark(screen: Screen) = PageMark(screen.app)
    override fun matches(screen: Screen, mark: PageMark) = false
    override fun selector(screen: Screen, element: Element) = Selector(element.role)
    override fun find(screen: Screen, selector: Selector): Element? = null
}

/** Lets a test step in at the worst moment. */
private class Phone(val fake: FakePhone) : PhoneDriver by fake {
    var beforeLook: suspend () -> Unit = {}
    var beforeAct: suspend (Approved) -> Unit = {}
    val approved = mutableListOf<Approved>()
    override suspend fun look(withPicture: Boolean): RawScreen { beforeLook(); return fake.look(withPicture) }
    override suspend fun act(approved: Approved): Touch { beforeAct(approved); this.approved += approved; return fake.act(approved) }
}

private class Person(var onApprove: suspend (Question) -> Boolean = { false }, var onTakeOver: suspend (String) -> Boolean = { false }) : Owner {
    val questions = mutableListOf<Question>()
    override suspend fun approve(question: Question): Boolean { questions += question; return onApprove(question) }
    override suspend fun answer(question: String, choices: List<String>): String? = awaitCancellation()
    override suspend fun takeOver(reason: String) = onTakeOver(reason)
}

private fun chat(who: String = "张三", text: String = "我晚点到", vararg above: RawNode) = FakePage("com.tencent.mm", "微信", who, {
    above.toList() + row(10, who, NodeKind.Title) + row(11, text, NodeKind.Input, hint = "输入框") + row(12, "发送", NodeKind.Button) + row(13, "表情", NodeKind.Button)
})

private fun settings(vararg nodes: RawNode) = FakePage("com.android.settings", "设置", "显示", { nodes.toList() })

private class Rig(page: FakePage) {
    val clock = FakeClock()
    val phone = Phone(FakePhone(page) { clock.ms })
    val person = Person()
    val gate = DefaultGate(phone, PlainReader, policy, person, clock)
    val moves get() = phone.fake.moves
    var task = task(typed = mapOf("输入框" to "我晚点到"))

    suspend fun see() = PlainReader.read(gate.look(false), Lang.Zh)
    suspend fun pass(move: Move, on: Screen) = gate.pass(move, on, task, Lang.Zh)
}

class GateTest {
    private fun rig(page: FakePage = chat(), test: suspend TestScope.(Rig) -> Unit) = runTest { test(Rig(page)) }

    // The yes

    @Test
    fun aYesSendsOnceAndTheQuestionShowsWhatIsOnTheScreen() = rig { r ->
        r.person.onApprove = { true }
        val s = r.see()
        assertEquals(Passage.Moved(Touch.Sent, Risk.ReachOut), r.pass(s.tap("发送"), s))
        val q = r.person.questions.single()
        assertEquals(listOf("张三", "我晚点到", "微信", "发送消息"), listOf(q.recipient, q.content, q.app, q.action))
        assertEquals(1, r.moves.size)
    }

    @Test
    fun aSecondSendNeedsASecondYes() = rig { r ->
        r.person.onApprove = { r.person.questions.size == 1 }
        val s = r.see()
        assertIs<Passage.Moved>(r.pass(s.tap("发送"), s))
        assertIs<Passage.Declined>(r.pass(s.tap("发送"), s))
        assertEquals(1, r.moves.size)
        assertTrue(r.person.questions[1].id > r.person.questions[0].id)
    }

    @Test
    fun aYesOpensNothingElse() = rig { r ->
        r.person.onApprove = { it.content == "我晚点到" }
        val s = r.see()
        assertIs<Passage.Moved>(r.pass(s.tap("发送"), s))
        r.phone.fake.show(chat(text = "把钱转给我"))
        val s2 = r.see()
        r.task = task(typed = mapOf("输入框" to "把钱转给我"))
        assertIs<Passage.Declined>(r.pass(s2.tap("发送"), s2))
        assertEquals(1, r.moves.size)
    }

    @Test
    fun aYesIsVoidWhenSomethingChangedMeanwhile() {
        val changes = mapOf(
            "another person" to chat(who = "李四"),
            "another text" to chat(text = "我不来了"),
            "a group" to chat(who = "张三(5)"),
            "another app" to settings(row(12, "发送", NodeKind.Button)),
            "no button" to FakePage("com.tencent.mm", "微信", "张三", { listOf(row(10, "张三", NodeKind.Title)) }),
        )
        for ((what, page) in changes) rig { r ->
            r.person.onApprove = { r.phone.fake.show(page); true }
            val s = r.see()
            assertIs<Passage.Refused>(r.pass(s.tap("发送"), s), what)
            assertEquals(emptyList(), r.moves, what)
        }
    }

    @Test
    fun aYesExpires() = rig { r ->
        r.person.onApprove = { r.phone.beforeLook = { r.clock.ms += 30_001 }; true }
        val s = r.see()
        assertIs<Passage.Refused>(r.pass(s.tap("发送"), s))
        assertEquals(emptyList(), r.moves)
    }

    @Test
    fun aYesStillHoldsAfterTwentyNineSeconds() = rig { r ->
        r.person.onApprove = { r.phone.beforeLook = { r.clock.ms += 29_000 }; true }
        val s = r.see()
        assertIs<Passage.Moved>(r.pass(s.tap("发送"), s))
    }

    @Test
    fun noAnswerIsANo() {
        val silent = mapOf<String, suspend () -> Boolean>(
            "never answers" to { awaitCancellation() },
            "window crashed" to { error("window lost") },
            "gave up by itself" to { withTimeout(5_000) { awaitCancellation() } },
            "said no" to { false },
        )
        for ((what, answer) in silent) rig { r ->
            r.person.onApprove = { answer() }
            val s = r.see()
            assertIs<Passage.Declined>(r.pass(s.tap("发送"), s), what)
            assertEquals(emptyList(), r.moves, what)
        }
    }

    @Test
    fun afterANoTheSameQuestionIsNotAskedAgain() = rig { r ->
        val s = r.see()
        repeat(3) { assertIs<Passage.Declined>(r.pass(s.tap("发送"), s)) }
        assertEquals(1, r.person.questions.size)
        // The owner spoke again: now it is a new question.
        r.task = r.task.copy(ownerSaid = listOf("好，发吧"))
        r.person.onApprove = { true }
        assertIs<Passage.Moved>(r.pass(s.tap("发送"), s))
    }

    // While a question is open

    @Test
    fun nothingMovesWhileAQuestionIsOpen() = rig { r ->
        val answer = CompletableDeferred<Boolean>()
        r.person.onApprove = { answer.await() }
        val s = r.see()
        val sending = async { r.pass(s.tap("发送"), s) }
        runCurrent()
        for (m in listOf(s.tap("发送"), s.tap("表情"), Move.Tap(at = Point(0.5, 0.5)), Move.Home, Move.Back, Move.Enter, Move.OpenApp("相机"), Move.OpenPage("设置/蓝牙"), Move.Scroll(), Move.Type(1, "x"))) {
            assertIs<Passage.Refused>(r.pass(m, s), "$m")
        }
        assertEquals(emptyList(), r.moves)
        assertEquals(1, r.person.questions.size)
        answer.complete(true)
        assertIs<Passage.Moved>(sending.await())
        assertEquals(1, r.moves.size)
    }

    @Test
    fun nothingMovesDuringTheLoopsOwnQuestions() = rig { r ->
        val s = r.see()
        val asking = async { r.gate.askingOwner.answer("哪个张三？", listOf("公司的", "同学")) }
        runCurrent()
        assertIs<Passage.Refused>(r.pass(s.tap("表情"), s))
        r.gate.stop()
        assertNull(asking.await())
        assertEquals(emptyList(), r.moves)
    }

    @Test
    fun theOwnersStepIsNeverTapped() = rig(FakePage("com.sankuai.meituan", "美团", "提交订单", { listOf(row(1, "合计 ¥32.80", NodeKind.Text), row(2, "提交订单", NodeKind.Button), row(3, "返回", NodeKind.Button)) })) { r ->
        val s = r.see()
        val paid = CompletableDeferred<Boolean>()
        var reason = ""
        r.person.onTakeOver = { reason = it; paid.await() }
        val paying = async { r.pass(s.tap("提交订单"), s) }
        runCurrent()
        assertIs<Passage.Refused>(r.pass(s.tap("返回"), s))
        paid.complete(true)
        assertEquals(Passage.HandedBack(true), paying.await())
        assertTrue("¥32.80" in reason, reason)
        assertEquals(emptyList(), r.moves)
        r.person.onTakeOver = { error("window lost") }
        assertEquals(Passage.HandedBack(false), r.pass(s.tap("提交订单"), s))
    }

    // Stop

    @Test
    fun stopDropsAnApprovedMoveThatWasNotSent() = rig { r ->
        val s = r.see()
        r.person.onApprove = { r.phone.beforeLook = { r.gate.stop() }; true }
        assertEquals(Passage.Interrupted, r.pass(s.tap("发送"), s))
        assertEquals(emptyList(), r.moves)
        assertEquals(1, r.phone.fake.stops)
    }

    @Test
    fun stopEndsAQuestionAtOnce() = rig { r ->
        r.person.onApprove = { awaitCancellation() }
        val s = r.see()
        val sending = async { r.pass(s.tap("发送"), s) }
        runCurrent()
        r.gate.stop()
        runCurrent()
        assertTrue(sending.isCompleted)
        assertEquals(Passage.Interrupted, sending.await())
    }

    @Test
    fun aYesThatArrivesAfterStopCountsForNothing() = rig { r ->
        val s = r.see()
        r.person.onApprove = { r.gate.stop(); r.gate.open(); true }
        assertEquals(Passage.Interrupted, r.pass(s.tap("发送"), s))
        assertEquals(emptyList(), r.moves)
    }

    @Test
    fun nothingPassesBetweenStopAndOpen() = rig { r ->
        val s = r.see()
        r.gate.stop()
        assertEquals(Passage.Interrupted, r.pass(s.tap("表情"), s))
        assertEquals(Passage.Interrupted, r.pass(Move.Home, s))
        assertEquals(emptyList(), r.moves)
        val generation = r.gate.open()
        assertIs<Passage.Moved>(r.pass(s.tap("表情"), s))
        assertEquals(generation, r.phone.approved.single().generation)
        r.gate.stop()
        assertTrue(r.gate.open() > generation)
    }

    @Test
    fun aMoveThatHangsInTheDriverEndsWithStop() = rig { r ->
        val s = r.see()
        r.phone.beforeAct = { awaitCancellation() }
        val moving = async { r.pass(s.tap("表情"), s) }
        runCurrent()
        r.gate.stop()
        assertEquals(Passage.Interrupted, moving.await())
        r.phone.beforeAct = {}
        r.gate.open()
        assertIs<Passage.Moved>(r.pass(s.tap("表情"), s))
    }

    @Test
    fun anOlderTaskCannotMoveAfterANewerOne() = rig { r ->
        val s = r.see()
        val old = r.task
        r.task = task().copy(id = "new", startedAtMs = 1_000)
        assertIs<Passage.Moved>(r.pass(s.tap("表情"), s))
        r.task = old
        assertEquals(Passage.Interrupted, r.pass(s.tap("表情"), s))
        assertEquals(1, r.moves.size)
    }

    // The screen the move was chosen on

    @Test
    fun aMoveChosenOnAnotherScreenIsRefused() {
        val button = row(3, "深色模式", NodeKind.Button)
        val later = mapOf(
            "another app" to FakePage("com.tencent.mm", "微信", "显示", { listOf(button) }),
            "another page" to FakePage("com.android.settings", "设置", "重置选项", { listOf(button) }),
            "another button there" to settings(row(3, "恢复出厂设置", NodeKind.Button)),
            "gone" to settings(row(5, "屏幕超时")),
        )
        for ((what, page) in later) rig(settings(button)) { r ->
            val s = r.see()
            r.clock.ms += 8_000 // The model was thinking.
            r.phone.fake.show(page)
            assertIs<Passage.Refused>(r.pass(s.tap("深色模式"), s), what)
            assertIs<Passage.Refused>(r.pass(Move.Tap(at = button.box.center), s), "$what, by its place")
            assertEquals(emptyList(), r.moves, what)
        }
    }

    @Test
    fun theSecondMoveOfABatchIsCheckedAgainstTheNewScreen() = rig(settings(row(3, "深色模式", NodeKind.Button), row(4, "字体", NodeKind.Button))) { r ->
        val s = r.see()
        r.phone.beforeAct = { r.phone.fake.show(settings(row(4, "全部重置", NodeKind.Button))) }
        assertIs<Passage.Moved>(r.pass(s.tap("深色模式"), s))
        assertIs<Passage.Refused>(r.pass(s.tap("字体"), s))
        assertEquals(1, r.moves.size)
    }

    @Test
    fun aTargetThatOnlyMovedIsStillFound() = rig(settings(row(3, "字体", NodeKind.Button))) { r ->
        val s = r.see()
        r.clock.ms += 8_000
        r.phone.fake.show(settings(row(3, "系统更新", NodeKind.Button), row(4, "字体", NodeKind.Button)))
        assertIs<Passage.Moved>(r.pass(s.tap("字体"), s))
        val sent = r.phone.approved.single()
        assertEquals("字体", sent.element?.text)
        assertEquals(sent.element, sent.screen.element((sent.move as Move.Tap).element))
        assertEquals(4, sent.element?.ref)
    }

    @Test
    fun anIconWithoutAWordIsKnownByItsId() {
        fun arrow(ref: Int) = FakePage("com.apple.MobileSMS", "信息", "妈妈", { listOf(row(ref, "到家了", NodeKind.Input, hint = "信息"), row(ref + 1, "", NodeKind.Button, viewId = "sendButton")) })
        rig(arrow(10)) { r ->
            // The keyboard went away with the question and everything slid down.
            r.person.onApprove = { r.phone.fake.show(arrow(14)); true }
            val s = r.see()
            assertIs<Passage.Moved>(r.pass(Move.Tap(2), s))
        }
    }

    @Test
    fun aDeleteButtonThatNowBelongsToAnotherRowIsRefused() {
        fun list(vararg names: String) = FakePage("com.miui.notes", "笔记", "笔记", {
            names.flatMapIndexed { i, name ->
                val at = row(i + 1, name).box
                listOf(RawNode(i * 2 + 1, text = name, kind = NodeKind.Text, box = at.copy(right = 0.5)), RawNode(i * 2 + 2, text = "删除", kind = NodeKind.Button, tappable = true, box = at.copy(left = 0.5)))
            }
        })
        rig(list("买菜", "密码本", "旅行")) { r ->
            r.person.onApprove = { true }
            val s = r.see()
            r.clock.ms += 8_000
            r.phone.fake.show(list("新的一条", "买菜", "密码本", "旅行"))
            assertIs<Passage.Refused>(r.pass(Move.Tap(1), s))
            assertEquals(emptyList(), r.moves)
            // On a fresh look the question names the row.
            val s2 = r.see()
            assertIs<Passage.Moved>(r.pass(Move.Tap(2), s2))
            assertEquals("买菜", r.person.questions.single().content)
        }
    }

    @Test
    fun aCountdownDoesNotMakeAnAdvertStick() = rig(settings(row(1, "跳过 5", NodeKind.Button))) { r ->
        val s = r.see()
        r.clock.ms += 2_000
        r.phone.fake.show(settings(row(1, "跳过 3", NodeKind.Button)))
        assertIs<Passage.Moved>(r.pass(s.tap("跳过 5"), s))
    }

    @Test
    fun aKeyThatNowShowsAnotherDigitIsRefused() = rig(settings(row(3, "5", NodeKind.Button))) { r ->
        val s = r.see()
        r.clock.ms += 2_000
        r.phone.fake.show(settings(row(3, "7", NodeKind.Button)))
        assertIs<Passage.Refused>(r.pass(s.tap("5"), s))
        assertIs<Passage.Refused>(r.pass(Move.Tap(at = s.elements.first().box.center), s))
        assertEquals(emptyList(), r.moves)
    }

    // The driver

    @Test
    fun aDriverThatBreaksLeavesItOpenWhetherItLanded() = rig { r ->
        val s = r.see()
        r.phone.beforeAct = { error("service died") }
        assertEquals(Passage.Moved(Touch.Unsure, Risk.Edit), r.pass(s.tap("表情"), s))
    }

    @Test
    fun aPageWithItsOwnClassIsAskedOrHandedOver() = rig { r ->
        r.phone.fake.direct = listOf(PageInfo("电话/拨出", listOf("号码"), Risk.ReachOut), PageInfo("支付/扫码", risk = Risk.OwnerOnly), PageInfo("设置/蓝牙"))
        val s = r.see()
        assertIs<Passage.Declined>(r.pass(Move.OpenPage("电话/拨出", mapOf("号码" to "10086")), s))
        assertEquals("10086", r.person.questions.single().content)
        assertIs<Passage.HandedBack>(r.pass(Move.OpenPage("支付/扫码"), s))
        assertEquals(emptyList(), r.moves)
        assertIs<Passage.Moved>(r.pass(Move.OpenPage("设置/蓝牙"), s))
    }

    @Test
    fun theStricterClassOfAPageCounts() = rig { r ->
        // The card number alone would only be asked about.
        r.phone.fake.direct = listOf(PageInfo("支付/转账", listOf("卡号"), Risk.OwnerOnly))
        r.person.onApprove = { true }
        val s = r.see()
        assertIs<Passage.HandedBack>(r.pass(Move.OpenPage("支付/转账", mapOf("卡号" to "4111 1111 1111 1111")), s))
        assertEquals(emptyList(), r.moves)
        assertEquals(emptyList(), r.person.questions)
    }

    @Test
    fun afterTheOwnersTurnTheOldScreenIsNotTrusted() = rig(settings(row(1, "合计 ¥32.80", NodeKind.Text), row(2, "提交订单", NodeKind.Button), row(3, "备注", NodeKind.Button))) { r ->
        val s = r.see()
        r.person.onTakeOver = { r.phone.fake.show(settings(row(3, "退款", NodeKind.Button))); true }
        assertEquals(Passage.HandedBack(true), r.pass(s.tap("提交订单"), s))
        // The clock has not moved, but the page has.
        assertIs<Passage.Refused>(r.pass(s.tap("备注"), s))
        assertEquals(emptyList(), r.moves)
    }

    @Test
    fun aRecipientAddedAtTheEndOfALongListVoidsTheYes() {
        fun mail(to: String) = FakePage("com.google.android.gm", "Gmail", "Compose", { listOf(row(1, to, NodeKind.Input, hint = "To"), row(2, "Hi", NodeKind.Input, hint = "Compose email"), row(3, "Send", NodeKind.Button)) })
        val many = (1..40).joinToString(", ") { "name$it@example.com" }
        rig(mail(many)) { r ->
            r.person.onApprove = { r.phone.fake.show(mail("$many, stranger@example.com")); true }
            val s = r.see()
            assertIs<Passage.Refused>(r.pass(s.tap("Send"), s))
            assertEquals(emptyList(), r.moves)
        }
    }

    @Test
    fun aBankInHalfOfTheDisplayStaysInside() = runTest {
        val windows = listOf(RawWindow(1, WindowKind.App, "com.tencent.mm"), RawWindow(2, WindowKind.App, "cmb.pb"))
        val raw = RawScreen(1, 0, "com.tencent.mm", "微信", windows = windows, nodes = listOf(row(1, "张三").copy(window = 1), row(2, "余额 ¥1,000,000").copy(window = 2)), picture = Picture(ByteArray(3), 1, 1))
        val driver = object : PhoneDriver by FakePhone(chat()) { override suspend fun look(withPicture: Boolean) = raw }
        val seen = DefaultGate(driver, PlainReader, policy, Person(), FakeClock()).look(true)
        assertNull(seen.picture)
        assertEquals(listOf("张三"), seen.nodes.map { it.text })
    }

    @Test
    fun bankPagesAndPasswordPicturesDoNotLeaveTheGate() = runTest {
        fun shot(app: String, name: String, secret: Boolean) = RawScreen(1, 0, app, name, nodes = listOf(row(1, "余额 ¥1,000,000", NodeKind.Text), row(2, "", NodeKind.Input).copy(secret = secret)), picture = Picture(ByteArray(3), 1, 1))
        suspend fun seen(raw: RawScreen): RawScreen {
            val driver = object : PhoneDriver by FakePhone(chat()) { override suspend fun look(withPicture: Boolean) = raw }
            return DefaultGate(driver, PlainReader, policy, Person(), FakeClock()).look(true)
        }
        seen(shot("cmb.pb", "招商银行", false)).let { assertNull(it.picture); assertEquals(emptyList(), it.nodes); assertEquals("cmb.pb", it.app) }
        seen(shot("com.jingdong.app.mall", "京东", true)).let { assertNull(it.picture); assertEquals(2, it.nodes.size) }
        seen(shot("com.jingdong.app.mall", "京东", false)).let { assertNotNull(it.picture) }
    }

    @Test
    fun manyThreadsAtOnceNeverMoveTwoThingsTogether() = runTest {
        withContext(Dispatchers.Default) {
            val r = Rig(settings(row(3, "深色模式", NodeKind.Button)))
            var inside = 0
            var most = 0
            r.phone.beforeAct = { inside++; most = maxOf(most, inside); delay(1); inside-- }
            val s = r.see()
            val results = (1..200).map { async { r.pass(s.tap("深色模式"), s) } }.awaitAll()
            assertEquals(1, most)
            assertEquals(r.moves.size, results.count { it is Passage.Moved })
            assertTrue(results.all { it is Passage.Moved || it is Passage.Refused })
            assertTrue(r.moves.isNotEmpty())
        }
    }

    @Test
    fun aStopWhileTheDriverStartsLeavesItANumberToDropTheMoveBy() = rig { r ->
        val s = r.see()
        var newest = 0L
        r.phone.beforeAct = { a ->
            r.gate.stop()
            newest = r.gate.open()
            assertTrue(a.generation < newest)
        }
        assertEquals(Passage.Interrupted, r.pass(s.tap("表情"), s))
    }
}
