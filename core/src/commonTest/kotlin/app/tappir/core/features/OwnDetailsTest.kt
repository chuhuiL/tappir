package app.tappir.core.features

import app.tappir.core.contract.Brain
import app.tappir.core.contract.BrainInfo
import app.tappir.core.contract.CheckAnswer
import app.tappir.core.contract.CheckInput
import app.tappir.core.contract.Detail
import app.tappir.core.contract.Lang
import app.tappir.core.contract.LogLine
import app.tappir.core.contract.Move
import app.tappir.core.contract.NodeKind
import app.tappir.core.contract.OneShot
import app.tappir.core.contract.OneShotAnswer
import app.tappir.core.contract.Owner
import app.tappir.core.contract.PageMark
import app.tappir.core.contract.Passage
import app.tappir.core.contract.Picture
import app.tappir.core.contract.Question
import app.tappir.core.contract.RawScreen
import app.tappir.core.contract.StepAnswer
import app.tappir.core.contract.StepInput
import app.tappir.core.contract.Submitted
import app.tappir.core.contract.TaskRecord
import app.tappir.core.contract.Trace
import app.tappir.core.fake.FakeClock
import app.tappir.core.fake.FakePage
import app.tappir.core.fake.FakePhone
import app.tappir.core.fake.row
import app.tappir.core.safety.DefaultGate
import app.tappir.core.safety.DefaultPolicy
import app.tappir.core.screen.DefaultScreenReader
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val COMPANY = "小杯子测试公司"
private const val TAX = "91110000MA00TEST0X"

class OwnDetailsTest {
    private val details = listOf(Detail("1", "发票抬头", COMPANY), Detail("2", "税号", TAX), Detail("3", "地址", "杭州市西湖区文三路 90 号"))
    private val reader = DefaultScreenReader()
    private val values = mutableMapOf("发票抬头" to "", "纳税人识别号" to "", "备注" to "")
    private val clock = FakeClock()

    private lateinit var phone: FakePhone
    private val form = FakePage("com.android.chrome", "Chrome", "开票", {
        listOf(row(0, "开票", NodeKind.Title)) + values.keys.mapIndexed { i, k -> row(i + 1, values.getValue(k), NodeKind.Input).copy(description = k) } + row(8, "提交", NodeKind.Button)
    }) { move, node -> if (move is Move.Type && node != null) values[node.description] = move.text }

    private class Listener : Brain {
        val heard = StringBuilder()
        var picture: Picture? = null
        override val info = BrainInfo("b", "b", strong = true, seesPictures = true, onDevice = false)
        override suspend fun step(input: StepInput): StepAnswer {
            heard.append(input.task.copy(said = ""), input.notice, input.hints, input.screen.title, input.screen.elements, input.screen.raw.page, input.screen.raw.nodes)
            picture = input.screen.raw.picture
            return StepAnswer(moves = listOf(Move.Back))
        }
        override suspend fun check(input: CheckInput): CheckAnswer {
            heard.append(input.task, input.answer).also { b -> input.lastScreens.forEach { b.append(it.elements, it.title, it.raw.nodes, it.raw.picture) } }
            return CheckAnswer(true)
        }
        override suspend fun ask(shot: OneShot): OneShotAnswer = OneShotAnswer("{}").also { heard.append(shot.instruction, shot.screen?.elements) }
    }

    private object Nobody : Owner {
        override suspend fun approve(question: Question) = false
        override suspend fun answer(question: String, choices: List<String>): String? = null
        override suspend fun takeOver(reason: String) = false
    }

    private fun screen(picture: Picture? = null) = reader.read(RawScreen(1, clock.nowMs(), "com.android.chrome", "Chrome", "开票", nodes = form.nodes(), picture = picture), Lang.Zh)

    @Test
    fun theFormIsFilledAndTheModelIsToldLabelsOnly() = runTest {
        phone = FakePhone(form, clock::nowMs)
        val brain = Listener()
        val gate = DetailsGate(DefaultGate(phone, reader, DefaultPolicy(emptySet()), Nobody, clock), reader, { details }) { brain }
        val task = TaskRecord("t", "用我的资料填这张表", Lang.Zh, 0)
        val passage = gate.pass(Move.OpenPage(PageNames.FILL_DETAILS), reader.read(phone.look(false), Lang.Zh), task, Lang.Zh)
        assertIs<Passage.Moved>(passage)
        assertEquals(mapOf("发票抬头" to COMPANY, "纳税人识别号" to TAX, "备注" to ""), values.toMap())
        assertTrue(phone.moves.all { it is Move.Type }, "nothing is submitted")
        for (secret in details) assertFalse(secret.value in brain.heard, secret.label)
        assertIs<Passage.Refused>(gate.pass(Move.OpenPage(PageNames.FILL_DETAILS), screen(), task, Lang.Zh), "everything is filled already")
    }

    @Test
    fun whatIsOnTheScreenAndInTheLogReachesTheModelAsALabel() = runTest {
        values["发票抬头"] = COMPANY
        values["纳税人识别号"] = "9111 0000 MA00-TEST0X"
        values["备注"] = "寄到杭州市西湖区文三路90号"
        val brain = Listener()
        val hidden = PrivateBrain(brain) { details }
        val task = TaskRecord(
            "t", "填表", Lang.Zh, 0, notes = listOf("税号 $TAX"), typed = mapOf("税号" to TAX), submitted = listOf(Submitted(1, "a", mapOf("x" to COMPANY))),
            log = listOf(LogLine(1, Move.Type(1, TAX, "税号"), "输入「$TAX」", "税号: 空 → $TAX", "a")),
        )
        val shown = screen(Picture(byteArrayOf(1), 10, 10))
        hidden.step(StepInput(task, shown, notice = "「$COMPANY」已经填过", now = ""))
        hidden.check(CheckInput(task, listOf(shown), "已填好 $COMPANY"))
        hidden.ask(OneShot("看看 $TAX", shown))
        for (part in listOf(COMPANY, TAX, "9111 0000", "文三路")) assertFalse(part in brain.heard, "$part in ${brain.heard}")
        assertTrue("‹税号›" in brain.heard && "‹地址›" in brain.heard)
        assertTrue("算填好了" in brain.heard, "the model is told what the labels mean")
        assertNull(brain.picture, "the values would be readable in the picture")
    }

    @Test
    fun otherScreensKeepTheirPictureAndTheOwnersOwnWordsStay() = runTest {
        val brain = Listener()
        val hidden = PrivateBrain(brain) { details }
        val walked = LogLine(1, Move.Back, "返回", "现在是 开票", "a", trace = Trace(PageMark("a", "开票")))
        hidden.step(StepInput(TaskRecord("t", "填表", Lang.Zh, 0, log = listOf(walked)), screen(Picture(byteArrayOf(1), 10, 10)), now = ""))
        assertNotNull(brain.picture)
        assertFalse("算填好了" in brain.heard, "nothing was hidden")
        values["发票抬头"] = COMPANY
        hidden.step(StepInput(TaskRecord("t", "抬头写$COMPANY", Lang.Zh, 0), screen(Picture(byteArrayOf(1), 10, 10)), now = ""))
        assertNotNull(brain.picture, "the owner has told it to the model")
        assertTrue(COMPANY in brain.heard)
    }
}
