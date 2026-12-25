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

/*
 * One idea carries every screen: a sentence with blanks. What the owner can fill in or change is highlighted,
 * like a word under a marker pen, and so is the one button to press next. Nothing else uses that colour,
 * and red means Stop and nothing else.
 *
 * Each screen is paper above (what was said, what happened) and a desk below (where the hand is).
 */

/** Colours of one surface. Components read them through [tone] and so work on the paper and on the desk. */
@Immutable
class Tone(val back: Color, val card: Color, val text: Color, val soft: Color, val line: Color)

@Immutable
class Palette(val paper: Tone, val desk: Tone, val mark: Color, val onMark: Color, val stop: Color, val onStop: Color, val dark: Boolean)

private val Ink = Color(0xFF0E1B47)
private val Mark = Color(0xFF8CB9FF)

val LightPalette = Palette(
    paper = Tone(Color(0xFFF1F5FD), Color.White, Ink, Color(0xFF55608A), Color(0xFFD3DCF0)),
    desk = Tone(Ink, Color(0xFF1D2D66), Color(0xFFF4F7FF), Color(0xFFACB9E0), Color(0xFF35467F)),
    mark = Mark, onMark = Ink, stop = Color(0xFFC9344A), onStop = Color.White, dark = false,
)

val DarkPalette = Palette(
    paper = Tone(Color(0xFF070D22), Color(0xFF111A3A), Color(0xFFE9EEFC), Color(0xFF9DAAD2), Color(0xFF25315C)),
    desk = Tone(Color(0xFF14204D), Color(0xFF22316A), Color(0xFFF4F7FF), Color(0xFFACB9E0), Color(0xFF3A4B87)),
    mark = Mark, onMark = Ink, stop = Color(0xFFC9344A), onStop = Color.White, dark = true,
)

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
    val display = style(34, 46, growth = 0.4f, FontWeight.SemiBold)
    val sentence = style(27, 40, growth = 0.5f, FontWeight.Medium)
    val line = style(21, 32, growth = 0.7f, FontWeight.Medium)
    val title = style(18, 26, growth = 0.8f, FontWeight.SemiBold)
    val body = style(16, 25)
    val small = style(14, 21)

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
        primary = colours.paper.text, onPrimary = colours.paper.back, background = colours.paper.back, onBackground = colours.paper.text,
        surface = colours.paper.card, onSurface = colours.paper.text, surfaceContainer = colours.paper.card,
    )
    Language(lang, chosen) {
        MaterialTheme(colorScheme = scheme) {
            CompositionLocalProvider(
                LocalPalette provides colours,
                LocalTone provides colours.paper,
                LocalType provides Type(font, lang, LocalDensity.current),
                LocalLang provides lang,
                LocalTextSelectionColors provides TextSelectionColors(colours.mark, colours.mark.copy(alpha = 0.4f)),
                content = content,
            )
        }
    }
}
