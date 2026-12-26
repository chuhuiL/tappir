package app.tappir.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.Blank
import app.tappir.core.contract.BrainFailure
import app.tappir.core.contract.Deaf
import app.tappir.core.contract.Detail
import app.tappir.core.contract.Ending
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.Lang
import app.tappir.core.contract.OpenQuestion
import app.tappir.core.contract.Origin
import app.tappir.core.contract.Phase
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Settings
import app.tappir.core.contract.Wake
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow

@OptIn(ExperimentalTestApi::class)
private class Shot(
    val name: String,
    val ports: (Lang) -> FakePorts = { FakePorts(it) },
    val past: (FakePorts) -> List<PastTask> = { it.demo.past(0) },
    /** Names of any length are cut with dots where they have no room of their own. */
    val dots: Boolean = false,
    val act: suspend SkikoComposeUiTest.(FakePorts) -> Unit = {},
)

private const val WORD = "https://example.com/a-very-long-address-without-any-space/0123456789/0123456789"
private const val LONG = "Hello Alex, 我刚下飞机，行李还没到，你们先吃不用等我。The new address is 8 Example Road, Flat 301, and please bring the blue folder 📁👨‍👩‍👧 with you. 如果明天早上还没有消息，就直接去公司找小满拿钥匙。$WORD"

/** Draws every screen into ui/build/screens, and checks on each that nothing is cut off, too small to hit or without a name. */
@OptIn(ExperimentalTestApi::class)
abstract class Pictures {
    private fun FakePorts.t(zh: String, en: String) = if (lang.value == Lang.Zh) zh else en

    private fun SkikoComposeUiTest.show(ports: FakePorts, state: AgentState) {
        val agent = ports.agent.state as MutableStateFlow
        agent.value = state.copy(phase = Phase.Thinking, question = null, openQuestion = null, handOver = null, ending = null)
        waitForIdle()
        clock.now += 48_000
        agent.value = state
        waitForIdle()
        mainClock.advanceTimeBy(700, ignoreFrameDuration = true) // Keys that have just appeared sleep for a moment. Nobody watches it.
    }

    private val clock = HandClock()

    private fun FakePorts.state(phase: Phase) = AgentState(phase, "t", demo.said, steps = demo.steps, usage = demo.usage)

