package dev.phoneagent.core.features

import dev.phoneagent.core.contract.Lang
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number

/** What the owner reads on the suggestions. */
internal class SuggestionWords(private val lang: Lang, private val today: LocalDate) {
    private val zh = lang == Lang.Zh
    private fun say(chinese: String, english: String) = if (zh) chinese else english

    fun event(title: String) = say("加到日历：$title", "Add to calendar: $title")
    fun alarm(time: String) = say("定闹钟 $time", "Set an alarm for $time")
    fun timer(seconds: Int) = say("倒计时 ${length(seconds)}", "Start a ${length(seconds)} timer")
    fun contact(name: String) = say("把${name}存进通讯录", "Save $name to contacts")
    fun call(number: String) = say("打电话 $number", "Call $number")
    fun map(place: String) = say("在地图里找 $place", "Find on the map: $place")
    fun message(number: String) = say("给 $number 写短信", "Text $number")
    fun web(host: String) = say("打开网页 $host", "Open $host")
    fun copy(text: String) = say("复制 $text", "Copy $text")

    fun moment(m: Moment, words: String): String {
        val first = m.start.date
        if (!m.wholeDay) {
            val end = m.end ?: return "${day(first)} ${clock(m.start.hour, m.start.minute)}"
            val last = if (end.date == first) "" else "${day(end.date)} "
            return "${day(first)} ${clock(m.start.hour, m.start.minute)}–$last${clock(end.hour, end.minute)}"
        }
        val last = m.end!!.date.let { LocalDate.fromEpochDays(it.toEpochDays() - 1) }
        val days = if (last == first) day(first) else "${day(first)}–${day(last)}"
        return if (m.unclear) say("$days · 原文写的是「$words」，时间你自己定", "$days · The page says “$words”, so please set the time") else say("$days 全天", "$days, all day")
    }

    /** With the weekday, and with the year when it is another one. That makes a wrong date easy to spot. */
    fun day(d: LocalDate): String {
        val other = d.year != today.year
        return if (zh) "${if (other) "${d.year}年" else ""}${d.month.number}月${d.day}日 ${"周一周二周三周四周五周六周日".substring(d.dayOfWeek.isoDayNumber * 2 - 2, d.dayOfWeek.isoDayNumber * 2)}"
        else "${DAYS[d.dayOfWeek.isoDayNumber - 1]}, ${MONTHS[d.month.number - 1]} ${d.day}${if (other) ", ${d.year}" else ""}"
    }

    fun clock(hour: Int, minute: Int) = "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

    fun days(days: Set<Int>): String = when (days) {
        (1..7).toSet() -> say("每天", "Every day")
        (1..5).toSet() -> say("周一到周五", "Monday to Friday")
        setOf(6, 7) -> say("每个周末", "Weekends")
        else -> days.sorted().let { if (zh) "每周" + it.joinToString("、") { d -> "一二三四五六日"[d - 1].toString() } else "Every " + it.joinToString(", ") { d -> DAYS[d - 1] } }
    }

    private fun length(seconds: Int): String {
        val parts = listOf(seconds / 3600 to say("小时", "hour"), seconds / 60 % 60 to say("分钟", "minute"), seconds % 60 to say("秒", "second"))
        return parts.filter { it.first > 0 }.joinToString(" ") { (n, unit) -> if (zh) "$n $unit" else "$n-$unit" }
    }

    private companion object {
        val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }
}
