package dev.phoneagent.app.control

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** Reads what a model or a shortcut writes into the blanks of a direct page. Null: not understood, so don't open it. */
internal object PageValues {
    /** [allDay] is true when only a date was given. */
    data class Moment(val at: LocalDateTime, val allDay: Boolean)

    private val DATE = Regex("""^(\d{4})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})日?""")
    private val TIME = Regex("""^[T\s]*(\d{1,2})\s*(?:[:：]\s*(\d{2})(?:[:：]\d{2}(?:\.\d+)?)?|[点时]\s*(?:(\d{1,2})分?)?)$""")

    /** "2026-12-26T15:00", "2026/12/26 15:00", "2026年12月26日 15点", "2026-12-26" and times with an offset. */
    fun moment(text: String, zone: ZoneId): Moment? {
        val s = text.trim()
        try {
            if (s.contains('T') && OFFSET.containsMatchIn(s)) {
                return Moment(OffsetDateTime.parse(s).atZoneSameInstant(zone).toLocalDateTime(), false)
            }
            val date = DATE.find(s) ?: return null
            val (year, month, day) = date.destructured
            val rest = s.substring(date.range.last + 1)
            val midnight = LocalDateTime.of(year.toInt(), month.toInt(), day.toInt(), 0, 0)
            if (rest.isBlank()) return Moment(midnight, true)
            val (hour, minute, spoken) = (TIME.find(rest) ?: return null).destructured
            return Moment(midnight.withHour(hour.toInt()).withMinute((minute + spoken).ifEmpty { "0" }.toInt()), false)
        } catch (_: DateTimeException) {
            return null
        }
    }

    /** Often just "16:00", on the day of the start, or "01:00" on the day after. An end before the start is a mistake. */
    fun end(text: String, start: Moment?, zone: ZoneId): Moment? {
        val from = start?.at ?: return null
        moment(text, zone)?.let { return it.takeIf { end -> end.at >= from || end.allDay && end.at.toLocalDate() == from.toLocalDate() } }
        val sameDay = moment("${from.toLocalDate()} ${text.trim()}", zone) ?: return null
        return if (sameDay.at < from) sameDay.copy(at = sameDay.at.plusDays(1)) else sameDay
    }

    private val OFFSET = Regex("""(Z|[+-]\d{2}:\d{2})$""")

    fun number(text: String?, range: IntRange): Int? = text?.trim()?.toIntOrNull()?.takeIf { it in range }

    /** "1,3,5" with 1 for Monday, "1-5", "周一、周三", "周一到周五", "Mon, Wed", "weekdays", "每天". Empty: once. */
    fun days(text: String): Set<DayOfWeek>? {
        val s = text.trim().lowercase()
        when (s) {
            "" -> return emptySet()
            "每天", "daily", "every day", "everyday" -> return DayOfWeek.entries.toSet()
            "工作日", "weekdays", "周一至周五" -> return DayOfWeek.entries.take(5).toSet()
            "周末", "weekend", "weekends" -> return DayOfWeek.entries.drop(5).toSet()
        }
        val out = sortedSetOf<DayOfWeek>()
        for (part in s.split(',', '，', '、', ';', ' ').filter { it.isNotBlank() }) {
            val ends = part.split('-', '~', '到', '至').map { day(it) ?: return null }
            when (ends.size) {
                1 -> out += ends[0]
                2 -> {
                    var d = ends[0]
                    while (d != ends[1]) { out += d; d = d.plus(1) }
                    out += ends[1]
                }
                else -> return null
            }
        }
        return out
    }

    private fun day(text: String): DayOfWeek? {
        val s = text.trim().removePrefix("星期").removePrefix("礼拜").removePrefix("周")
        s.toIntOrNull()?.let { return if (it in 1..7) DayOfWeek.of(it) else null }
        val zh = "一二三四五六日".indexOf(if (s == "天") "日" else s)
        if (s.length == 1 && zh >= 0) return DayOfWeek.of(zh + 1)
        return if (s.length < 3) null else DayOfWeek.entries.firstOrNull { it.name.lowercase().startsWith(s) }
    }

    /** Only what a person would dial. Codes with * and # can change the phone's settings, so they are left out. */
    fun phoneNumber(text: String): String? =
        text.trim().takeIf { s -> s.any { it.isDigit() } && s.all { it.isDigit() || it in "+-() .,;" } }

    /** Web addresses only: no files, no scripts, no links that start other apps. */
    fun webAddress(text: String): String? {
        val s = text.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        val full = if (SCHEME.containsMatchIn(s)) s else "https://$s"
        val ok = full.startsWith("https://", ignoreCase = true) || full.startsWith("http://", ignoreCase = true)
        return full.takeIf { ok && HOST.containsMatchIn(it) }
    }

    /** "example.com:8080" has a colon too, but no scheme. */
    private val SCHEME = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\d)""")
    /** Nothing before an @: "https://bank.com@evil.com" leads to evil.com and looks like the bank. */
    private val HOST = Regex("""^https?://(?:[^/?#@\\\s]+\.[^/?#@\\\s]+|localhost(?::\d+)?)(?:[/?#]|$)""", RegexOption.IGNORE_CASE)
}
