package dev.phoneagent.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.ImportCheck
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.OpenQuestion
import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Settings
import dev.phoneagent.core.contract.SetupStepId
import dev.phoneagent.core.contract.Trigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class InteractionTest {
    private val ports = FakePorts()
    private val demo = ports.demo

    private fun SkikoComposeUiTest.agent(state: AgentState) {
        (ports.agent.state as MutableStateFlow).value = state
        waitForIdle()
    }

    private fun SkikoComposeUiTest.tap(text: String) { onNodeWithText(text).performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.tapIcon(name: String) { onNodeWithContentDescription(name).performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.gone(text: String) = onNodeWithText(text).assertDoesNotExist()

    @Test
    fun aSentenceIsTypedAndSent() = onStage(ports) {
        onNodeWithContentDescription("开始做").assertIsNotEnabled()
        onNodeWithContentDescription("说一句话，手机自己做").performTextInput("  明早七点叫我 ")
        tapIcon("开始做")
        assertEquals("start 明早七点叫我", ports.asked.single())
        onNodeWithText("停").assertExists()
    }

    @Test
    fun theKeyboardSendsToo() = onStage(ports) {
        onNodeWithContentDescription("说一句话，手机自己做").run { performTextInput("打开勿扰"); performImeAction() }
        assertEquals("start 打开勿扰", ports.asked.single())
    }

    @Test
    fun withoutControlNothingStartsAndTheSentenceStays() {
        val ports = FakePorts(setup = demo.setup(Platform.Android, done = false))
        onStage(ports) {
            onNodeWithContentDescription("说一句话，手机自己做").performTextInput("查一下明天的天气")
            tapIcon("开始做")
            assertEquals(listOf("setup Control"), ports.asked)
            onNodeWithText("查一下明天的天气").assertExists()
        }
    }

    @Test
    fun aYesCountsOnlyAfterTheQuestionHasBeenThereForAMoment() = onStage(ports) {
        mainClock.autoAdvance = false
        (ports.agent.state as MutableStateFlow).value = AgentState(Phase.Asking, "t", demo.said, question = demo.question)
        mainClock.advanceTimeBy(300)
        tap("发送短信")
        mainClock.advanceTimeBy(100)
        assertEquals(emptyList(), ports.asked)
        mainClock.advanceTimeBy(600)
        tap("发送短信")
        assertEquals("reply Approve(questionId=1, yes=true)", ports.asked.single())
    }

    @Test
    fun aNoIsTakenAtOnceAndAnsweredOnlyOnce() = onStage(ports) {
        agent(AgentState(Phase.Asking, "t", demo.said, question = demo.question))
        tap("先不要")
        assertEquals("reply Approve(questionId=1, yes=false)", ports.asked.single())
        onNodeWithText("做了一半").assertExists()
    }

    @Test
    fun aQuestionInWordsTakesAChoiceOrAnOwnAnswer() = onStage(ports) {
        val question = AgentState(Phase.Asking, "t", demo.said, openQuestion = OpenQuestion(demo.choiceText, demo.choices))
        agent(question)
        tap(demo.choices[1])
        agent(question.copy(taskId = "u"))
        onNodeWithContentDescription("或者自己说").performTextInput(" 都不是 ")
        tap("回答")
        assertEquals(listOf("reply Say(text=${demo.choices[1]})", "reply Say(text=都不是)"), ports.asked)
    }

    @Test
    fun stopIsThereInEveryRunningState() = onStage(ports) {
        val running = AgentState(Phase.Thinking, "t", demo.said, steps = demo.steps)
        for (state in listOf(
            running, running.copy(phase = Phase.Acting), running.copy(phase = Phase.Checking), running.copy(phase = Phase.Paused),
            running.copy(phase = Phase.Asking, question = demo.serious), running.copy(phase = Phase.Asking, openQuestion = OpenQuestion(demo.choiceText, demo.choices)),
            running.copy(phase = Phase.HandedOver, handOver = demo.handOver),
        )) {
            agent(state)
            onNodeWithText("停").assertExists("no Stop in ${state.phase}")
        }
        tap("停")
        assertEquals("stop", ports.asked.single())
    }

    @Test
    fun savedWithOneBlankSwitchedOff() = onStage(ports) {
        agent(AgentState(Phase.Finished, "t", demo.said, ending = demo.done, canSave = true))
        tap("存成快捷")
        onNodeWithContentDescription("谁: 妈妈").assertIsOn().performClick().assertIsOff()
        onNodeWithContentDescription("名字").performTextReplacement("到家了")
        onNodeWithText("桌面上的图标").performScrollTo().performClick()
        tap("存好")
        val saved = ports.shortcuts.all.value.last()
        assertEquals("到家了", saved.name)
        assertEquals(listOf(false, true), saved.blanks.map { it.ask })
        assertEquals("妈妈", saved.blanks[0].usual)
        assertEquals(listOf<Trigger>(Trigger.Icon), saved.triggers)
        assertTrue("pin new" in ports.asked)
        onNodeWithText("存好了。以后点「到家了」就行。").assertExists()
    }

    @Test
    fun anIconTheHomeScreenRefusedIsNotRemembered() {
        ports.canPin = false
        onStage(ports) {
            agent(AgentState(Phase.Finished, "t", demo.said, ending = demo.done, canSave = true))
            tap("存成快捷")
            onNodeWithText("桌面上的图标").performScrollTo().performClick()
            tap("存好")
            assertEquals(emptyList(), ports.shortcuts.all.value.last().triggers)
            onNodeWithText("桌面没收下这个图标，有的桌面不让加。").assertExists()
        }
    }

    @Test
    fun aShortcutRunsWithTheWordsFilledIn() = onStage(ports) {
        tap("报平安")
        onNodeWithContentDescription("内容").performTextReplacement("")
        tap("开始")
        assertEquals(emptyList(), ports.asked)
        onNodeWithText("还空着：「内容」").assertExists()
        onNodeWithContentDescription("内容").performTextInput("晚点回")
        tap("开始")
        assertEquals("run text-home {谁=妈妈, 内容=晚点回}", ports.asked.single())
    }

    @Test
    fun aShortcutWithNothingToFillInStartsWithOneTap() = onStage(ports) {
        tap("睡觉")
        assertEquals("run bedtime {}", ports.asked.single())
    }

    @Test
    fun againRepeatsTheShortcutAndNotOnlyItsWords() = onStage(ports) {
        tap("睡觉")
        agent(ports.agent.state.value.copy(phase = Phase.Finished, ending = demo.done))
        tap("再来一次")
        assertEquals(listOf("run bedtime {}", "run bedtime {}"), ports.asked)
        agent(AgentState(Phase.Finished, "tile", demo.said, ending = demo.done))
        tap("再来一次")
        assertEquals("start ${demo.said}", ports.asked.last())
    }

    @Test
    fun aWrongKeyShowsItsReasonAndARightOneIsKept() = onStage(ports) {
        tapIcon("设置")
        tap("Example Cloud")
        ports.testResult = BrainFailure(BrainFailure.Kind.Key, "401 invalid api key")
        tap("试一下")
        onNodeWithText("密钥不对。整段重新复制一次，前后别带空格。").assertExists()
        onNodeWithText("具体情况：401 invalid api key").assertExists()
        ports.testResult = null
        onNodeWithContentDescription("密钥").performTextInput(" sk-a-new-key-0001 ")
        gone("密钥不对。整段重新复制一次，前后别带空格。")
        tap("试一下")
        onNodeWithText("能用。").assertExists()
        assertTrue("test example-a sk-a-new-key-0001" in ports.asked)
        tap("同意，就用它")
        assertEquals("sk-a-new-key-0001", ports.keys["example-a"])
    }

    @Test
    fun aKeyIsNotCarriedOverToAnotherProvider() = onStage(ports) {
        tapIcon("设置")
        tap("Example Cloud")
        onNodeWithContentDescription("密钥").performTextInput("sk-for-example-cloud")
        tap("Sample AI")
        tap("同意，就用它")
        onNodeWithText("还没填密钥。").assertExists()
        assertFalse("example-b" in ports.keys)
    }

    @Test
    fun deletedAndBroughtBack() = onStage(ports) {
        val before = ports.shortcuts.all.value
        onNodeWithContentDescription("看看「报平安」").performClick()
        onNodeWithText("删掉这个快捷").performScrollTo().performClick()
        assertEquals(3, ports.shortcuts.all.value.size)
        onNodeWithText("删掉了「报平安」").assertExists()
        tap("撤销")
        assertEquals(before.toSet(), ports.shortcuts.all.value.toSet())
        gone("删掉了「报平安」")
    }

    @Test
    fun clearedTasksCanBeBroughtBack() = onStage(ports) {
        onNodeWithText("全部清掉").performScrollTo().performClick()
        onNodeWithText("闹钟定在明早 7:00").assertDoesNotExist()
        tap("撤销")
        onNodeWithText("闹钟定在明早 7:00").assertExists()
    }

    @Test
    fun enterSendsAndPastedLinesBecomeOne() = onStage(ports) {
        val box = onNodeWithContentDescription("说一句话，手机自己做")
        box.performTextInput("打开\n勿扰")
        box.performTextInput("\n")
        assertEquals("start 打开 勿扰", ports.asked.single())
    }

    @Test
    fun aSharedFileIsKeptOnlyAfterAYes() = onStage(ports) {
        tapIcon("打开别人分享的快捷")
        onNodeWithText("会发送或提交东西，每次都先问你。").assertExists()
        assertEquals(4, ports.shortcuts.all.value.size)
        tap("收下")
        assertEquals("shared", ports.shortcuts.all.value.last().id)
        // The first run of a stranger's file starts on its page, not with one tap.
        onNodeWithText("订会议室").performScrollTo().performClick()
        assertEquals(emptyList(), ports.asked)
    }

    @Test
    fun aSharedFileCannotReplaceAShortcutOrStartByItself() {
        val mine = ports.shortcuts.all.value.first()
        ports.import = demo.import.copy(shortcut = demo.import.shortcut.copy(id = mine.id, origin = Origin.Mine, triggers = listOf(Trigger.AtTime(3, 0))))
        onStage(ports) {
            tapIcon("打开别人分享的快捷")
            tap("收下")
            val kept = ports.shortcuts.all.value.last()
            assertEquals(mine, ports.shortcuts.get(mine.id))
            assertEquals(Origin.Imported, kept.origin)
            assertEquals(emptyList(), kept.triggers)
        }
    }

    @Test
    fun aNewSentenceIsLearnedAnew() = onStage(ports) {
        tapIcon("看看「报平安」")
        tapIcon("改一下")
        tap("改这句话")
        onNodeWithContentDescription("改这句话").performTextReplacement("给{谁}打电话")
        tap("存好")
        val changed = ports.shortcuts.get("text-home")!!
        assertEquals("给{谁}打电话", changed.sentence)
        assertEquals("妈妈", changed.blanks.single().usual)
        onNodeWithText("第一次要模型带着走，之后就能照着自己的步骤做。").assertExists()
    }

    @Test
    fun aTimeAndDaysArePickedInTheSentence() = onStage(ports) {
        tapIcon("看看「睡觉」")
        onNodeWithText("22:45").performScrollTo().performClick()
        onNodeWithContentDescription("点，加").performScrollTo().performClick()
        onNodeWithContentDescription("分，减").performScrollTo().performClick()
        onNodeWithText("天").performScrollTo().performClick()
        for (day in listOf("六", "日")) onNodeWithText(day).performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf<Trigger>(Trigger.AtTime(23, 40, setOf(1, 2, 3, 4, 5))), ports.shortcuts.get("bedtime")!!.triggers)
        onNodeWithText("个工作日").assertExists()
    }

    /** What a stranger sees first: ./gradlew :ui:run */
    @Test
    fun theDemoPlaysToItsEnd() {
        val scope = CoroutineScope(Dispatchers.Default)
        val ports = FakePorts(stage = scope, pace = 5)
        onStage(ports) {
            onNodeWithContentDescription("说一句话，手机自己做").performTextInput(demo.said)
            tapIcon("开始做")
            waitUntil(timeoutMillis = 10_000) { ports.agent.state.value.phase == Phase.Asking }
            mainClock.advanceTimeBy(700)
            tap("发送短信")
            waitUntil(timeoutMillis = 10_000) { ports.agent.state.value.phase == Phase.Finished }
            onNodeWithText("存成快捷").assertExists()
        }
        scope.cancel()
    }

    @Test
    fun aDoubleTapSavesOnceAndKeepsOnce() = onStage(ports) {
        agent(AgentState(Phase.Finished, "t", demo.said, ending = demo.done, canSave = true))
        tap("存成快捷")
        onNodeWithText("桌面上的图标").performScrollTo().performClick()
        onNodeWithText("存好").performTouchInput { click(); click() }
        waitForIdle()
        assertEquals(1, ports.asked.count { it == "pin new" })
        tapIcon("打开别人分享的快捷")
        onNodeWithText("收下").performTouchInput { click(); click() }
        waitForIdle()
        assertEquals(6, ports.shortcuts.all.value.size)
    }

    /** The old page is still there for a moment, under the new one. Its keys must not take the tap. */
    @Test
    fun aTapDoesNotReachThePageUnderneath() = onStage(ports) {
        onNodeWithContentDescription("说一句话，手机自己做").performTextInput("打开勿扰")
        val settings = onNodeWithContentDescription("设置").fetchSemanticsNode().boundsInRoot.center
        mainClock.autoAdvance = false
        onNodeWithContentDescription("开始做").performClick()
        mainClock.advanceTimeBy(60)
        onAllNodes(isRoot())[0].performTouchInput { click(settings) }
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("停").assertExists()
        ports.agent.dismiss()
        waitForIdle()
        onNodeWithText("快捷").assertExists()
    }

    @Test
    fun aBadFileSaysWhy() {
        ports.import = ImportCheck.Bad("里面有这个版本不认识的步骤。")
        onStage(ports) {
            tapIcon("打开别人分享的快捷")
            onNodeWithText("这个文件用不了。里面有这个版本不认识的步骤。").assertExists()
        }
    }

    @Test
    fun theLanguageChangesInPlace() = onStage(ports) {
        tapIcon("设置")
        tap("中文")
        tap("English")
        onNodeWithText("Settings").assertExists()
        gone("设置")
        assertEquals(Lang.En, ports.settings.settings.value.lang)
    }

    @Test
    fun theFirstRunShowsOnlyWhatIsMissingAndThenLetsGo() {
        val ports = FakePorts(settings = Settings(), setup = demo.setup(Platform.Android, done = false))
        onStage(ports) {
            onNodeWithText("看到屏幕上的所有内容").assertExists()
            tap("同意，去打开")
            assertEquals("setup ${SetupStepId.Control}", ports.asked.single())
            onNodeWithText("谁来思考？").assertExists()
            tap("以后再说")
            assertTrue(ports.settings.settings.value.setupDone)
            onNodeWithText("还没选好用哪个模型").assertExists()
        }
    }
}