    private val shots = listOf(
        Shot("01-home"),
        Shot("02-home-first-time", past = { emptyList() }),
        Shot("03-home-typed") { onNodeWithContentDescription(it.t("想让手机做什么？", "What should your phone do?")).performTextInput(it.demo.said) },
        Shot("04-home-not-ready", ports = { FakePorts(it, settings = Settings(lang = it, setupDone = true), shortcuts = Demo(it).shortcuts.take(2)) }),
        Shot("05-running") { show(it, it.state(Phase.Acting).copy(now = it.t("正在点「发送」", "Tapping “Send”"))) },
        Shot("06-question") { show(it, it.state(Phase.Asking).copy(question = it.demo.question)) },
        Shot("07-question-serious") { show(it, it.state(Phase.Asking).copy(question = it.demo.serious)) },
        Shot("08-open-question") { show(it, it.state(Phase.Asking).copy(openQuestion = OpenQuestion(it.demo.choiceText, it.demo.choices))) },
        Shot("09-hand-over") { show(it, it.state(Phase.HandedOver).copy(handOver = it.demo.handOver)) },
        Shot("10-finished") { show(it, it.state(Phase.Finished).copy(steps = it.demo.steps + it.demo.sent, ending = it.demo.done, canSave = true)) },
        Shot("11-finished-unsure") {
            show(it, it.state(Phase.Finished).copy(steps = it.demo.steps + it.demo.sent, ending = it.demo.unsure))
            onNodeWithText(it.t("看看它做了什么", "See what it did")).reach().performClick()
        },
        Shot("12-stopped") { show(it, it.state(Phase.Finished).copy(ending = it.demo.stopped)) },
        Shot("13-save") {
            show(it, it.state(Phase.Finished).copy(ending = it.demo.done, canSave = true))
            onNodeWithText(it.t("存成快捷指令", "Save as shortcut")).performClick()
        },
        Shot("14-save-every-day") {
            show(it, it.state(Phase.Finished).copy(ending = it.demo.done, canSave = true))
            onNodeWithText(it.t("存成快捷指令", "Save as shortcut")).performClick()
            onNodeWithContentDescription(it.t("谁: 妈妈", "who: Mom")).performClick()
            onNodeWithText(it.t("到点自己开始", "At a set time")).reach().performClick()
            onNodeWithText("07:30").reach().performClick()
            onNodeWithText(it.t("到点时手机锁着的话", "If the phone is locked"), substring = true).reach()
        },
        Shot("15-shortcut") { open(it, "报平安", "I’m home") },
        Shot("16-shortcut-below") {
            open(it, "报平安", "I’m home")
            onNodeWithText(it.t("5 步", "5 steps")).reach().performClick()
            onNodeWithText(it.t("删掉这个快捷指令", "Delete shortcut")).reach()
        },
        Shot("17-edit") { open(it, "报平安", "I’m home"); onNodeWithContentDescription(it.t("改一下", "Edit")).performClick() },
        Shot("18-import") { onNodeWithContentDescription(it.t("打开别人分享的快捷指令", "Open a shared shortcut")).performClick() },
        Shot("19-details") { settings(it); onNodeWithText(it.t("我的资料", "My details")).reach().performClick() },
        Shot("20-details-new") {
            settings(it); onNodeWithText(it.t("我的资料", "My details")).reach().performClick()
            onNodeWithText(it.t("加一条", "Add one")).performClick()
            onNodeWithContentDescription(it.t("什么", "what")).performTextInput(it.t("会员号", "member number"))
        },
        Shot("21-settings") { settings(it) },
        Shot("22-model") { settings(it); onNodeWithText("Example Cloud").performClick() },
        Shot("23-model-wrong-key") {
            it.testResult = BrainFailure(BrainFailure.Kind.Key, "401 invalid api key")
            settings(it); onNodeWithText("Example Cloud").performClick()
            onNodeWithText(it.t("试一下", "Test it")).performClick()
        },
        Shot("24-first-run", ports = { FakePorts(it, settings = Settings(lang = it), setup = Demo(it).setup(Platform.Android, false)) }),
        Shot("25-first-run-model", ports = { FakePorts(it, settings = Settings(lang = it), setup = Demo(it).setup(Platform.Android, false)) }) {
            onNodeWithText(it.t("同意，去打开", "Agree and open Settings")).performClick()
        },
        Shot("26-first-run-iphone", ports = { FakePorts(it, Platform.IPhone, settings = Settings(lang = it), setup = Demo(it).setup(Platform.IPhone, false)) }),
        Shot("27-first-run-iphone-control", ports = { FakePorts(it, Platform.IPhone, settings = Settings(lang = it), setup = Demo(it).setup(Platform.IPhone, false).drop(1)) }),
        Shot("28-deleted") {
            open(it, "睡觉", "Bedtime")
            onNodeWithText(it.t("删掉这个快捷指令", "Delete shortcut")).reach().performClick()
        },
        Shot("50-listening") { onNodeWithContentDescription(it.t("用说的", "Say it")).performClick() },
        Shot("51-listening-words") { hear(it, Hearing.Listening(it.demo.said, 0.7f)) },
        Shot("52-heard") { hear(it, Hearing.Heard(it.demo.said)) },
        Shot("57-heard-unsure") { hear(it, Hearing.Heard(it.demo.said, sure = false)) },
        Shot("53-wake") { settings(it); onNodeWithText(it.t("叫醒", "Wake with"), substring = true).reach().performClick() },
        Shot("54-wake-explained") {
            settings(it); onNodeWithText(it.t("叫醒", "Wake with"), substring = true).reach().performClick()
            onNodeWithText(it.t("一直", "Always")).performClick()
            onNodeWithText(it.t("好，打开", "Turn it on")).reach()
        },
        Shot("55-wake-deaf", ports = { FakePorts(it, settings = Settings(lang = it, brains = Demo.brains.take(1), brainId = Demo.brains.first().id, setupDone = true, wake = Wake.Always)) }) {
            settings(it); hear(it, Hearing.NoMicrophone(Deaf.Taken)); onNodeWithText(it.t("现在听不到", "I can’t hear"), substring = true).reach()
        },
        Shot("56-settings-iphone", ports = { FakePorts(it, Platform.IPhone) }) { settings(it); onNodeWithText(it.t("喊一声就开始", "Start it with your voice")).reach() },

        // What strangers, screens and models can put in: far too long, without spaces, with line breaks.
        Shot("30-long-home", ports = { lang ->
            val s = Demo(lang).shortcuts.first()
            FakePorts(lang, shortcuts = listOf(s.copy(id = "a", name = LONG, icon = "SMS SMS SMS"), s.copy(id = "b", name = WORD, blanks = List(7) { Blank("blank $it $WORD".take(20 + it)) }), s.copy(id = "c", name = "Night train tickets", blanks = listOf("from", "to", "departure day", "seat", "how many").map { Blank(it) }), s.copy(id = "d", name = "订高铁票", blanks = listOf("出发地", "目的地", "哪天", "几点以后").map { Blank(it) })))
        }, past = { listOf(PastTask(LONG, LONG, Outcome.Done, 0, 4000, 80, 1_234_567, true)) }, dots = true) {
            onNodeWithContentDescription(it.t("想让手机做什么？", "What should your phone do?")).performTextInput(LONG)
        },
        Shot("31-long-question", dots = true) {
            show(it, it.state(Phase.Asking).copy(question = it.demo.question.copy(action = LONG, app = WORD, recipient = LONG.take(200), content = LONG + "\n\n\n\n" + LONG)))
        },
        Shot("32-long-choices") { show(it, it.state(Phase.Asking).copy(openQuestion = OpenQuestion(LONG, List(9) { n -> "$n $LONG".take(12 * (n + 1)) }))) },
        Shot("33-long-steps") { show(it, it.state(Phase.Acting).copy(said = LONG, now = LONG, steps = List(80) { n -> it.demo.steps[n % 4].copy(did = "$n $LONG".take(n * 6 + 4)) })) },
        Shot("34-long-result") { show(it, it.state(Phase.Finished).copy(said = LONG, ending = Ending.Done(LONG + "\n" + LONG), canSave = true)) },
        Shot("35-long-shortcut", ports = { lang ->
            val s = Demo(lang).shortcuts.first()
            FakePorts(lang, shortcuts = listOf(s.copy(name = LONG, blanks = s.blanks.map { it.copy(usual = LONG) }, author = LONG, origin = Origin.Imported)))
        }) { onNodeWithContentDescription(it.t("看看「$LONG」", "More about “$LONG”")).reach().performClick() },
        Shot("36-long-edit", ports = { lang ->
            val s = Demo(lang).shortcuts.first()
            FakePorts(lang, shortcuts = listOf(s.copy(name = LONG, blanks = s.blanks.map { it.copy(usual = LONG) })))
        }, dots = true) {
            onNodeWithContentDescription(it.t("看看「$LONG」", "More about “$LONG”")).reach().performClick()
            onNodeWithContentDescription(it.t("改一下", "Edit")).performClick()
        },
        Shot("37-long-import", ports = { lang ->
            val import = Demo(lang).import
            FakePorts(lang).apply {
                this.import = import.copy(import.shortcut.copy(name = LONG, icon = WORD, author = LONG, about = LONG, sentence = "$LONG{${"x".repeat(20)}}$WORD"), List(60) { "$it $LONG" }, List(9) { LONG })
            }
        }) { onNodeWithContentDescription(it.t("打开别人分享的快捷指令", "Open a shared shortcut")).performClick() },
        Shot("38-long-failure") {
            it.testResult = BrainFailure(BrainFailure.Kind.Other, LONG + LONG + LONG)
            settings(it); onNodeWithText("Example Cloud").performClick()
            onNodeWithText(it.t("试一下", "Test it")).performClick()
        },
        Shot("40-long-heard") { hear(it, Hearing.Heard(LONG)) },
        Shot("39-long-details", ports = { FakePorts(it, details = listOf(Detail("a", LONG, LONG, LONG), Detail("b", WORD, WORD, WORD))) }) {
            settings(it); onNodeWithText(it.t("我的资料", "My details")).reach().performClick()
        },
    )

