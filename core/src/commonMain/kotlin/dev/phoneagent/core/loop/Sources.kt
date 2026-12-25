package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Screen

/**
 * Knows every long number, mail address and code that the owner said or that stood on a screen in this task.
 * Models fill gaps with plausible numbers: ours sent a message to 13800138000 without ever looking one up.
 * The model's own notes are not a source. Kept in memory only.
 */
class Sources {
    private val numbers = mutableSetOf<String>()
    private val words = mutableSetOf<String>()

    fun heard(text: String) {
        val plain = halfWidth(text)
        NUMBER.findAll(plain).forEach { m -> digits(m.value).let { if (it.length >= LONG) numbers += it } }
        MAIL.findAll(plain).forEach { words += it.value.lowercase() }
        WORD.findAll(plain.replace(" ", "")).forEach { words += it.value.lowercase() }
        WORD.findAll(plain).forEach { words += it.value.lowercase() }
    }

    fun saw(screen: Screen) {
        heard(screen.title)
        for (e in screen.elements) {
            heard(e.text)
            heard(e.content)
            heard(e.hint)
        }
    }

    /** The first number, address or code in [text] that came from nowhere, or null. */
    fun unknownIn(text: String, thisYear: Int): String? {
        val plain = halfWidth(text)
        MAIL.findAll(plain).firstOrNull { it.value.lowercase() !in words }?.let { return it.value }
        val rest = DATE.replace(MAIL.replace(plain, " "), " ")
        for (m in NUMBER.findAll(rest)) {
            val all = digits(m.value)
            if (all.length < LONG || known(all)) continue
            val parts = m.value.split(NOT_DIGIT).filter { it.isNotEmpty() }
            // "3 1200" is two numbers, "138 0013 8000" is one. A part has to be known as a whole.
            fun fine(part: String) = (if (parts.size > 1) part in numbers else known(part)) || part.toIntOrNull() in thisYear - 1..thisYear + 5
            val long = parts.filter { it.length >= LONG }
            if (long.any { !fine(it) } || long.isEmpty() && all.length >= PHONE) return m.value
        }
        return WORD.findAll(rest).map { it.value }.firstOrNull { w ->
            w.count(Char::isDigit) >= 3 && w.any(Char::isLetter) && words.none { it.contains(w.lowercase()) }
        }
    }

    private fun known(digits: String) = numbers.any { it.contains(digits) }

    private companion object {
        const val LONG = 4
        const val PHONE = 7
        val NUMBER = Regex("""\d(?:[ ,\-()]{0,2}\d)*""")
        val NOT_DIGIT = Regex("""\D+""")
        val MAIL = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)+""")
        val WORD = Regex("""[A-Za-z0-9]{4,}""")

        /** Dates are worked out from "today", so they need no source. */
        val DATE = Regex("""(?:19|20)\d\d[-/.]\d{1,2}[-/.]\d{1,2}""")

        fun digits(s: String) = s.filter(Char::isDigit)

        fun halfWidth(s: String) = buildString(s.length) {
            for (c in s) append(if (c in '！'..'～') c - 0xFEE0 else if (c == '　' || c == '\u00A0') ' ' else c)
        }
    }
}
