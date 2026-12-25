package dev.phoneagent.ui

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
import dev.phoneagent.core.contract.Lang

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

private val Ink = Color(0xFF1B2A24)
private val Mark = Color(0xFFFFB454)

val LightPalette = Palette(
    paper = Tone(Color(0xFFF1F4F0), Color.White, Ink, Color(0xFF56655D), Color(0xFFD5DCD5)),
    desk = Tone(Ink, Color(0xFF2A3B34), Color(0xFFF3F6F2), Color(0xFFABBAB2), Color(0xFF41534B)),
    mark = Mark, onMark = Ink, stop = Color(0xFFC63A2E), onStop = Color.White, dark = false,
)

val DarkPalette = Palette(
    paper = Tone(Color(0xFF0D1310), Color(0xFF18211C), Color(0xFFEAEFEA), Color(0xFF9DADA4), Color(0xFF2C3933)),
    desk = Tone(Color(0xFF1E2B25), Color(0xFF2B3B34), Color(0xFFF3F6F2), Color(0xFFABBAB2), Color(0xFF435850)),
    mark = Mark, onMark = Ink, stop = Color(0xFFC63A2E), onStop = Color.White, dark = true,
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