    private fun SkikoComposeUiTest.hear(ports: FakePorts, what: Hearing) { (ports.voice!!.hearing as MutableStateFlow).value = what; waitForIdle() }

    private fun SkikoComposeUiTest.settings(ports: FakePorts) = onNodeWithContentDescription(ports.t("设置", "Settings")).performClick()

    private fun SkikoComposeUiTest.open(ports: FakePorts, zh: String, en: String) =
        onNodeWithContentDescription(if (ports.lang.value == Lang.Zh) "看看「$zh」" else "More about “$en”").reach().performClick()

    protected fun draw(lang: Lang, look: String, dark: Boolean = false, scale: Float = 1f, width: Int = 412, height: Int = 892, glass: Boolean = false, some: List<String>? = null) {
        val folder = File("build/screens/${if (lang == Lang.Zh) "zh" else "en"}-$look").apply { mkdirs() }
        val trouble = mutableListOf<String>()
        // SHOTS=01,06 draws only these, for quick looks while designing.
        val only = System.getenv("SHOTS")?.split(",") ?: if (glass) listOf("01", "06", "10", "13", "16") else some
        for (shot in shots.filter { only == null || it.name.take(2) in only }) {
            val ports = shot.ports(lang)
            onStage(ports, clock, shot.past(ports), width, height, scale, dark, glass, still = true) {
                try {
                    shot.act(this, ports)
                } catch (e: AssertionError) {
                    trouble += "${shot.name}: ${e.message?.lineSequence()?.take(3)?.joinToString(" ")}"
                }
                // Out of the way, or whatever lies under the last tap is drawn as if a mouse were on it.
                onAllNodes(isRoot())[0].performMouseInput { moveTo(Offset(2f, 2f)) }
                waitForIdle()
                ImageIO.write(captureToImage().toAwtImage(), "png", File(folder, "${shot.name}.png"))
                trouble += problems(shot.dots).map { "${shot.name}: $it" }
            }
        }
        assertEquals("", trouble.joinToString("\n"), "$lang $look")
    }

