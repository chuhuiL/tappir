package app.tappir.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import app.tappir.core.contract.Clock
import app.tappir.core.contract.Lang
import app.tappir.core.contract.TextFiles
import dev.chrisbanes.haze.glass.GlassAccessibilitySettings
import dev.chrisbanes.haze.glass.LocalGlassAccessibilitySettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.EmptyCoroutineContext

class MemoryFiles(val files: MutableMap<String, String> = mutableMapOf()) : TextFiles {
    override suspend fun read(name: String) = files[name]
    override suspend fun write(name: String, text: String) { files[name] = text }
    override suspend fun delete(name: String) { files -= name }
    override suspend fun names(folder: String) = files.keys.filter { it.startsWith(folder) }
}

/** Fonts close to those of a phone, when this machine has them. Only the look of the pictures depends on it. */
private fun pictureFont(lang: Lang): FontFamily {
    val file = File(if (lang == Lang.Zh) "C:/Windows/Fonts/NotoSansSC-VF.ttf" else "C:/Windows/Fonts/SegUIVar.ttf")
    if (!file.exists()) {
        // On Linux: the packages fonts-roboto-unhinted and fonts-noto-cjk. Other fallback fonts are wider than a phone's.
        val linux = if (lang == Lang.Zh) listOf("Regular" to 400, "Medium" to 500, "Bold" to 600).map { (n, w) -> File("/usr/share/fonts/opentype/noto/NotoSansCJK-$n.ttc") to w }
        else listOf("Regular" to 400, "Medium" to 500, "Bold" to 600).map { (n, w) -> File("/usr/share/fonts/truetype/roboto/unhinted/RobotoTTF/Roboto-$n.ttf") to w }
        return linux.filter { it.first.exists() }.map { (f, w) -> Font(f, FontWeight(w)) }.ifEmpty { return FontFamily.Default }.let(::FontFamily)
    }
    return FontFamily(listOf(400, 500, 600, 700).map { Font(file, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })
}

class HandClock(var now: Long = 0) : Clock { override fun nowMs() = now }

/** As on a phone with "Remove animations": the test draws the whole screen again for every frame of an animation. */
private object Still : MotionDurationScale { override val scaleFactor = 0f }

@OptIn(ExperimentalTestApi::class)
fun onStage(
    ports: FakePorts,
    clock: HandClock = HandClock(),
    past: List<PastTask> = ports.demo.past(0),
    width: Int = 412,
    height: Int = 892,
    fontScale: Float = 1f,
    dark: Boolean = false,
    glass: Boolean = false,
    still: Boolean = false,
    act: suspend SkikoComposeUiTest.() -> Unit,
) = runSkikoComposeUiTest(Size(width * 2f, height * 2f), Density(2f, fontScale), if (still) Still else EmptyCoroutineContext) {
    stage = this
    GlassCare.always = glass
    val files = MemoryFiles(mutableMapOf(PastTasks.FILE to PastTasks.encode(past)))
    val tasks = PastTasks(ports.agent, CoroutineScope(Dispatchers.Unconfined), files, clock)
    val font = pictureFont(ports.lang.value)
    setContent {
        CompositionLocalProvider(LocalGlassAccessibilitySettings provides GlassAccessibilitySettings(reduceTransparency = !glass)) { AppScreens(ports, tasks, dark, font) }
    }
    waitForIdle()
    act()
}


@OptIn(ExperimentalTestApi::class)
private lateinit var stage: SkikoComposeUiTest

/** Scrolls as an owner would: until it lies clear of the keys that float over the page. A finger can't press what is under them. */
@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteraction.reach(): SemanticsNodeInteraction {
    performScrollTo()
    fun edge(tag: String) = stage.onAllNodesWithTag(tag).fetchSemanticsNodes().lastOrNull()?.boundsInRoot
    val at = fetchSemanticsNode().boundsInRoot
    val by = maxOf(0f, at.bottom + 8 - (edge("floating")?.top ?: Float.MAX_VALUE)).takeIf { it > 0 } ?: minOf(0f, at.top - 8 - (edge("navigation")?.bottom ?: 0f))
    val page = generateSequence(fetchSemanticsNode()) { it.parent }.lastOrNull { SemanticsActions.ScrollBy in it.config }
    if (by != 0f) page?.config?.get(SemanticsActions.ScrollBy)?.action?.invoke(0f, by)
    stage.waitForIdle()
    return this
}
