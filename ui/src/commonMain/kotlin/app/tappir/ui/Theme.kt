package app.tappir.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tappir.core.contract.Lang

@Immutable
class Tone(val back: Color, val card: Color, val text: Color, val soft: Color, val line: Color)

@Immutable
class Palette(val dark: Boolean) {
    private fun pair(light: Long, night: Long) = Color(if (dark) night else light)

    val paper = Tone(
        pair(0xFFF5F7FC, 0xFF090F1E), pair(0xFFFFFFFF, 0xFF131F35), pair(0xFF101C34, 0xFFF2F5FF),
        pair(0xFF535F76, 0xFFA9B7CF), pair(0x1C12264B, 0x24CAD9FF),
    )
    val raised = pair(0xFFFAFBFE, 0xFF0E1729)
    val blue = pair(0xC2AECBFF, 0x802A58C4)
    val cyan = pair(0x99B2ECFA, 0x5C157A9E)
    val violet = pair(0x80D5CCFF, 0x574A3FB0)
    val edge = pair(0x0F193463, 0x14DEEAFF)
    val field = pair(0xFFEDF1F8, 0xFF1C2A43)
    val tint = pair(0x6BFFFFFF, 0x8C1B2A52)
    val dense = pair(0xEBFFFFFF, 0xF2111C30)
    val rim = pair(0xD9FFFFFF, 0x33FFFFFF)
    val primary = pair(0xFF2056DC, 0xFF8CBAFF)
    val onPrimary = pair(0xFFFFFFFF, 0xFF081632)
    val tokenFill = pair(0xFFD2E2FF, 0xFF1F3D6E)
    val tokenText = pair(0xFF1547B8, 0xFFB6D4FF)
    val stop = pair(0xFFFFE7EB, 0xFF4C202B)
    val onStop = pair(0xFFBC2941, 0xFFFFABAF)
    /** The track of a switch that is off, and the thumb of one that is on. */
    val off = pair(0xFFD5DCEA, 0xFF33425F)
    val thumbOn = pair(0xFFFFFFFF, 0xFF081632)
    val destructive = pair(0xFFBE2C40, 0xFFFF919B)
    val success = pair(0xFF107353, 0xFF65DEB0)
    val attention = pair(0xFF925700, 0xFFFFC875)
}

val LightPalette = Palette(false)
val DarkPalette = Palette(true)

/**
 * Reading text follows the owner's text size all the way. What is large already grows more slowly, as Android 14
 * does it too; otherwise a headline at 200 % leaves room for nothing else.
 */
@Immutable
class Type(font: FontFamily, lang: Lang, private val density: Density) {
    // The locale picks Chinese letter shapes; without it some systems draw the Japanese ones.
    private val base = TextStyle(
        fontFamily = font, localeList = LocaleList(if (lang == Lang.Zh) "zh-Hans-CN" else "en-US"), lineBreak = LineBreak.Paragraph,
    )
    private val zh = lang == Lang.Zh
    private val tracking = if (zh) 0.sp else (-0.4).sp
    val display = style(if (zh) 32 else 34, if (zh) 43 else 41, 0.4f, FontWeight.Bold).copy(letterSpacing = tracking)
    val result = style(if (zh) 29 else 30, if (zh) 40 else 37, 0.45f, FontWeight.Bold).copy(letterSpacing = tracking)
    val sentence = style(if (zh) 25 else 26, if (zh) 38 else 35, 0.5f, FontWeight.Medium)
    val line = style(if (zh) 21 else 22, if (zh) 30 else 28, 0.7f, FontWeight.SemiBold)
    val title = style(17, if (zh) 24 else 22, weight = FontWeight.SemiBold)
    val fact = style(19, if (zh) 28 else 25, weight = FontWeight.Medium)
    val body = style(17, if (zh) 26 else 23)
    val small = style(15, if (zh) 23 else 21)
    val foot = style(13, if (zh) 20 else 18)

    private fun style(size: Int, height: Int, growth: Float = 1f, weight: FontWeight = FontWeight.Normal): TextStyle {
        val limit = 1 + (density.fontScale - 1).coerceAtLeast(0f) * growth
        fun capped(value: Int) = with(density) { minOf(value.sp.toDp(), value.dp * limit).toSp() }
        return base.copy(fontSize = capped(size), lineHeight = capped(height), fontWeight = weight)
    }

    /** Emoji on the owner's cards are pictures, not text: they keep their size. */
    fun emoji(size: Dp) = with(density) { base.copy(fontSize = size.toSp(), lineHeight = (size * 1.3f).toSp()) }
}

val LocalPalette = staticCompositionLocalOf { LightPalette }
val LocalTone = staticCompositionLocalOf { LightPalette.paper }
val LocalType = staticCompositionLocalOf { Type(FontFamily.Default, Lang.Zh, Density(1f)) }
val LocalLang = staticCompositionLocalOf { Lang.Zh }

val palette: Palette @Composable get() = LocalPalette.current
val tone: Tone @Composable get() = LocalTone.current
val type: Type @Composable get() = LocalType.current

@Composable
fun AppTheme(
    lang: Lang,
    dark: Boolean = isSystemInDarkTheme(),
    font: FontFamily = FontFamily.Default,
    /** False when [lang] is simply the phone's own language. */
    chosen: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colours = if (dark) DarkPalette else LightPalette
    // Material supplies ripples and menus only; it gets our colours so that nothing of its own shows through.
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colours.primary, onPrimary = colours.onPrimary, background = colours.paper.back, onBackground = colours.paper.text,
        surface = colours.paper.card, onSurface = colours.paper.text, surfaceContainer = colours.paper.card,
    )
    Language(lang, chosen) {
        MaterialTheme(colorScheme = scheme) {
            CompositionLocalProvider(
                LocalPalette provides colours,
                LocalTone provides colours.paper,
                LocalType provides Type(font, lang, LocalDensity.current),
                LocalLang provides lang,
                LocalTextSelectionColors provides TextSelectionColors(colours.primary, colours.primary.copy(alpha = 0.4f)),
                content = content,
            )
        }
    }
}