    private fun SkikoComposeUiTest.problems(dots: Boolean): List<String> {
        val out = mutableListOf<String>()
        for (node in onAllNodes(hasClickAction()).fetchSemanticsNodes() + onAllNodes(hasSetTextAction()).fetchSemanticsNodes()) {
            val name = node.name()
            if (name.isBlank()) out += "something to press has no name: ${node.config}"
            val touch = node.touchBoundsInRoot
            // Scrolled half out of sight is not too small.
            if (node.boundsInRoot.height * node.boundsInRoot.width > 0 && !node.isCut() && (touch.width < 95f || touch.height < 95f)) out += "too small to hit: $name ${touch.size / 2f}"
        }
        // What is inside a field of one line scrolls sideways; that is not a mistake.
        fun texts(node: SemanticsNode): List<SemanticsNode> =
            listOf(node) + if (SemanticsActions.SetText in node.config) emptyList() else node.children.flatMap(::texts)
        for (root in onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()) for (node in texts(root)) {
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            // hasVisualOverflow also counts fractions of a pixel.
            // A line that mixes two fonts can be a hair taller than its box (91 of 94 px on Linux). That cuts no letter.
            for (l in layouts) if (l.size.height < l.multiParagraph.height - maxOf(2f, l.multiParagraph.height / l.lineCount * 0.05f) || l.multiParagraph.didExceedMaxLines && !dots) out += "text is cut off (${l.size.height} of ${l.multiParagraph.height} px): ${l.layoutInput.text}"
            for (l in layouts) if (l.lineCount > 2 && l.size.width < 60) out += "squeezed: ${l.layoutInput.text}"
            if (node.layoutInfo.isPlaced && (node.positionInRoot.x < -1 || node.positionInRoot.x + node.size.width > root.size.width + 1)) out += "runs off the side: ${node.name()}"
        }
        return out.distinct()
    }

    private fun SemanticsNode.isCut() = boundsInRoot.height < size.height - 1 || boundsInRoot.width < size.width - 1

    private fun SemanticsNode.name(): String =
        config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
}

// Four classes, so that they can be drawn at the same time.
class LightPicturesTest : Pictures() {
    @Test fun chineseLight() = draw(Lang.Zh, "light")
    @Test fun englishLight() = draw(Lang.En, "light")
    @Test fun lowWindow() = draw(Lang.En, "low", scale = 2f, width = 700, height = 280, some = listOf("05", "06", "07", "08", "09", "31", "32"))
}

class DarkPicturesTest : Pictures() {
    @Test fun chineseDark() = draw(Lang.Zh, "dark", dark = true)
    @Test fun englishDark() = draw(Lang.En, "dark", dark = true)
}

class LargePicturesTest : Pictures() {
    @Test fun chineseLarge() = draw(Lang.Zh, "large", scale = 2f)
    @Test fun englishLarge() = draw(Lang.En, "large", scale = 2f)
    @Test fun smallPhone() = draw(Lang.En, "small", scale = 1.3f, width = 320, height = 568)
}

/**
 * Bent light takes a computer without a graphics card seconds for each picture. So most are drawn as for owners who asked
 * their phone for less transparency, and the glass itself only on the screens that show most of it.
 */
class OddPicturesTest : Pictures() {
    @Test fun lyingPhone() = draw(Lang.Zh, "lying", width = 844, height = 390)
    @Test fun tablet() = draw(Lang.En, "tablet", width = 1180, height = 820)
    @Test fun glassLight() = draw(Lang.Zh, "glass-light", glass = true)
    @Test fun glassDark() = draw(Lang.Zh, "glass-dark", dark = true, glass = true)
}
