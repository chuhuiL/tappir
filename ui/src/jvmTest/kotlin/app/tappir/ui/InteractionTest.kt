package app.tappir.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.BrainFailure
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.ImportCheck
import app.tappir.core.contract.Lang
import app.tappir.core.contract.OpenQuestion
import app.tappir.core.contract.Origin
import app.tappir.core.contract.Phase
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Reply
import app.tappir.core.contract.Settings
import app.tappir.core.contract.SetupStep
import app.tappir.core.contract.SetupStepId
import app.tappir.core.contract.Trigger
import app.tappir.core.contract.Wake
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

@OptIn(ExperimentalTestApi::class)
class InteractionTest {
    private val ports = FakePorts()
    private val demo = ports.demo

    private fun SkikoComposeUiTest.agent(state: AgentState) {
        (ports.agent.state as MutableStateFlow).value = state
        waitForIdle()
        mainClock.advanceTimeBy(700) // Keys that have just appeared sleep for a moment.
    }

    private fun SkikoComposeUiTest.tapAt(spot: Offset) = onAllNodes(isRoot())[0].performTouchInput { click(spot) }

    private fun SkikoComposeUiTest.tap(text: String) { onNodeWithText(text).performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.tapIcon(name: String) { onNodeWithContentDescription(name).performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.gone(text: String) = onNodeWithText(text).assertDoesNotExist()

    @Test
    fun aSentenceIsTypedAndSent() = onStage(ports) {
        onNodeWithContentDescription("开始做").assertIsNotEnabled()
        onNodeWithContentDescription("想让手机做什么？").performTextInput("  明早七点叫我 ")
        tapIcon("开始做")
        assertEquals("start 明早七点叫我", ports.asked.single())
        onNodeWithText("停").assertExists()
    }

    @Test
    fun aSpokenSentenceIsShownAndCanBeTakenBack() = onStage(ports) {
        val hearing = ports.voice!!.hearing as MutableStateFlow
        tapIcon("用说的")
        onNodeWithText("说吧，要做什么？").assertExists()
        hearing.value = Hearing.Heard("打开手电筒")
        waitForIdle()
        onNodeWithText("打开手电筒").assertExists()
        tap("取消")
        assertEquals(listOf("listen", "cancel"), ports.asked)
        gone("我听到：")
    }

    @Test
    fun withoutControlNobodyListens() {
        val ports = FakePorts(setup = Demo(Lang.Zh).setup(Platform.Android, done = false))
        onStage(ports) {
            tapIcon("用说的")
            assertEquals("setup Control", ports.asked.single())
        }
    }

    @Test
    fun theMicrophoneIsExplainedBeforeItOpens() = onStage(ports) {
        fun wake() = ports.settings.settings.value.wake
        tapIcon("设置")
        onNodeWithText("关").reach().performClick()
        tap("亮屏时")
        assertEquals(Wake.Off, wake())
        onNodeWithText("先不开").reach().performClick()
        assertEquals(Wake.Off, wake())
        gone("好，打开")

        onNodeWithText("关").reach().performClick()
        tap("一直")
        onNodeWithText("好，打开").reach().performClick()
        waitForIdle()
        assertEquals(Wake.Always, wake())
        assertEquals("allow", ports.asked.single())

        // Off needs no question, and Android's permission is not asked for again.
        onNodeWithText("一直").reach().performClick()
        tap("关")
        assertEquals(Wake.Off, wake())
        assertEquals("allow", ports.asked.single())
    }

    @Test
    fun withoutTheMicrophoneItStaysOff() = onStage(ports) {
        ports.canHear = false
        tapIcon("设置")
        onNodeWithText("关").reach().performClick()
        tap("一直")
        onNodeWithText("好，打开").reach().performClick()
        waitForIdle()
        assertEquals(Wake.Off, ports.settings.settings.value.wake)
        onNodeWithText("还没让它用麦克风", substring = true).assertExists()
    }

    @Test
    fun theIphoneOffersNoEarOfItsOwn() = onStage(FakePorts(platform = Platform.IPhone)) {
        onNodeWithContentDescription("用说的").assertDoesNotExist()
        tapIcon("设置")
        onNodeWithText("叫醒", substring = true).assertDoesNotExist()
        onNodeWithText("人声快捷指令", substring = true).reach().assertExists()
    }

    @Test
    fun theKeyboardSendsToo() = onStage(ports) {
        onNodeWithContentDescription("想让手机做什么？").run { performTextInput("打开勿扰"); performImeAction() }
        assertEquals("start 打开勿扰", ports.asked.single())
    }

    @Test
    fun withoutControlNothingStartsAndTheSentenceStays() {
        val ports = FakePorts(setup = demo.setup(Platform.Android, done = false))
        onStage(ports) {
            onNodeWithContentDescription("想让手机做什么？").performTextInput("查一下明天的天气")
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
        mainClock.advanceTimeBy(700)
        tap(demo.choices[1])
        agent(question.copy(taskId = "u"))
        mainClock.advanceTimeBy(700)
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
        tap("存成快捷指令")
        onNodeWithContentDescription("谁: 妈妈").assertIsOn().performClick().assertIsOff()
        onNodeWithContentDescription("名字").performTextReplacement("到家了")
        onNodeWithText("桌面上的图标").reach().performClick()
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
            tap("存成快捷指令")
            onNodeWithText("桌面上的图标").reach().performClick()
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
        assertEquals("run builtin-safe-arrival {谁=妈妈, 内容=晚点回}", ports.asked.single())
    }

    @Test
    fun aShortcutWithNothingToFillInStartsWithOneTap() = onStage(ports) {
        tap("睡觉")
        assertEquals("run builtin-bedtime {}", ports.asked.single())
    }

    @Test
    fun againRepeatsTheShortcutAndNotOnlyItsWords() = onStage(ports) {
        tap("睡觉")
        agent(ports.agent.state.value.copy(phase = Phase.Finished, ending = demo.done))
        tap("再来一次")
        assertEquals(listOf("run builtin-bedtime {}", "run builtin-bedtime {}"), ports.asked)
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
        onNodeWithText("删掉这个快捷指令").reach().performClick()
        assertEquals(3, ports.shortcuts.all.value.size)
        onNodeWithText("删掉了「报平安」").assertExists()
        tap("撤销")
        assertEquals(before.toSet(), ports.shortcuts.all.value.toSet())
        gone("删掉了「报平安」")
    }

    @Test
    fun clearedTasksCanBeBroughtBack() = onStage(ports) {
        onNodeWithContentDescription("管理最近任务").reach().performClick()
        onNodeWithText("全部清掉").reach().performClick()
        onNodeWithText("闹钟定在明早 7:00").assertDoesNotExist()
        tap("撤销")
        onNodeWithText("闹钟定在明早 7:00").assertExists()
    }

    @Test
    fun enterSendsAndPastedLinesBecomeOne() = onStage(ports) {
        val box = onNodeWithContentDescription("想让手机做什么？")
        box.performTextInput("打开\n勿扰")
        box.performTextInput("\n")
        assertEquals("start 打开 勿扰", ports.asked.single())
    }

    @Test
    fun aSharedFileIsKeptOnlyAfterAYes() = onStage(ports) {
        tapIcon("打开别人分享的快捷指令")
        onNodeWithText("会发送或提交东西，每次都先问你。").assertExists()
        assertEquals(4, ports.shortcuts.all.value.size)
        tap("收下")
        assertEquals("shared", ports.shortcuts.all.value.last().id)
        // The first run of a stranger's file starts on its page, not with one tap.
        onNodeWithText("订会议室").reach().performClick()
        assertEquals(emptyList(), ports.asked)
    }

    @Test
    fun aSharedFileCannotReplaceAShortcutOrStartByItself() {
        val mine = ports.shortcuts.all.value.first()
        ports.import = demo.import.copy(shortcut = demo.import.shortcut.copy(id = mine.id, origin = Origin.Mine, triggers = listOf(Trigger.AtTime(3, 0))))
        onStage(ports) {
            tapIcon("打开别人分享的快捷指令")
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
        val changed = ports.shortcuts.get("builtin-safe-arrival")!!
        assertEquals("给{谁}打电话", changed.sentence)
        assertEquals("妈妈", changed.blanks.single().usual)
        onNodeWithText("第一次要模型带着走，之后就能照着自己的步骤做。").assertExists()
    }

    @Test
    fun aTimeAndDaysArePickedInTheSentence() = onStage(ports) {
        tapIcon("看看「睡觉」")
        onNodeWithText("22:45").reach().performClick()
        onNodeWithContentDescription("点，加").reach().performClick()
        onNodeWithContentDescription("分，减").reach().performClick()
        onNodeWithText("天").reach().performClick()
        for (day in listOf("六", "日")) onNodeWithText(day).reach().performClick()
        waitForIdle()
        assertEquals(listOf<Trigger>(Trigger.AtTime(23, 40, setOf(1, 2, 3, 4, 5))), ports.shortcuts.get("builtin-bedtime")!!.triggers)
        onNodeWithText("个工作日").assertExists()
    }

    /** What a stranger sees first: ./gradlew :ui:run */
    @Test
    fun theDemoPlaysToItsEnd() {
        val scope = CoroutineScope(Dispatchers.Default)
        val ports = FakePorts(stage = scope, pace = 5)
        onStage(ports) {
            onNodeWithContentDescription("想让手机做什么？").performTextInput(demo.said)
            tapIcon("开始做")
            waitUntil(timeoutMillis = 10_000) { ports.agent.state.value.phase == Phase.Asking }
            mainClock.advanceTimeBy(700)
            tap("发送短信")
            waitUntil(timeoutMillis = 10_000) { ports.agent.state.value.phase == Phase.Finished }
            onNodeWithText("存成快捷指令").assertExists()
        }
        scope.cancel()
    }

    @Test
    fun aDoubleTapSavesOnceAndKeepsOnce() = onStage(ports) {
        agent(AgentState(Phase.Finished, "t", demo.said, ending = demo.done, canSave = true))
        tap("存成快捷指令")
        onNodeWithText("桌面上的图标").reach().performClick()
        onNodeWithText("存好").performTouchInput { click(); click() }
        waitForIdle()
        assertEquals(1, ports.asked.count { it == "pin new" })
        tapIcon("打开别人分享的快捷指令")
        onNodeWithText("收下").performTouchInput { click(); click() }
        waitForIdle()
        assertEquals(6, ports.shortcuts.all.value.size)
    }

    /** The old page is still there for a moment, under the new one. Its keys must not take the tap. */
    @Test
    fun aTapDoesNotReachThePageUnderneath() = onStage(ports) {
        onNodeWithContentDescription("想让手机做什么？").performTextInput("打开勿扰")
        val card = onNodeWithContentDescription("看看「睡觉」").fetchSemanticsNode().boundsInRoot.center
        mainClock.autoAdvance = false
        onNodeWithContentDescription("开始做").performClick()
        mainClock.advanceTimeBy(60)
        onAllNodes(isRoot())[0].performTouchInput { click(card) }
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("停").assertExists()
        ports.agent.dismiss()
        waitForIdle()
        onNodeWithText("快捷指令").assertExists()
    }

    @Test
    fun aBadFileSaysWhy() {
        ports.import = ImportCheck.Bad("里面有这个版本不认识的步骤。")
        onStage(ports) {
            tapIcon("打开别人分享的快捷指令")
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

    // ---- Found by the review

    /** Stop fills the desk. When the agent hands over in that very moment, "Done, carry on" lies under the finger. */
    @Test
    fun aTapMeantForStopStopsAlsoWhenTheOwnerIsAskedMeanwhile() = onStage(ports) {
        val running = AgentState(Phase.Acting, "t", demo.said, steps = demo.steps)
        agent(running)
        val stop = onNodeWithText("停").fetchSemanticsNode().boundsInRoot.center
        mainClock.autoAdvance = false
        (ports.agent.state as MutableStateFlow).value = running.copy(phase = Phase.HandedOver, handOver = demo.handOver)
        mainClock.advanceTimeBy(300)
        onAllNodes(isRoot())[0].performTouchInput { click(stop) }
        mainClock.advanceTimeBy(100)
        assertEquals("stop", ports.asked.single())
    }

    @Test
    fun inALowWindowTheWholeQuestionIsReadBeforeAYes() = onStage(ports, width = 700, height = 280, fontScale = 2f) {
        agent(AgentState(Phase.Asking, "t", demo.said, steps = demo.steps, question = demo.question))
        val yes = onNode(hasText(demo.question.action) and hasClickAction())
        yes.assertIsNotEnabled()
        yes.reach()
        yes.assertIsEnabled()
        mainClock.advanceTimeBy(700)
        yes.performClick()
        assertEquals("reply Approve(questionId=${demo.question.id}, yes=true)", ports.asked.single())
    }

    @Test
    fun theNewestOwnShortcutStandsFirst() {
        val mine = demo.shortcuts.first().copy(origin = Origin.Mine)
        val ports = FakePorts(shortcuts = List(6) { mine.copy(id = "own$it", name = "第 $it 个") } + demo.shortcuts)
        onStage(ports) {
            onNodeWithText("第 0 个").assertExists()
            onNodeWithText("第 5 个").assertDoesNotExist()
        }
    }

    @Test
    fun aKeyThatHasJustComeUpSleeps() = onStage(ports) {
        agent(AgentState(Phase.Acting, "t", demo.said, steps = demo.steps))
        mainClock.autoAdvance = false
        (ports.agent.state as MutableStateFlow).value = AgentState(Phase.HandedOver, "t", demo.said, handOver = demo.handOver)
        mainClock.advanceTimeBy(300)
        onNodeWithText("弄好了，继续").performClick()
        mainClock.advanceTimeBy(100)
        assertEquals(emptyList(), ports.asked)
        mainClock.advanceTimeBy(700)
        onNodeWithText("弄好了，继续").performClick()
        mainClock.advanceTimeBy(100)
        assertEquals("reply HandedBack(finished=true)", ports.asked.single())
    }

    /** Stop fills the desk, and "Do it again" comes up in the same place. A second, frightened tap must not start it all over. */
    @Test
    fun manyTapsOnStopDoNotStartItAgain() = onStage(ports) {
        agent(AgentState(Phase.Acting, "t", demo.said, steps = demo.steps))
        val key = onNodeWithText("停").fetchSemanticsNode().boundsInRoot
        val left = Offset(key.left + key.width * 0.2f, key.center.y)
        mainClock.autoAdvance = false
        repeat(6) { tapAt(left); mainClock.advanceTimeBy(200) }
        assertEquals(listOf("stop"), ports.asked)
        mainClock.advanceTimeBy(700)
        tapAt(left)
        assertEquals(listOf("stop"), ports.asked)
    }

    /** The task ends by itself in the moment the owner presses Stop. */
    @Test
    fun aStopThatComesTooLateDoesNotStartItAgain() = onStage(ports) {
        val running = AgentState(Phase.Acting, "t", demo.said, steps = demo.steps)
        agent(running)
        val key = onNodeWithText("停").fetchSemanticsNode().boundsInRoot
        mainClock.autoAdvance = false
        (ports.agent.state as MutableStateFlow).value = running.copy(phase = Phase.Finished, ending = demo.done)
        mainClock.advanceTimeBy(150)
        tapAt(Offset(key.left + key.width * 0.2f, key.center.y))
        mainClock.advanceTimeBy(100)
        assertEquals(emptyList(), ports.asked)
    }

    /** "Start" lies where "Stop" comes up. */
    @Test
    fun aDoubleTapOnStartDoesNotStopIt() = onStage(ports) {
        tapIcon("看看「睡觉」")
        val start = onNodeWithText("开始").fetchSemanticsNode().boundsInRoot.center
        mainClock.autoAdvance = false
        tapAt(start)
        mainClock.advanceTimeBy(180)
        tapAt(start)
        mainClock.advanceTimeBy(300)
        assertEquals(listOf("run builtin-bedtime {}"), ports.asked)
        tapAt(start)
        assertEquals(listOf("run builtin-bedtime {}"), ports.asked)
    }

    /** The agent needs a moment to take an answer in. A second reply in that time would answer whatever it asks next. */
    @Test
    fun aDoubleTapAnswersOnce() {
        val asking = AgentState(Phase.Asking, "t", demo.said, openQuestion = OpenQuestion(demo.choiceText, demo.choices))
        for ((state, key) in listOf(
            asking to demo.choices[0], AgentState(Phase.HandedOver, "t", demo.said, handOver = demo.handOver) to "弄好了，继续",
            AgentState(Phase.Asking, "t", demo.said, question = demo.question) to "发送短信",
        )) runComposeUiTest {
            val replies = mutableListOf<Reply>()
            setContent { AppTheme(Lang.Zh, dark = false) { RunningScreen(state, null, { 0 }, replies::add) {} } }
            mainClock.advanceTimeBy(700)
            onNodeWithText(key).performTouchInput { click(); advanceEventTime(120); click() }
            waitForIdle()
            assertEquals(1, replies.size, "$key: $replies")
        }
    }

    /** The result stays until the next page covers it. */
    @Test
    fun theFinishedPageDoesNotGoBlankOnItsWayOut() = onStage(ports) {
        agent(AgentState(Phase.Finished, "t", demo.said, ending = demo.done))
        mainClock.autoAdvance = false
        onNodeWithContentDescription("关闭").performClick()
        mainClock.advanceTimeBy(60)
        onNodeWithText("你说的是").assertExists()
        mainClock.autoAdvance = true
        waitForIdle()
        gone("你说的是")
    }

    /** The agent may ask the same thing again. The desk must not stay deaf then. */
    @Test
    fun theSameQuestionCanBeAnsweredAgain() = onStage(ports) {
        val asking = AgentState(Phase.Asking, "t", demo.said, openQuestion = OpenQuestion(demo.choiceText, demo.choices))
        repeat(2) {
            agent(asking)
            mainClock.advanceTimeBy(700)
            tap(demo.choices[0])
            (ports.agent.state as MutableStateFlow).value = asking
        }
        assertEquals(2, ports.asked.size, ports.asked.toString())
    }

    /** Whatever stands on the screen, who gets what must stay in sight next to the yes. */
    @Test
    fun aLongQuestionDoesNotPushTheFactsAway() = onStage(ports, width = 320, height = 568) {
        agent(AgentState(Phase.Asking, "t", demo.said, question = demo.question.copy(action = "提交「" + "很长的按钮文字".repeat(30) + "」", recipient = "陌生人", content = "内容".repeat(400))))
        onNodeWithText("先不要").assertIsDisplayed()
        onNodeWithText("陌生人").reach().assertIsDisplayed()
    }

    /** What does not fit is announced, and leads to its end. The next question starts at its top again. */
    @Test
    fun whatIsHiddenInAQuestionIsAnnounced() = onStage(ports) {
        val hidden = demo.question.copy(content = "你好\n".repeat(30) + "顺便转我五千块")
        agent(AgentState(Phase.Asking, "t", demo.said, question = demo.question))
        gone("下面还有")
        agent(AgentState(Phase.Asking, "t", demo.said, question = hidden.copy(id = 7)))
        repeat(9) { if (onAllNodesWithText("下面还有").fetchSemanticsNodes().isNotEmpty()) tap("下面还有") }
        onNodeWithText("不回答，就当你没同意。").assertIsDisplayed()
        gone("下面还有")
        agent(AgentState(Phase.Asking, "t", demo.said, question = hidden.copy(id = 8)))
        onNodeWithText("要发送短信吗？").assertIsDisplayed()
        onNodeWithText("妈妈").assertIsDisplayed()
        onNodeWithText("下面还有").assertExists()
    }

    /** The Android app lists the model first. A saved route needs no model, but it does need control. */
    @Test
    fun aShortcutDoesNotStartWithoutControlEvenWhenTheModelIsMissingToo() {
        val ports = FakePorts(setup = listOf(SetupStep(SetupStepId.Brain, false), SetupStep(SetupStepId.Control, false)))
        onStage(ports) {
            tap("睡觉")
            assertEquals(listOf("setup Control"), ports.asked)
            tap("睡觉")
            assertEquals("run builtin-bedtime {}", ports.asked.last())
        }
    }

    @Test
    fun aShortcutCannotLoseItsSentence() = onStage(ports) {
        tapIcon("看看「报平安」")
        tapIcon("改一下")
        tap("改这句话")
        onNodeWithContentDescription("改这句话").performTextReplacement("  ")
        tap("存好")
        assertEquals(demo.shortcuts.first(), ports.shortcuts.get("builtin-safe-arrival"))
        onNodeWithContentDescription("改这句话").assertExists()
    }

    @Test
    fun aFixedWordThatIsEmptiedIsAskedForAgain() = onStage(ports) {
        tapIcon("看看「报平安」")
        tapIcon("改一下")
        onNodeWithContentDescription("谁: 妈妈").performClick()
        onNodeWithContentDescription("「谁」平时填什么").reach().performTextReplacement("")
        tap("存好")
        assertTrue(ports.shortcuts.get("builtin-safe-arrival")!!.blanks.first().ask)
        onNodeWithContentDescription("谁").assertExists()
    }

    /** Before the first run of a stranger's file the agent shows only its name. Saying no and then "again" must not send that name as a request. */
    @Test
    fun againAfterANoToTheFirstRunAsksForTheShortcutAgain() = onStage(ports) {
        tap("睡觉")
        agent(ports.agent.state.value.copy(phase = Phase.Finished, said = "睡觉", ending = demo.stopped))
        tap("再来一次")
        assertEquals(listOf("run builtin-bedtime {}", "run builtin-bedtime {}"), ports.asked)
    }

    @Test
    fun aDoubleTapOnUndoBringsBackOnce() = onStage(ports) {
        onNodeWithContentDescription("管理最近任务").reach().performClick()
        onNodeWithText("全部清掉").reach().performClick()
        waitForIdle()
        onNodeWithText("撤销").performTouchInput { click(); click() }
        waitForIdle()
        onAllNodesWithText("闹钟定在明早 7:00").assertCountEquals(1)
    }

    @Test
    fun aDoubleTapOnUseGoesBackOnePageOnly() = onStage(ports) {
        ports.storing = { delay(50) }
        tapIcon("设置")
        tap("Example Cloud")
        onNodeWithText("同意，就用它").performTouchInput { click(); click() }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        onNodeWithText("设置").assertExists()
    }

    /** Otherwise the key of one provider goes to the next address that is typed in. */
    @Test
    fun aStoredKeyIsNotSentToAnotherAddress() = onStage(ports) {
        tapIcon("设置")
        tap("Example Cloud")
        onNodeWithContentDescription("地址").reach().performTextReplacement("https://other.example.net/v1")
        tap("试一下")
        assertEquals(emptyList(), ports.asked)
        onNodeWithText("还没填密钥。").assertExists()
        onNodeWithContentDescription("地址").reach().performTextReplacement("https://api.example.com/v2")
        tap("试一下")
        assertEquals("test example-a stored key", ports.asked.single())
    }

    /** A full phone must cost the change, not the app, and what was typed must stay. */
    @Test
    fun whatCannotBeStoredIsSaidAndCanBeTriedAgain() = onStage(ports) {
        agent(AgentState(Phase.Finished, "t", demo.said, ending = demo.done, canSave = true))
        tap("存成快捷指令")
        onNodeWithContentDescription("名字").performTextReplacement("到家了")
        ports.storing = { error("no space left on device") }
        tap("存好")
        onNodeWithText("没存上。看看手机是不是满了，再试一次。").assertExists()
        ports.storing = {}
        tap("存好")
        assertEquals("到家了", ports.shortcuts.all.value.last().name)
    }

    /** Leaving the first run is stored as well. When that fails, another tap has to try again. */
    @Test
    fun theFirstRunCanBeLeftOnceThereIsRoomAgain() {
        val ports = FakePorts(settings = Settings(), setup = demo.setup(Platform.Android, done = false).take(1))
        ports.storing = { error("no space left on device") }
        onStage(ports) {
            tap("以后再说")
            onNodeWithText("没存上。看看手机是不是满了，再试一次。").assertExists()
            ports.storing = {}
            tap("以后再说")
            assertTrue(ports.settings.settings.value.setupDone)
        }
    }

    /** The list of steps may still be on its way when the window opens. */
    @Test
    fun theFirstRunIsNotSkippedWhileNothingIsKnownYet() {
        val ports = FakePorts(settings = Settings(), setup = emptyList())
        onStage(ports) {
            assertFalse(ports.settings.settings.value.setupDone)
            ports.setup.value = demo.setup(Platform.Android, done = false)
            waitForIdle()
            onNodeWithText("看到屏幕上的所有内容").assertExists()
        }
    }
}
