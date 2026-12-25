package dev.phoneagent.core.shortcut

/** Reads times, lengths of time and numbers the way people say them, in Chinese and English. No guessing: null when unsure. */
internal object Spoken {
    data class Time(val hour: Int, val minute: Int) {
        fun show(part: String): String? = when (part) {
            "h" -> "$hour"
            "hh" -> two(hour)
            "m" -> "$minute"
            "mm" -> two(minute)
            "h:mm" -> "$hour:${two(minute)}"
            "hh:mm" -> "${two(hour)}:${two(minute)}"
            else -> null
        }
    }

    /** A time or a length of time inside a sentence. */
    data class Found<T>(val words: String, val at: Int, val value: T)

    private const val CN = "零〇一二两三四五六七八九十"
    private const val DAY_PART = "凌晨|清晨|早晨|早上|上午|中午|下午|傍晚|晚上|夜里|半夜"
    private const val CN_MINUTE = "[二三四五]?十[一二三四五六七八九]?分?|[零〇][一二三四五六七八九]分?|[一二三四五六七八九]分"
    private val chineseTime = Regex(
        "($DAY_PART)?\\s?([0-9]{1,2}|[$CN]{1,3})\\s?(?:[点點](?:(半|一刻|三刻|[0-9]{1,2}\\s?分?|$CN_MINUTE)|[钟整])?|[:：]([0-5][0-9]))",
    )
    private val englishTime = Regex("([0-9]{1,2})(?:[:.]([0-5][0-9]))?\\s?([ap])\\.?m\\b\\.?|([0-9]{1,2}):([0-5][0-9])", RegexOption.IGNORE_CASE)
    private val length = Regex(
        "(半|[0-9]{1,4}(?:\\.5)?|[$CN]{1,3})\\s?个?(半)?(小时|钟头|分钟|分|秒钟?|hours?|hrs?|h|minutes?|mins?|seconds?|secs?|s)(?![a-z点])",
        RegexOption.IGNORE_CASE,
    )

    fun time(text: String): Time? = times(text.trim()).singleOrNull()?.takeIf { it.words.length == text.trim().length }?.value
        ?: number(text)?.takeIf { it in 0..23 }?.let { Time(it, 0) }

    fun times(text: String): List<Found<Time>> {
        val english = englishTime.findAll(text).filter { alone(text, it) }.mapNotNull { m ->
            val (h, min, half, h24, min24) = m.destructured
            val t = if (h24.isNotEmpty()) clock(h24.toInt(), min24.toInt()) else {
                val hour = h.toInt()
                if (hour !in 1..12) null else clock(hour % 12 + if (half.equals("p", true)) 12 else 0, min.ifEmpty { "0" }.toInt())
            }
            t?.let { Found(m.value, m.range.first, it) }
        }.toList()
        val chinese = chineseTime.findAll(text).filter { alone(text, it) }.mapNotNull { m ->
            val (day, h, min, colon) = m.destructured
            val hour = number(h) ?: return@mapNotNull null
            val minute = when {
                colon.isNotEmpty() -> colon.toInt()
                min.isEmpty() -> 0
                min == "半" -> 30
                min == "一刻" -> 15
                min == "三刻" -> 45
                else -> number(min.trimEnd('分').trim().trimStart('零', '〇')) ?: return@mapNotNull null
            }
            afterDayPart(day, hour)?.let { clock(it, minute) }?.let { Found(m.value.trim(), m.range.first + m.value.indexOf(m.value.trim()), it) }
        }.toList()
        // "早上 7:30" is found twice: keep the longer reading.
        return (chinese + english).sortedByDescending { it.words.length }.fold(emptyList<Found<Time>>()) { kept, f ->
            if (kept.any { f.at < it.at + it.words.length && it.at < f.at + f.words.length }) kept else kept + f
        }.sortedBy { it.at }
    }

    /** "半小时" is 1800, "一个半小时" is 5400. A number alone counts minutes, as people do for a timer. */
    fun seconds(text: String): Int? = lengths(text.trim()).singleOrNull()?.takeIf { it.words.length == text.trim().length }?.value
        ?: number(text)?.let { it * 60 }

    /** Null for "30秒": half a minute is not a number of minutes. */
    fun minutes(text: String): Int? = seconds(text)?.takeIf { it % 60 == 0 }?.let { it / 60 }

    /** Lengths of time in seconds. */

    fun lengths(text: String): List<Found<Int>> = length.findAll(text).filter { alone(text, it) }.mapNotNull { m ->
        val (n, half, unit) = m.destructured
        val each = when (unit[0].lowercaseChar()) { '小', '钟', 'h' -> 3600; '分', 'm' -> 60; else -> 1 }
        if (each == 1 && (half.isNotEmpty() || n == "半" || n.endsWith(".5"))) return@mapNotNull null
        val whole = when {
            n == "半" -> each / 2
            n.endsWith(".5") -> n.dropLast(2).toInt() * each + each / 2
            else -> (number(n) ?: return@mapNotNull null) * each
        }
        Found(m.value, m.range.first, whole + if (half.isNotEmpty()) each / 2 else 0)
    }.toList()

    /** 0 to 9999, in digits or in Chinese up to 99. A percent sign may follow. */
    fun number(text: String): Int? {
        val t = text.trim().removeSuffix("%").trim()
        if (t.isEmpty()) return null
        if (t.all { it in '0'..'9' }) return t.takeIf { it.length <= 4 }?.toInt()
        if (t.any { it !in CN }) return null
        val digits = t.map { digit(it) }
        val ten = digits.indexOf(10)
        return when {
            ten < 0 -> digits.singleOrNull()
            digits.count { it == 10 } > 1 || ten > 1 || digits.size - ten > 2 -> null
            else -> (if (ten == 0) 1 else digits[0]) * 10 + (digits.getOrNull(ten + 1) ?: 0)
        }
    }

    private fun digit(c: Char) = when (c) { '零', '〇' -> 0; '两' -> 2; else -> "一二三四五六七八九十".indexOf(c) + 1 }

    private fun afterDayPart(day: String, hour: Int): Int? = when (day) {
        "" -> hour
        "下午", "傍晚" -> if (hour < 12) hour + 12 else hour
        "晚上", "夜里", "半夜" -> when { hour == 12 -> 0; hour in 5..11 -> hour + 12; else -> hour }
        "中午" -> if (hour in 1..3) hour + 12 else hour
        else -> if (hour == 12 && day == "凌晨") 0 else hour
    }

    private fun clock(h: Int, m: Int) = if (h in 0..23 && m in 0..59) Time(h, m) else null

    /** Not a piece of a longer number: 17:305, 1.5. */
    private fun alone(text: String, m: MatchResult): Boolean {
        val before = text.getOrNull(m.range.first - 1)
        val after = text.getOrNull(m.range.last + 1)
        val first = m.value.trimStart().first()
        return !(first in '0'..'9' && before != null && (before in '0'..'9' || before == ':' || before == '.')) &&
            !(m.value.last() in '0'..'9' && after != null && (after in '0'..'9' || after == ':'))
    }

    private fun two(n: Int) = n.toString().padStart(2, '0')
}
