@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package app.tappir.ui
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.platform.Font
import app.tappir.core.contract.*
import java.io.File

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


fun main(args: Array<String>) {
    val lang = if ("en" in args) Lang.En else Lang.Zh
    val ports = FakePorts(lang)
    val d = ports.demo
    val font = pictureFont(lang)
    for (n in args.filter { it.first().isDigit() }) {
        val scene = ImageComposeScene(824, 1784, Density(2f)) {
            androidx.compose.runtime.CompositionLocalProvider(dev.chrisbanes.haze.glass.LocalGlassAccessibilitySettings provides dev.chrisbanes.haze.glass.GlassAccessibilitySettings(reduceTransparency = true)) { AppTheme(lang, "dark" in args, font) {
                val state = AgentState(Phase.Acting, "t", d.said, steps = d.steps, usage = d.usage)
                when(n) {
                    "01", "02", "03" -> HomeScreen(if(n=="03") d.said else "", {}, d.shortcuts, if(n=="02") emptyList() else d.past(0), Demo.brains.first(), null, {},{},{},{},{},{},{},{})
                    "05" -> RunningScreen(state.copy(now = "正在输入短信内容"), 0L, {48000}, {}) {}
                    "06" -> RunningScreen(state.copy(phase = Phase.Asking, question = d.question),null,{0},{}){}
                    "10" -> FinishedScreen(state.copy(phase=Phase.Finished, ending=d.done,canSave=true),null,{},{},{})
                    "13" -> SaveScreen(d.draft,Platform.Android,{}){_,_->}
                    "15" -> ShortcutScreen(d.shortcuts.first(), Platform.Android, {}, {}, {}, {}, {}, {})
                    "21" -> SettingsScreen(ports.settings.settings.value,ports.setup.value,Platform.Android,{},{},{},{},{})
                    "24" -> SetupPage(SetupStepId.Control, Platform.Android,"1 / 2",{},{},{})
                }
            }
        } }
        repeat(16) { scene.render(it * 80_000_000L).close() }
        File("ui/build/$n.png").writeBytes(scene.render(1400000000L).encodeToData()!!.bytes)
        scene.close()
    }
}
