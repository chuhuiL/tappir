package dev.phoneagent.app.control

import java.text.Normalizer

internal enum class Landed { Yes, Changed, No }

/**
 * Compares what the field says now with what was typed. Many fields tidy up what they are given: a phone number gets
 * spaces, a full-width letter becomes a normal one. That still counts. A cut or replaced text doesn't.
 */
internal fun landed(wanted: String, before: String?, now: String?): Landed = when {
    now == null -> Landed.Changed
    plain(now) == plain(wanted) -> Landed.Yes
    now == before -> Landed.No
    else -> Landed.Changed
}

private fun plain(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).let { n ->
    val words = n.filter { !it.isWhitespace() && it != '\u200b' }
    // Phone and card numbers are compared without dashes and brackets. Elsewhere a sign can change the meaning.
    if (words.count { it.isDigit() } >= 7 && words.none { it.isLetter() }) words.filter { it !in "-()" } else words
}
