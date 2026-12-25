package dev.phoneagent.ui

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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.OpenQuestion
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
private class Shot(
    val name: String,
    val ports: (Lang) -> FakePorts = { FakePorts(it) },
    val past: (FakePorts) -> List<PastTask> = { it.demo.past(0) },
    val act: suspend SkikoComposeUiTest.(FakePorts) -> Unit = {},
)

/** Draws every screen into ui/build/screens, and checks on each that nothing is cut off, too small to hit or without a name. */
@OptIn(ExperimentalTestApi::class)
class PicturesTest {
    private fun FakePorts.t(zh: String, en: String) = if (lang.value == Lang.Zh) zh else en

    private fun SkikoComposeUiTest.show(ports: FakePorts, state: AgentState) {
        val agent = ports.agent.state as MutableStateFlow
        agent.value = state.copy(phase = Phase.Thinking, question = null, openQuestion = null, handOver = null, ending = null)
        waitForIdle()
        clock.now += 48_000
        agent.value = state
        waitForIdle()
    }

    private val clock = HandClock()

    private fun FakePorts.state(phase: Phase) = AgentState(phase, "t", demo.said, steps = demo.steps, usage = demo.usage)

    private val shots = listOf(
        Shot("01-home"),
        Shot("02-home-first-time", past = { emptyList() }),
        Shot("03-home-typed") { onNodeWithContentDescription(it.t("说一句话，手机自己做", "Say it. Your phone does it.")).performTextInput(it.demo.said) },
        Shot("04-home-not-ready", ports = { FakePorts(it, settings = Settings(lang = it, setupDone = true), shortcuts = Demo(it).shortcuts.take(2)) }),
        Shot("05-running") { show(it, it.state(Phase.Acting).copy(now = it.t("正在点「发送」", "Tapping “Send”"))) },
        Shot("06-question") { show(it, it.state(Phase.Asking).copy(question = it.demo.question)) },
        Shot("07-question-serious") { show(it, it.state(Phase.Asking).copy(question = it.demo.serious)) },
        Shot("08-open-question") { show(it, it.state(Phase.Asking).copy(openQuestion = OpenQuestion(it.demo.choiceText, it.demo.choices))) },
        Shot("09-hand-over") { show(it, it.state(Phase.HandedOver).copy(handOver = it.demo.handOver)) },
        Shot("10-finished") { show(it, it.state(Phase.Finished).copy(steps = it.demo.steps + it.demo.sent, ending = it.demo.done, canSave = true)) },
        Shot("11-finished-unsure") {
            show(it, it.state(Phase.Finished).copy(steps = it.demo.steps + it.demo.sent, ending = it.demo.unsure))
            onNodeWithText(it.t("看看它做了什么", "See what it did")).performScrollTo().performClick()
        },
        Shot("12-stopped") { show(it, it.state(Phase.Finished).copy(ending = it.demo.stopped)) },
        Shot("13-save") {
            show(it, it.state(Phase.Finished).copy(ending = it.demo.done, canSave = true))
            onNodeWithText(it.t("存成快捷", "Save as shortcut")).performClick()
        },
        Shot("14-save-every-day") {
            show(it, it.state(Phase.Finished).copy(ending = it.demo.done, canSave = true))
            onNodeWithText(it.t("存成快捷", "Save as shortcut")).performClick()
            onNodeWithContentDescription(it.t("谁: 妈妈", "who: Mom")).performClick()
            onNodeWithText(it.t("到点自己开始", "At a set time")).performScrollTo().performClick()
            onNodeWithText("07:30").performScrollTo().performClick()
            onNodeWithText(it.t("到点时手机锁着的话", "If the phone is locked"), substring = true).performScrollTo()
        },
        Shot("15-shortcut") { open(it, "报平安", "I’m home") },
        Shot("16-shortcut-below") {
            open(it, "报平安", "I’m home")
            onNodeWithText(it.t("5 步", "5 steps")).performScrollTo().performClick()
            onNodeWithText(it.t("删掉这个快捷", "Delete shortcut")).performScrollTo()
        },
        Shot("17-edit") { open(it, "报平安", "I’m home"); onNodeWithContentDescription(it.t("改一下", "Edit")).performClick() },
        Shot("18-import") { onNodeWithContentDescription(it.t("打开别人分享的快捷", "Open a shared shortcut")).performClick() },
        Shot("19-details") { settings(it); onNodeWithText(it.t("我的资料", "My details")).performScrollTo().performClick() },
        Shot("20-details-new") {
            settings(it); onNodeWithText(it.t("我的资料", "My details")).performScrollTo().performClick()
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
            onNodeWithText(it.t("删掉这个快捷", "Delete shortcut")).performScrollTo().performClick()
        },
    )

