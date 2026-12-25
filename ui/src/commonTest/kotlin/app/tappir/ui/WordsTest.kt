package app.tappir.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WordsTest {
    @Test
    fun moneyIsShortAndNeverRoundedToNothing() {
        assertEquals("$3", dollars(3_000_000))
        assertEquals("$0.50", dollars(500_000))
        assertEquals("$0.012", dollars(12_400))
        assertEquals("$1", dollars(999_999))
    }

    @Test
    fun theOwnerSeesWhereTheScreenGoes() {
        assertEquals("api.example.com", host("https://api.example.com/v1"))
        assertEquals("192.168.1.5", host("http://192.168.1.5:11434/v1"))
        // The part before @ is not the address. Showing it would let a shared link pretend to be someone else.
        assertEquals("evil.example", host("https://api.example.com@evil.example/v1"))
        assertEquals("evil.example", host("https://evil.example/@api.example.com"))
        assertEquals("127.example.com", host("https://127.example.com/v1"))
        assertEquals("[2001:db8::1]", host("https://[2001:db8::1]:443/v1"))
        for (here in listOf("", "http://localhost:8080", "http://127.0.0.1:11434/v1", "http://[::1]/")) assertNull(host(here), here)
    }

    @Test
    fun aShortenedTextNeverEndsInHalfAnEmoji() {
        assertEquals("👍👍", "👍👍👍".cut(5))
        assertEquals("👍👍👍", "👍👍👍".cut(6))
        assertEquals("", "👍".cut(1))
    }

    /** 4.5 to 1 is what WCAG asks of ordinary text. */
    @Test
    fun allTextCanBeRead() {
        fun contrast(a: Color, b: Color): Float {
            val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
            return (hi + 0.05f) / (lo + 0.05f)
        }
        for (p in listOf(LightPalette, DarkPalette)) {
            val quiet = listOf(p.paper.back, p.paper.card, p.field)
            val pairs = quiet.flatMap { listOf(p.paper.text to it, p.paper.soft to it) } + (p.onPrimary to p.primary) + (p.tokenText to p.tokenFill) +
                (p.onStop to p.stop) + (p.onPrimary to p.destructive) + listOf(p.success, p.attention, p.destructive, p.primary).map { it to p.paper.card }
            for ((text, back) in pairs) assertTrue(contrast(text, back) >= 4.5f, "$text on $back: ${contrast(text, back)}")
        }
    }
}