    private fun SkikoComposeUiTest.settings(ports: FakePorts) = onNodeWithContentDescription(ports.t("设置", "Settings")).performClick()

    private fun SkikoComposeUiTest.open(ports: FakePorts, zh: String, en: String) =
        onNodeWithContentDescription(if (ports.lang.value == Lang.Zh) "看看「$zh」" else "More about “$en”").performScrollTo().performClick()

    @Test fun chineseLight() = draw(Lang.Zh, "light")
    @Test fun chineseDark() = draw(Lang.Zh, "dark", dark = true)
    @Test fun chineseLarge() = draw(Lang.Zh, "large", scale = 2f)
    @Test fun englishLight() = draw(Lang.En, "light")
    @Test fun englishDark() = draw(Lang.En, "dark", dark = true)
    @Test fun englishLarge() = draw(Lang.En, "large", scale = 2f)
    @Test fun smallPhone() = draw(Lang.En, "small", scale = 1.3f, width = 320, height = 568)
    @Test fun lyingPhone() = draw(Lang.Zh, "lying", width = 844, height = 390)
    @Test fun tablet() = draw(Lang.En, "tablet", width = 1180, height = 820)

    private fun draw(lang: Lang, look: String, dark: Boolean = false, scale: Float = 1f, width: Int = 412, height: Int = 892) {
        val folder = File("build/screens/${if (lang == Lang.Zh) "zh" else "en"}-$look").apply { mkdirs() }
        val trouble = mutableListOf<String>()
        for (shot in shots) {
            val ports = shot.ports(lang)
            onStage(ports, clock, shot.past(ports), width, height, scale, dark) {
                try {
                    shot.act(this, ports)
                } catch (e: AssertionError) {
                    trouble += "${shot.name}: ${e.message?.lineSequence()?.take(3)?.joinToString(" ")}"
                }
                // Out of the way, or whatever lies under the last tap is drawn as if a mouse were on it.
                onAllNodes(isRoot())[0].performMouseInput { moveTo(Offset(2f, 2f)) }
                waitForIdle()
                ImageIO.write(captureToImage().toAwtImage(), "png", File(folder, "${shot.name}.png"))
                trouble += problems().map { "${shot.name}: $it" }
            }
        }
        assertEquals("", trouble.joinToString("\n"), "$lang $look")
    }

    private fun SkikoComposeUiTest.problems(): List<String> {
        val out = mutableListOf<String>()
        for (node in onAllNodes(hasClickAction()).fetchSemanticsNodes() + onAllNodes(hasSetTextAction()).fetchSemanticsNodes()) {
            val name = node.name()
            if (name.isBlank()) out += "something to press has no name: ${node.config}"
            val touch = node.touchBoundsInRoot
            // Scrolled half out of sight is not too small.
            if (node.boundsInRoot.height * node.boundsInRoot.width > 0 && !node.isCut() && (touch.width < 95f || touch.height < 87f)) out += "too small to hit: $name ${touch.size / 2f}"
        }
        // What is inside a field of one line scrolls sideways; that is not a mistake.
        fun texts(node: SemanticsNode): List<SemanticsNode> =
            listOf(node) + if (SemanticsActions.SetText in node.config) emptyList() else node.children.flatMap(::texts)
        for (root in onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()) for (node in texts(root)) {
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            // hasVisualOverflow also counts fractions of a pixel.
            for (l in layouts) if (l.size.height < l.multiParagraph.height - 2 || l.multiParagraph.didExceedMaxLines) out += "text is cut off: ${l.layoutInput.text}"
            for (l in layouts) if (l.lineCount > 2 && l.size.width < 60) out += "squeezed: ${l.layoutInput.text}"
            if (node.layoutInfo.isPlaced && (node.positionInRoot.x < -1 || node.positionInRoot.x + node.size.width > root.size.width + 1)) out += "runs off the side: ${node.name()}"
        }
        return out.distinct()
    }

    private fun SemanticsNode.isCut() = boundsInRoot.height < size.height - 1 || boundsInRoot.width < size.width - 1

    private fun SemanticsNode.name(): String =
        config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
}
