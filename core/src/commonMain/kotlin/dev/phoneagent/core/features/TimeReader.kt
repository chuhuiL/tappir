package dev.phoneagent.core.features

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.atTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.offsetIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs

private const val DAY = 24 * 60
private const val HALF_DAY = 12 * 60

/** When something happens. A whole day runs from midnight to midnight. */
internal data class Moment(val start: LocalDateTime, val end: LocalDateTime?, val wholeDay: Boolean, val unclear: Boolean)

/** A date or time as it stands in one line of the page. */
internal data class TimeMention(
    val line: Int,
    val from: Int,
    val to: Int,
    val words: String,
    val date: LocalDate? = null,
    /** Minutes after midnight of [date]. 1440 and more is the next day, as in 晚上12点. */
    val start: Int? = null,
    val lastDate: LocalDate? = null,
    val end: Int? = null,
    /** Repeats on these days, 1 is Monday. */
    val days: Set<Int> = emptySet(),
    /** [days] comes from 周六到周日. That can be this weekend or every weekend. */
    val maybeOnce: Boolean = false,
    /** An hour or part of the day is written, but not exactly enough: "明天3点" may be night or afternoon. */
    val unclear: Boolean = false,
    /** "明晚" without an hour. An hour from elsewhere on the page has to fit. */
    val part: Part? = null,
    /** Names a day that code can't tell for sure. Nothing may be built on it. */
    val lost: Boolean = false,
    val zone: TimeZone? = null,
    /** Counted from the day it was written: 明天, 周五, 25号. */
    val relative: Boolean = false,
    /** Written on another day than today. "晚上9点" in there is not tonight. */
    val old: Boolean = false,
    /** The line says nothing else. */
    val alone: Boolean = false,
) {
    val timeOnly: Boolean get() = date == null && !lost && days.isEmpty()

    /** Puts it into the calendar of this phone. [day] is used when the mention itself has no date. */
    fun on(day: LocalDate?, here: TimeZone): Moment? {
        val first = date ?: day ?: return null
        if (lost || days.isNotEmpty()) return null
        if (start == null) {
            // Without an hour, a day of another time zone can't be translated.
            if (zone != null) return null
            return Moment(first.at(0), (lastDate ?: first).at(DAY), wholeDay = true, unclear = unclear)
        }
        fun local(t: LocalDateTime) = if (zone == null) t else t.instantIn(zone).toLocalDateTime(here)
        val begins = first.at(start)
        val ends = end?.let { (lastDate ?: first).at(it) }?.takeIf { it > begins }
        return Moment(local(begins), ends?.let(::local), wholeDay = false, unclear = false)
    }
}

internal fun LocalDate.at(minutes: Int): LocalDateTime =
    plus(minutes / DAY, DateTimeUnit.DAY).atTime(LocalTime(minutes % DAY / 60, minutes % 60))

/** The offset is needed to find the moment and the moment to find the offset, so the first guess is corrected once. */
private fun LocalDateTime.instantIn(zone: TimeZone) = toInstant(toInstant(toInstant(UtcOffset.ZERO).offsetIn(zone)).offsetIn(zone))

private fun LocalDate.after(days: Int) = plus(days, DateTimeUnit.DAY)
private fun LocalDate.daysTo(other: LocalDate) = (other.toEpochDays() - toEpochDays()).toInt()
private fun dateOrNull(year: Int, month: Int, day: Int): LocalDate? =
    if (month !in 1..12 || day !in 1..31) null else runCatching { LocalDate(year, month, day) }.getOrNull()

/** Parts of the day. They decide what 3点 or 7:30 means. */
internal enum class Part(private val hours: IntRange) {
    Night(0..6), Morning(4..12), Forenoon(6..12), Noon(10..14), Afternoon(12..19), Evening(17..24), Midnight(0..24), Am(0..11), Pm(12..23);

    fun fits(minutes: Int) = minutes / 60 in hours
}

/** What a piece of text says, before it is worked out. */
private sealed interface What {
    data class Day(
        val year: Int?, val month: Int, val day: Int,
        /** Years from now: 明年1月3日. */
        val shift: Int? = null,
        /** 01/02 can be January or February. */
        val either: Boolean = false,
        /** Last day of the same month: 1月1日至3日. */
        val until: Int? = null,
        /** 12-31 and 1/3 are dates only next to a time or a weekday. */
        val weak: Boolean = false,
    ) : What
    data class Relative(val days: Int, val part: Part? = null) : What
    data class DayOfMonth(val day: Int, val months: Int?, val weak: Boolean = false) : What
    data class Weekday(val day: Int, val week: Int? = null, val weak: Boolean = false) : What
    data class Repeat(val days: Set<Int>) : What
    data class OfDay(val part: Part) : What
    data class Time(
        val hour: Int, val minute: Int, val part: Part? = null,
        /** Written as 7:30, not as 7点. */
        val digital: Boolean = false,
        /** 07:30 and 7时30分 are certain to count to 24. */
        val counts24: Boolean = false,
        /** 三点 alone, which is as often a number of things as an hour. */
        val loose: Boolean = false,
        val nextDay: Boolean = false,
    ) : What
    /** Null: a zone name with more than one meaning. */
    data class Zone(val zone: TimeZone?) : What
    data object NextDay : What
    data object Lunar : What
    data object Unknown : What
}

private class Piece(val from: Int, val to: Int, val what: What)

/**
 * Finds dates and times, in Chinese and English, and works them out from the clock.
 *
 * A wrong date is worse than none. So where a date can be read in two ways and nothing on the page decides,
 * the mention is marked as lost, and nobody builds a calendar entry on it.
 */
internal class TimeReader(private val now: LocalDateTime) {

    /** Says when the lines around it were written. [day] null: earlier, but nobody can say when. [bare]: only an hour. */
    private class Stamp(val line: Int, val day: LocalDate?, val start: Int? = null, val bare: Boolean = false)

    /** [lines] must have gone through [fold]. */
    fun read(lines: List<String>): List<TimeMention> {
        val chinese = lines.any(::hasChinese)
        val today = now.date
        val found = mutableListOf<TimeMention>()
        val stamps = mutableListOf<Stamp>()
        var written: LocalDate? = today
        var hour: Int? = null
        /** Lines that say "Eastern Time" and no hour. */
        val zones = mutableMapOf<Int, What.Zone>()
        lines.forEachIndexed { i, line ->
            // 1/2 is 2 January in Chinese. In an English line it can be 1 February, whatever language the phone speaks.
            val monthFirst = hasChinese(line) || chinese && !ENGLISH.containsMatchIn(line)
            val pieces = Pieces.of(line, monthFirst)
            val fromToday = mentions(i, line, pieces, today)
            if (fromToday.isEmpty() && (line.length <= 40 || ALL_TIMES.containsMatchIn(line))) pieces.firstNotNullOfOrNull { it.what as? What.Zone }?.let { zones[i] = it }
            val stamp = stamp(i, line, fromToday)
            if (stamp != null) {
                when {
                    !stamp.bare -> { written = stamp.day; hour = stamp.start }
                    written == today || hour == null -> Unit
                    // Below "昨天 14:20", 09:12 is today. 15:12 can still be yesterday.
                    else -> { written = today.takeIf { stamp.start!! < hour!! }; hour = null }
                }
                stamps += Stamp(i, written)
            }
            val day = written
            found += when {
                stamp != null || day == today -> fromToday
                day == null -> fromToday.map { it.lost() }
                else -> mentions(i, line, pieces, day).map { it.copy(old = true) }
            }.let { if (quotesOldText(line, it)) it.map { m -> m.lost() } else it }
        }
        val zoned = if (zones.isEmpty()) found else found.map { m ->
            val near = zones[m.line + 1] ?: zones[m.line - 1] ?: zones.entries.firstOrNull { ALL_TIMES.containsMatchIn(lines[it.key]) }?.value
            if (near == null || m.start == null || m.zone != null) m else if (near.zone != null) m.copy(zone = near.zone) else m.copy(date = null, lastDate = null, lost = true)
        }
        if (stamps.none { it.day != today }) return zoned
        return zoned.map { if (it.old || stamps.any { s -> s.line == it.line } || !belongsToOldStamp(it, stamps)) it else it.lost() }
    }

    /** The stamp can also stand below its text: "明天8点直播", "3天前". */
    private fun belongsToOldStamp(m: TimeMention, stamps: List<Stamp>): Boolean {
        val below = stamps.firstOrNull { it.line > m.line }?.takeIf { it.day != now.date } ?: return false
        val above = stamps.lastOrNull { it.line < m.line } ?: return true
        val distance = below.line - m.line
        return distance <= m.line - above.line || !m.alone && distance <= 2
    }

    /** "新华社12月20日电 …明天…", all in one line. */
    private fun quotesOldText(line: String, mentions: List<TimeMention>) =
        mentions.any { it.relative } && (OLD_AGO.containsMatchIn(line) || WRITTEN.containsMatchIn(line) && mentions.first().let { !it.relative && it.date != null && it.date < now.date })

    /** Is this line a time stamp, such as 昨天 14:20, 3天前 or 发布于 2026-12-24? 明天 in a message from yesterday is today. */
    private fun stamp(i: Int, line: String, mentions: List<TimeMention>): Stamp? {
        val today = now.date
        val said = WRITTEN.containsMatchIn(line)
        OLD_AGO.find(line)?.let { if (said || line.length - it.value.length <= 14) return Stamp(i, null) }
        FRESH_AGO.find(line)?.let {
            val hours = it.groupValues.drop(1).firstOrNull(String::isNotEmpty)?.let(::numberIn) ?: 0
            return Stamp(i, today.takeIf { hours <= now.hour })
        }
        val m = mentions.firstOrNull() ?: return null
        if (m.date != null && m.date < today && !m.relative && DATELINE.matchesAt(line, m.to)) return Stamp(i, m.date)
        if (mentions.size > 1 || m.unclear || m.days.isNotEmpty() || m.lastDate != null || m.end != null) return null
        val rest = line.removeRange(m.from, m.to)
        val short = rest.length <= 14
        if (!short && !said) return null
        val weekday = m.alone && m.words.isWeekdayStamp()
        if (m.start == null) return when {
            weekday -> Stamp(i, null)
            m.alone && m.relative && m.date == today -> Stamp(i, today)
            m.date == null || m.date >= today -> null
            // 昨天 on its own dates its neighbours, but not in a known direction. "上次复查：12月24日" dates nothing.
            else -> Stamp(i, m.date.takeIf { !m.relative && (m.alone || said && short) })
        }
        if (weekday) {
            val day = Pieces.of(line, true).firstNotNullOf { it.what as? What.Weekday }.day
            return Stamp(i, today.after(-((today.dayOfWeek.isoDayNumber - day + 6) % 7 + 1)), m.start)
        }
        if (m.date == null) return Stamp(i, today, m.start, bare = true).takeIf { m.alone && m.timeOnly && today.at(m.start) <= now }
        if (m.date.at(m.start) > now) return null
        // "昨天 14:20" is a stamp. "下单时间：昨天 14:20" and "昨天 14:20 已揽收" are about something else.
        val sure = m.date == today || m.alone || QUOTE.containsMatchIn(line) || short && said
        return Stamp(i, m.date.takeIf { sure }, m.start)
    }

    private fun String.isWeekdayStamp() =
        Pieces.of(this, true).let { p -> p.any { (it.what as? What.Weekday)?.week == null && it.what is What.Weekday } && p.none { it.what is What.Day || it.what is What.Relative || it.what is What.DayOfMonth } }

    /** For text from an unknown day: what counts from that day is lost, and an hour alone is an old hour. */
    private fun TimeMention.lost() = if (relative) copy(date = null, lastDate = null, lost = true, old = true) else copy(old = true)

    private fun mentions(index: Int, line: String, pieces: List<Piece>, base: LocalDate): List<TimeMention> {
        val out = mutableListOf<TimeMention>()
        var draft: Draft? = null
        fun close() { draft?.finish(index)?.let(out::add); draft = null }
        for (p in pieces) {
            val open = draft
            if (open != null) {
                val gap = line.substring(open.to, p.from)
                val link = LINK.matches(gap)
                if ((link || SOFT.matches(gap)) && open.take(p, link)) continue
                close()
            }
            draft = Draft(line, base).also { it.take(p, false) }
        }
        close()
        return out.map { m ->
            val alone = (line.substring(0, m.from) + line.substring(m.to)).none { it.isLetterOrDigit() }
            // 周三 09:12 on its own is how chats show the past, and how posters show the future.
            if (alone && m.start != null && m.date != null && m.words.isWeekdayStamp()) m.copy(alone = true, date = null, lastDate = null, lost = true) else m.copy(alone = alone)
        }
    }

    private companion object {
        val ENGLISH = Regex("[A-Za-z]{3,}")
        val ALL_TIMES = Regex("时区|均为|time ?zone|times (?:are|shown|in|listed)", RegexOption.IGNORE_CASE)
        val WRITTEN = Regex("(?<![a-z])(?:wrote|posted|sent|published|updated|edited|received|forwarded|date)(?![a-z])|写道|发布|发表|发送|发件|更新|编辑于|转发|来源|[电讯](?=\\s?[(,]|\\s|$)", RegexOption.IGNORE_CASE)
        val QUOTE = Regex("(?:wrote|写道)\\s?:?\\s*$", RegexOption.IGNORE_CASE)
        /** 新华社北京12月20日电 */
        val DATELINE = Regex("[电讯](?=\\s?[(,]|\\s|$)")
        private const val SOME = "(?:[0-9]{1,3}|[一二两三四五六七八九十几数半]{1,3})"
        val OLD_AGO = Regex("(?<![0-9提月])$SOME\\s?(?:天|周|个?星期|个?月|年)(?:之|以)?前(?![往来台面后夕])|(?<![a-z0-9])(?:[0-9]{1,3}|an?|one|two|three|several|few)\\s?(?:d|w|wk|mo|yr?|days?|weeks?|months?|years?)\\s+ago|(?:^|[\\s•·|])[0-9]{1,3}\\s?(?:d|w|wk|mo|y)[\\s.•·]*$", RegexOption.IGNORE_CASE)
        val FRESH_AGO = Regex("^(?:.{0,10}[\\s•·|])?(?:(?:($SOME)\\s?个?小时|$SOME\\s?(?:分钟|秒钟?))(?:之|以)?前(?![往来台面后夕])|刚刚|刚才|just now|([0-9]{1,2})\\s?(?:h|hrs?|hours?)\\s+ago|(?:[0-9]{1,3}|an?|a few)\\s?(?:h|hr|hour|m|mins?|minutes?|s|secs?|seconds?)\\s+ago|([0-9]{1,2})\\s?h[\\s.•·]*$|[0-9]{1,3}\\s?(?:m|min|s)[\\s.•·]*$)", RegexOption.IGNORE_CASE)
        val SOFT = Regex("""[\s,、()\[\]【】|·•⋅:/@]{0,6}(?:(?:at|on|from|the|of|in|and|的|于|在|起|开始|约)[\s,]{0,2}|T)?[\s(]{0,3}""", RegexOption.IGNORE_CASE)
        val LINK = Regex("""[\s)]{0,3}(?:--?|–|——?|~|至|到|直到|to|until|till|through)[\s(]{0,3}(?:at\s|on\s)?""", RegexOption.IGNORE_CASE)
    }
}

/** Collects neighbouring pieces into one mention: date, weekday, time, link, date, weekday, time. */
private class Draft(private val line: String, private val base: LocalDate) {
    private var from = -1
    var to = 0
        private set

    private var day1: What? = null
    /** 明天(12月26日): both must mean the same day. */
    private var same: What? = null
    private var week1: What.Weekday? = null
    private var time1: What.Time? = null
    private var day2: What? = null
    private var week2: What.Weekday? = null
    private var time2: What.Time? = null
    /** A part of the day still waiting for its hour. */
    private var part: Part? = null
    private var days = emptySet<Int>()
    private var maybeOnce = false
    private var zone: What.Zone? = null
    private var linked = false
    private var nextDay = false
    private var unknown = false
    /** 1月1日至3日 9:00-17:00: opening hours, not one long event. */
    private var hours = false

    /** False when [p] starts a new mention. */
    fun take(p: Piece, link: Boolean): Boolean {
        if (link && linked && !hours) return false
        var on = linked || link
        val dated = day1 != null || week1 != null
        when (val w = p.what) {
            is What.Day, is What.Relative, is What.DayOfMonth -> {
                if (on) {
                    if (!dated || day2 != null) return false
                    day2 = w
                } else if (day1 == null) {
                    // "19:30，12月31日截止": in Chinese the date comes first, so this is another matter.
                    if (time1 != null && !dated && hasChinese(line)) return false
                    day1 = w
                } else {
                    if (same != null || (day1 is What.Relative) == (w is What.Relative)) return false
                    same = w
                }
                if (w is What.Relative && w.part != null) {
                    // "7:30 tonight"
                    if (!on && time1 != null && time1!!.part == null) time1 = time1!!.copy(part = w.part) else part = w.part
                }
            }
            is What.Weekday -> when {
                !on && week1 == null && !(time1 != null && !dated && hasChinese(line)) -> week1 = w
                !on -> return false
                // 下周一到周三 is one stretch of days, 周一到周三 can be every week.
                day1 == null && time1 == null && day2 == null && week1 != null && !hours && week1!!.week == null && w.week == null -> {
                    days = span(week1!!.day, w.day)
                    maybeOnce = true
                    week1 = null
                    on = false
                }
                dated && week2 == null -> week2 = w
                else -> return false
            }
            is What.Time -> when {
                hours -> Unit
                !on -> { if (time1 != null) return false; time1 = w.with(part); part = null }
                time1 == null && day2 == null && week2 == null -> { time1 = w.with(part); part = null; on = false }
                time1 == null -> hours = true
                time2 == null -> { time2 = w.with(part); part = null }
                else -> return false
            }
            is What.OfDay -> if (!on && time1 != null && time1!!.part == null) time1 = time1!!.copy(part = w.part) else part = w.part
            is What.Repeat -> { if (dated || days.isNotEmpty()) return false; days = w.days }
            is What.Zone -> { if (zone != null && !zone!!.sameAs(w)) unknown = true; zone = w }
            What.NextDay -> if (on && time1 != null) nextDay = true else unknown = true
            What.Lunar -> if (day1 !is What.Day) unknown = true
            What.Unknown -> unknown = true
        }
        linked = on
        if (from < 0) from = p.from
        to = p.to
        return true
    }

    /** "(GMT+08:00) 中国标准时间" says the same thing twice. */
    private fun What.Zone.sameAs(o: What.Zone) =
        this == o || zone != null && o.zone != null && base.at(HALF_DAY).let { it.instantIn(zone) == it.instantIn(o.zone) }

    private fun What.Time.with(p: Part?) = when {
        // 明晚凌晨1点: the night before or after tomorrow evening?
        p == Part.Evening && part == Part.Night -> copy(part = Part.Midnight)
        part == null && p != null -> copy(part = p)
        else -> this
    }

    private fun span(a: Int, b: Int) = if (a <= b) (a..b).toSet() else ((a..7) + (1..b)).toSet()

    fun finish(index: Int): TimeMention? {
        val dated = day1 != null || week1 != null || unknown
        val t1 = time1
        if (!dated && days.isEmpty() && (t1 == null || t1.loose && t1.part == null)) return null
        if (((day1 as? What.Day)?.weak == true || (day1 as? What.DayOfMonth)?.weak == true) && week1 == null && t1 == null) return null
        if (day1 == null && week1?.weak == true && t1 == null) return null

        if ((day1 as? What.Day)?.until != null && t1 != null) hours = true
        val first = firstDay()
        val last = if (first == null) null else lastDay(first)
        val broken = unknown || (day1 != null || week1 != null) && first == null || zone?.zone == null && zone != null ||
            last == null && first != null && (day2 != null || week2 != null || (day1 as? What.Day)?.until != null)

        val (start, end) = if (hours) null to null else minutes()
        return TimeMention(
            index, from, to, line.substring(from, to),
            date = first.takeUnless { broken },
            start = start,
            lastDate = last.takeUnless { broken },
            end = end,
            days = days,
            maybeOnce = maybeOnce,
            unclear = start == null && (t1 != null || part != null || hours),
            part = part.takeIf { t1 == null },
            lost = broken,
            zone = zone?.zone,
            relative = day1 is What.Relative || day1 is What.DayOfMonth || day1 == null && week1 != null,
        )
    }

    private fun firstDay(): LocalDate? {
        var d = day1 ?: return week1?.let { weekday(it) }
        val end = day2 as? What.Day
        if (d is What.Day && d.year == null && end?.year != null) {
            // "Dec 30 – Jan 2, 2027": the year is written once, at the end.
            val until = dateOrNull(end.year, end.month, end.day) ?: return null
            d = d.copy(year = if ((dateOrNull(end.year, d.month, d.day) ?: return null) > until) end.year - 1 else end.year)
        }
        val day = resolve(d, week1?.day) ?: return null
        val other = same ?: return day
        return day.takeIf { it == resolve(other, null) }
    }

    private fun lastDay(first: LocalDate): LocalDate? {
        val d = day2
        val end = when {
            d is What.Day && d.year == null && d.shift == null ->
                dateOrNull(first.year, d.month, d.day)?.takeIf { it >= first } ?: dateOrNull(first.year + 1, d.month, d.day)?.takeIf { first.daysTo(it) <= 270 }
            d is What.DayOfMonth && d.months == null -> dateOrNull(first.year, first.month.number, d.day)
            d != null -> resolve(d, null)
            week2?.week != null -> weekday(week2!!)
            week2 != null -> first.after((week2!!.day - first.dayOfWeek.isoDayNumber + 7) % 7)
            else -> (day1 as? What.Day)?.until?.let { dateOrNull(first.year, first.month.number, it) }
        }
        if (d != null && week2 != null && end?.dayOfWeek?.isoDayNumber != week2!!.day) return null
        return end?.takeIf { it >= first }
    }

    /** [weekday] stands next to the date and must agree with it. It also tells which year was meant. */
    private fun resolve(what: What, weekday: Int?): LocalDate? = when (what) {
        is What.Relative -> base.after(what.days).takeIf { weekday == null || it.dayOfWeek.isoDayNumber == weekday }
        is What.DayOfMonth -> dayOfMonth(what)?.takeIf { weekday == null || it.dayOfWeek.isoDayNumber == weekday }
        is What.Day -> {
            val year = what.year ?: what.shift?.let { base.year + it }
            val readings = listOf(what.month to what.day) + if (what.either) listOf(what.day to what.month) else emptyList()
            val fits = readings.distinct().flatMap { (m, d) ->
                (if (year != null) listOf(year) else listOf(base.year, base.year + 1, base.year - 1)).mapNotNull { dateOrNull(it, m, d) }
            }.filter { weekday == null || it.dayOfWeek.isoDayNumber == weekday }
            when {
                fits.distinctBy { it.month.number to it.day }.size != 1 -> null
                year != null -> fits.single()
                // Some year always fits. One far away means that the page is wrong about the weekday or the day.
                weekday != null -> fits.minBy { abs(base.daysTo(it)) }.takeIf { abs(base.daysTo(it)) <= 200 }
                else -> nearestYear(fits)
            }
        }
        else -> null
    }

    /**
     * 1月3日 in December is next January. 12月20日 on 25 December is five days ago, not next year.
     * In between nobody knows, and the older reading is the safe one: what is past is not offered.
     */
    private fun nearestYear(days: List<LocalDate>): LocalDate? {
        val here = days.firstOrNull { it.year == base.year }
        if (here != null && here >= base) return here.takeIf { base.daysTo(it) <= 270 }
        val next = days.firstOrNull { it.year == base.year + 1 }
        return if (next != null && base.daysTo(next) <= 120) next else here
    }

    private fun dayOfMonth(d: What.DayOfMonth): LocalDate? {
        fun inMonth(shift: Int) = (base.year * 12 + base.month.number - 1 + shift).let { dateOrNull(it / 12, it % 12 + 1, d.day) }
        if (d.months != null) return inMonth(d.months)
        val here = inMonth(0)
        if (here != null && here >= base) return here
        return inMonth(1)?.takeIf { base.daysTo(it) <= 15 } ?: here
    }

    /** 周五 on a Friday is today. 周一 on a Friday is in three days. 周三 on a Friday can be either, so it is neither. */
    private fun weekday(w: What.Weekday): LocalDate? {
        val here = base.after(w.day - base.dayOfWeek.isoDayNumber)
        if (w.week != null) return here.after(7 * w.week)
        return if (here >= base) here else here.after(7).takeIf { base.daysTo(it) <= 3 }
    }

    private fun minutes(): Pair<Int?, Int?> {
        val a = time1 ?: return null to null
        val b = time2
        if (b == null) return minutes(a) to null
        val start: Int?
        var end: Int?
        if (a.part == null && b.part != null && a.hour in 1..12 && !a.counts24) {
            // "7-9 pm", "11:30 to 1 pm", "9:00-下午5:00"
            end = minutes(b)
            start = end?.let { e -> readings(a).lastOrNull { it < e && it >= e - HALF_DAY } }
        } else {
            start = minutes(a)
            end = if (b.part == null && a.part != null && b.hour <= 12) {
                // "下午2点到4点", "上午10点到2点"
                start?.let { s -> readings(b).firstOrNull { it > s && it <= s + HALF_DAY } }
            } else {
                minutes(b)
            }
        }
        if (start == null || end == null) return start to null
        if (day2 != null || week2 != null) return start to end
        if (nextDay || b.nextDay) { if (end < DAY) end += DAY }
        else if (end <= start) end = (end + DAY).takeIf { it - start <= HALF_DAY }
        return start to end
    }

    private fun readings(t: What.Time) = List(4) { t.hour % 12 * 60 + t.minute + it * HALF_DAY }

    private fun minutes(t: What.Time): Int? {
        val h = t.hour
        val hour = when (t.part) {
            // "明天3:30见" is hardly ever the middle of the night, so it counts as unclear.
            null -> h.takeIf { it == 0 || it >= 12 || t.counts24 || t.digital && it > 6 && (hasChinese(line) || CLOCK_24.containsMatchIn(line)) }
            Part.Night -> if (h == 12) 0 else h.takeIf { it <= 6 }
            Part.Morning -> h.takeIf { it in 4..11 }
            Part.Forenoon -> h.takeIf { it in 1..12 }
            Part.Noon -> when (h) { 11, 12, 13, 14 -> h; 1, 2 -> h + 12; else -> null }
            Part.Afternoon -> when (h) { in 1..7 -> h + 12; in 12..19 -> h; else -> null }
            // 晚上12点 is the midnight at the end of that day.
            Part.Evening -> when (h) { in 5..11 -> h + 12; in 17..24 -> h; 0, 12 -> 24; else -> null }
            // Which of the two midnights of a day? Nobody can tell.
            Part.Midnight -> null
            Part.Am -> if (h == 12) 0 else h.takeIf { it < 12 }
            Part.Pm -> when (h) { in 1..11 -> h + 12; in 12..23 -> h; else -> null }
        } ?: return null
        return hour * 60 + t.minute + if (t.nextDay && time1 === t) DAY else 0
    }

    private companion object {
        /** Something in the line shows that it counts to 24. */
        val CLOCK_24 = Regex("""(?<![0-9])(?<![0-9]:)(?:0[0-9]|1[3-9]|2[0-3]):[0-5][0-9](?![0-9:])(?!\s?[ap]\.?m)|[0-9]{4}-[0-9]{2}-[0-9]{2}""", RegexOption.IGNORE_CASE)
    }
}

internal fun numberIn(text: String) = Pieces.number(text)

/** The patterns. The leftmost match wins, then the longest, then the first in the list. */
private object Pieces {
    private const val N = "(?:[0-9]{1,2}|[零〇一二两三四五六七八九十廿]{1,3})"
    /** "时间:19:30" may start here, the 30 of "19:30" may not. */
    private const val NOT_IN_TIME = "(?<![0-9])(?<![0-9][.:])"
    private const val NOT_IN_NUMBER = "$NOT_IN_TIME(?<![第零〇一二两三四五六七八九十廿])"
    private const val WEEK = "(?:周|星期|礼拜)"
    private const val DOW = "[一二三四五六日天]"
    private const val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private const val DAY_NAME = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday)"
    private const val WORD = "(?<![A-Za-z])"
    private const val END = "(?![A-Za-z])"
    private const val YEAR = "((?:19|20)[0-9]{2})"
    private const val AM_PM = """([ap])\.?m\.?(?![A-Za-z])"""
    private const val PLUS_ONE = """(\s?\(?\+1(?:天|d)?\)?(?!\s?[0-9(]))?"""

    private class Rule(pattern: String, case: Boolean, val make: (MatchResult, Boolean) -> What?) {
        val regex = if (case) Regex(pattern) else Regex(pattern, RegexOption.IGNORE_CASE)
    }

    /** CST is China or Chicago, IST is India, Ireland or Israel, 当地时间 is anywhere: left out on purpose. */
    private val ZONES = listOf(
        "America/New_York" to "EST EDT ET Eastern New_York 美东 美国东部 纽约",
        "America/Los_Angeles" to "PST PDT PT Pacific Los_Angeles 美西 美国西部 太平洋 洛杉矶",
        "America/Denver" to "MST MDT Mountain",
        "America/Chicago" to "CDT Central Chicago 美中 芝加哥",
        "Europe/London" to "BST London 伦敦 英国",
        "Europe/Paris" to "CET CEST Central_European Paris 欧洲中部 巴黎 法国",
        "Europe/Berlin" to "Berlin 柏林 德国",
        "Europe/Moscow" to "Moscow 莫斯科",
        "Asia/Shanghai" to "China Beijing Shanghai 北京 中国",
        "Asia/Hong_Kong" to "HKT Hong_Kong 香港",
        "Asia/Taipei" to "Taipei 台北",
        "Asia/Tokyo" to "JST Japan Tokyo 东京 日本",
        "Asia/Seoul" to "KST Korea Seoul 首尔 韩国",
        "Asia/Singapore" to "SGT Singapore 新加坡",
        "Asia/Bangkok" to "Bangkok 曼谷 泰国",
        "Asia/Dubai" to "Dubai 迪拜",
        "Australia/Sydney" to "Sydney 悉尼",
        "UTC" to "Greenwich 格林尼治 格林威治",
    ).flatMap { (id, names) -> names.split(' ').map { it.replace('_', ' ') to id } }.toMap()
    private val NO_ZONE = setOf("Start", "End", "Show", "Story", "Game", "Play", "Family", "Free", "Quiet", "Fun", "Party", "Dinner", "Lunch", "Snack", "Tea", "Bed", "Door", "Doors", "Kickoff", "First", "Prime", "Event", "Arrival", "Departure", "Boarding")

    private val rules = mutableListOf<Rule>()
    private fun rule(pattern: String, case: Boolean = false, make: (MatchResult, Boolean) -> What?) { rules += Rule(pattern, case, make) }
    private fun MatchResult.g(i: Int): String = groupValues.getOrElse(i) { "" }

    init {
        // Days nobody can work out from here. They still count, so that no other date takes their place.
        rule("(?:农历|阴历|旧历|腊月|正月|闰)(?:[0-9]{1,2}月[0-9]{1,2}日?|[^\\s,。;()0-9]{0,6})") { _, _ -> What.Lunar }
        rule("每个?月\\s?$N?[日号]?|隔${WEEK}$DOW?|隔天|隔日|每隔|明后天|今明两?天|(?:当|同)[天日]|周末|月底|月初|年底|年初|[上下]个?(?:周|星期|礼拜|月)") { _, _ -> What.Unknown }
        rule("${WORD}(?:weeks?|months?)\\s+(?:from|after|before)\\s+[a-z]+|${WORD}days?\\s+(?:from|after|before)\\s+$DAY_NAME|$WORD$DAY_NAME,?\\s+(?:after next|week$END)|${WORD}every other\\s+[a-z]+|$WORD(?:next|last|this) (?:week|month|weekend)$END|${WORD}(?:the )?(?:next|following) day$END") { _, _ -> What.Unknown }
        rule("次日|翌日|第二天|隔天凌晨") { _, _ -> What.NextDay }

        // 2026-12-31, 2026/12/31, 2026年12月31日
        rule("(?<![0-9.])$YEAR\\s?[-/.年]\\s?([0-9]{1,2})\\s?[-/.月]\\s?([0-9]{1,2})(?!\\.?[0-9])\\s?[日号]?(?:\\s?(?:-|–|—|~|至|到)\\s?([0-9]{1,2})[日号])?") { m, _ ->
            What.Day(m.g(1).toInt(), m.g(2).toInt(), m.g(3).toInt(), until = m.g(4).toIntOrNull())
        }
        rule("$NOT_IN_NUMBER(?:([0-9]{2}|[零〇一二三四五六七八九]{4})年|([今明后去])年\\s?)($N)\\s?月\\s?($N)[日号](?:\\s?(?:-|–|—|~|至|到)\\s?($N)[日号])?") { m, _ ->
            val shift = when (m.g(2)) { "今" -> 0; "明" -> 1; "后" -> 2; "去" -> -1; else -> null }
            val year = if (shift != null) null else if (m.g(1).length == 2) 2000 + m.g(1).toInt() else m.g(1).fold(0) { a, c -> a * 10 + DIGITS.getValue(c) }
            What.Day(year, number(m.g(3)), number(m.g(4)), shift = shift, until = m.g(5).takeIf { it.isNotEmpty() }?.let(::number))
        }
        // 12月31日, 十二月三十一日, 12月31 晚
        rule("$NOT_IN_NUMBER($N)\\s?月\\s?($N)(?:\\s?[日号]|(?=\\s?(?:$|[^\\s0-9一-龥]|\\s[0-9]|[早晚]|[上下中]午|$WEEK$DOW)))(?:\\s?(?:-|–|—|~|至|到)\\s?($N)[日号])?") { m, _ ->
            What.Day(null, number(m.g(1)), number(m.g(2)), until = m.g(3).takeIf { it.isNotEmpty() }?.let(::number))
        }
        // Dec 31, December 31st, 2026, Jan 1-3
        rule("$WORD$MONTH\\.?\\s+([0-9]{1,2})(?:st|nd|rd|th)?(?![0-9:])(?:\\s?(?:-|–|—|to)\\s?([0-9]{1,2})(?:st|nd|rd|th)?(?![0-9:]|\\s?[ap]\\.?m))?(?:,?\\s+$YEAR(?![0-9:]))?") { m, _ ->
            month(m.g(1))?.let { What.Day(m.g(4).toIntOrNull(), it, m.g(2).toInt(), until = m.g(3).toIntOrNull()) }
        }
        // 31 December 2026, 1–3 Jan, 28DEC
        rule("$NOT_IN_TIME(?<![A-Za-z])([0-9]{1,2})(?:st|nd|rd|th)?(?:\\s?(?:-|–|—)\\s?([0-9]{1,2})(?:st|nd|rd|th)?)?\\s*(?:of\\s+)?$MONTH$END\\.?(?:,?\\s+$YEAR(?![0-9:]))?") { m, _ ->
            month(m.g(3))?.let { What.Day(m.g(4).toIntOrNull(), it, m.g(1).toInt(), until = m.g(2).toIntOrNull()) }
        }
        // 12/31/2026, 31.12.2026
        rule("(?<![0-9./-])([0-9]{1,2})([-/.])([0-9]{1,2})[-/.]$YEAR(?![0-9])") { m, _ ->
            if (m.g(2) == ".") What.Day(m.g(4).toInt(), m.g(3).toInt(), m.g(1).toInt())
            else What.Day(m.g(4).toInt(), m.g(1).toInt(), m.g(3).toInt(), either = true)
        }
        rule("$NOT_IN_TIME(?<![/.-])(?:([0-9]{1,2})/([0-9]{1,2})|([01][0-9])[-.]([0-3][0-9]))(?!\\.?[0-9]|/|-[0-9])") { m, chinese ->
            val (a, b) = if (m.g(1).isNotEmpty()) m.g(1).toInt() to m.g(2).toInt() else m.g(3).toInt() to m.g(4).toInt()
            if (minOf(a, b) !in 1..12 || maxOf(a, b) > 31) null
            else What.Day(null, a, b, either = !chinese, weak = true)
        }

        rule("(本|这个|上个?|下个?)月\\s?($N)\\s?[日号]") { m, _ ->
            What.DayOfMonth(number(m.g(2)), when (m.g(1).first()) { '上' -> -1; '下' -> 1; else -> 0 })
        }
        // "3号" is a date only in front of a time or a weekday. Otherwise it is a gate, a table or a building.
        rule("$NOT_IN_NUMBER(?<!月)(?<!月\\s)($N)\\s?[日号](?=\\s?\\(?(?:$WEEK$DOW|[早晚凌清]|[上下中]午|傍晚|$N\\s?[点时:]))") { m, _ -> What.DayOfMonth(number(m.g(1)), null) }
        rule("${WORD}the ([0-9]{1,2})(?:st|nd|rd|th)$END") { m, _ -> What.DayOfMonth(m.g(1).toInt(), null, weak = true) }

        for ((word, days) in listOf("大前天" to -3, "前天" to -2, "昨" to -1, "今" to 0, "明" to 1, "大后天" to 3, "后天" to 2)) {
            val tail = if (word.length == 1) "(?:[天日儿]|([早晨晚夜])上?)" else "([早晚]上)?"
            rule(word + tail) { m, _ ->
                What.Relative(days, when (m.g(1).firstOrNull()) { null -> null; '早', '晨' -> Part.Morning; else -> Part.Evening })
            }
        }
        rule("$NOT_IN_NUMBER($N)天(?:之后|以后|后)") { m, _ -> What.Relative(number(m.g(1))) }
        rule("$WORD(?:the )?day after tomorrow$END") { _, _ -> What.Relative(2) }
        rule("$WORD(?:the )?day before yesterday$END") { _, _ -> What.Relative(-2) }
        rule("$WORD(today|tonight|tomorrow|yesterday)$END") { m, _ ->
            when (m.g(1).lowercase()) { "today" -> What.Relative(0); "tonight" -> What.Relative(0, Part.Evening); "tomorrow" -> What.Relative(1); else -> What.Relative(-1) }
        }
        rule("${WORD}in ([0-9]{1,2}) days$END") { m, _ -> What.Relative(m.g(1).toInt()) }

        rule("每(?:天|日)|天天|$WORD(?:every ?day|daily|each day)$END") { _, _ -> What.Repeat((1..7).toSet()) }
        rule("每?个?工作日|$WORD(?:every weekday|weekdays|on weekdays)$END") { _, _ -> What.Repeat((1..5).toSet()) }
        rule("每个?周末") { _, _ -> What.Repeat(setOf(6, 7)) }
        rule("每个?$WEEK($DOW(?:[、,和及/]?\\s?$WEEK?$DOW)*)") { m, _ -> What.Repeat(m.g(1).mapNotNull(::chineseWeekday).toSet()) }
        rule("${WORD}every $DAY_NAME(?:(?:, | and |, and | & )$DAY_NAME)*$END|$WORD${DAY_NAME}s$END") { m, _ ->
            What.Repeat(DAYS.filterKeys { m.value.lowercase().contains(it) }.values.toSet())
        }
        rule("(下{1,2}|上{1,2}|这|本)个?$WEEK(?:的?\\s?$WEEK)?\\s?($DOW)(?![次遍回])") { m, _ ->
            val word = m.g(1)
            What.Weekday(chineseWeekday(m.g(2).first())!!, when (word.first()) { '下' -> word.length; '上' -> -word.length; else -> 0 })
        }
        rule("$WEEK\\s?($DOW)(?![次遍回])") { m, _ -> What.Weekday(chineseWeekday(m.g(1).first())!!) }
        // 12月30日(三)
        rule("(?<=[0-9日号])\\(($DOW)\\)") { m, _ -> What.Weekday(chineseWeekday(m.g(1).first())!!, weak = true) }
        rule("$WORD(?:(next|this|coming|last)\\s+)?$DAY_NAME$END(?:,?\\s+(?:of\\s+)?(next|this) week$END)?|$WORD(next|this) week,?\\s+(?:on\\s+)?$DAY_NAME$END") { m, _ ->
            val word = (m.g(1) + m.g(3) + m.g(4)).lowercase()
            What.Weekday(DAYS.getValue((m.g(2) + m.g(5)).lowercase()), when (word) { "next" -> 1; "this" -> 0; "last" -> -1; else -> null })
        }
        rule("$WORD(?:([Nn]ext|[Tt]his)\\s+)?(Mon|MON|Tues?|TUE|Wed|WED|Thu(?:rs?)?|THU|Fri|FRI|Sat|SAT|Sun|SUN)$END\\.?", case = true) { m, _ ->
            val day = DAYS.entries.first { it.key.startsWith(m.g(2).lowercase()) }.value
            What.Weekday(day, when (m.g(1).lowercase()) { "next" -> 1; "this" -> 0; else -> null }, weak = true)
        }

        rule("(凌晨)|(清晨|早上|早晨|早间)|(上午)|(中午|正午)|(午后|下午)|(傍晚|晚上|晚间|夜里|夜间|深夜|当晚)|(半夜|午夜)") { m, _ -> What.OfDay(PARTS[(1..7).first { m.g(it).isNotEmpty() } - 1]) }
        rule("([早晚])(?=\\s?$N\\s?[点时:])") { m, _ -> What.OfDay(if (m.g(1) == "早") Part.Morning else Part.Evening) }
        rule("$WORD([ap])m(?=\\s?[0-9]{1,2}(?::[0-9]|\\s?[点时]))") { m, _ -> What.OfDay(amPm(m.g(1))!!) }
        rule("$WORD(?:in the |at )?(?:(morning)|(afternoon)|(evening|night))$END") { m, _ ->
            What.OfDay(if (m.g(1).isNotEmpty()) Part.Morning else if (m.g(2).isNotEmpty()) Part.Afternoon else Part.Evening)
        }
        rule("(?:${NOT_IN_TIME}12(?::00)?\\s)?${WORD}noon$END") { _, _ -> What.Time(12, 0, Part.Pm) }
        rule("${WORD}midnight$END") { _, _ -> What.Time(12, 0, Part.Midnight) }

        // 19:30, 7:30 pm, 01:20+1
        rule("$NOT_IN_TIME([0-9]{1,2}):([0-5][0-9])(?::[0-5][0-9])?(?![0-9:])(?:\\s?$AM_PM)?$PLUS_ONE") { m, _ ->
            time(m.g(1).toInt(), m.g(2).toInt(), amPm(m.g(3)), digital = true, counts24 = m.g(1).startsWith("0"), nextDay = m.g(4).isNotEmpty())
        }
        rule("$NOT_IN_TIME(?<![$])([0-9]{1,2})\\s?$AM_PM$PLUS_ONE") { m, _ -> time(m.g(1).toInt(), 0, amPm(m.g(2)), nextDay = m.g(3).isNotEmpty()) }
        // The 7 of "7-9 pm"
        rule("$NOT_IN_TIME(?<![/$-])([0-9]{1,2})(?=\\s?(?:-|–|—|~|to)\\s?[0-9]{1,2}(?::[0-5][0-9])?\\s?$AM_PM)") { m, _ -> time(m.g(1).toInt(), 0, null) }
        // "at 7" is an hour only next to a day, and only "tonight at 7" says which one.
        rule("${WORD}at ([1-9]|1[0-2])(?=\\s*(?:$|[,.;!?)]|(?:or|in|for|and|with|on|today|tomorrow)$END))") { m, _ -> time(m.g(1).toInt(), 0, null, loose = true) }
        // 三点半, 7点15分, 19时30分, 十点一刻
        rule("$NOT_IN_NUMBER($N)\\s?(点钟|点整|点|时)(?![间代候差刻])(?:\\s?(半|[一三]刻|(?:[0-5]?[0-9]|[零〇一二三四五六七八九十]{1,3})分(?![钟之])|[0-5][0-9](?![0-9%人元块个名位分折岁米])|[二三四五]?十[一二三四五六七八九]?|零[一二三四五六七八九]))?") { m, _ ->
            val tail = m.g(3)
            val minute = when {
                tail.isEmpty() -> 0
                tail == "半" -> 30
                tail == "一刻" -> 15
                tail == "三刻" -> 45
                else -> number(tail.removeSuffix("分"))
            }
            time(number(m.g(1)), minute, null, counts24 = m.g(2) == "时", loose = tail.isEmpty() && m.g(2) == "点")
        }

        rule("$WORD(?:UTC|GMT)(?:\\s?([+-])\\s?([0-9]{1,2})(?::?([0-9]{2}))?)?(?![A-Za-z0-9])", case = true) { m, _ ->
            What.Zone(zone(if (m.g(1).isEmpty()) "UTC" else "UTC${m.g(1)}${m.g(2).padStart(2, '0')}:${m.g(3).ifEmpty { "00" }}"))
        }
        // 19:30:00Z, 09:00:00 +0800
        rule("(?<=[0-9]:[0-9]{2}:[0-9]{2})(?:Z(?![A-Za-z0-9])|\\s?([+-])([0-9]{2}):?([0-9]{2})(?![0-9:]))", case = true) { m, _ ->
            What.Zone(if (m.g(1).isEmpty()) TimeZone.UTC else zone("UTC${m.g(1)}${m.g(2)}:${m.g(3)}"))
        }
        rule("$WORD(${ZONES.keys.filter { it.length > 4 && !hasChinese(it) }.sortedByDescending { it.length }.joinToString("|")})(?: Standard| Daylight| Summer)? [Tt]ime$END", case = true) { m, _ -> What.Zone(zone(ZONES.getValue(m.g(1)))) }
        // "08:00 PM London" at the end of a line
        rule("(?<=[AaPp][Mm])[ ,(]{1,3}(${ZONES.filter { '/' in it.value && it.key.length > 4 && it.key == it.value.substringAfter('/').replace('_', ' ') }.keys.joinToString("|")})(?=[\\s)]*$)", case = true) { m, _ -> What.Zone(zone(ZONES.getValue(m.g(1)))) }
        // Behind an hour, "Greenland Time" is a zone nobody here knows, and "Story Time" is not a zone.
        rule("(?<=[0-9mM.])[ ,(]{1,3}(?![AP]M)([A-Z][A-Za-z]+(?: [A-Z][a-z]+){0,2})(?: Standard| Daylight| Summer)? [Tt]ime$END", case = true) { m, _ ->
            val name = m.g(1).removeSuffix(" Standard").removeSuffix(" Daylight").removeSuffix(" Summer")
            What.Zone(ZONES[name]?.let(::zone)).takeIf { name.substringAfterLast(' ') !in NO_ZONE }
        }
        rule("$WORD(E[SD]?T|P[SD]?T|M[SD]T|C[DS]T|CEST|CET|BST|JST|KST|HKT|SGT|IST)$END", case = true) { m, _ -> What.Zone(ZONES[m.g(1)]?.let(::zone)) }
        rule("(${ZONES.keys.filter(::hasChinese).joinToString("|")}|当地|美国|加拿大|澳洲|澳大利亚|俄罗斯|巴西|墨西哥|印尼|欧洲)(?:标准|夏令|冬令)?时间") { m, _ -> What.Zone(ZONES[m.g(1)]?.let(::zone)) }
    }

    private val DIGITS = mapOf('零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
    private val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday").withIndex().associate { it.value to it.index + 1 }
    private val PARTS = listOf(Part.Night, Part.Morning, Part.Forenoon, Part.Noon, Part.Afternoon, Part.Evening, Part.Midnight)
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private fun zone(id: String) = runCatching { TimeZoneContext.System.getOrNull(id) }.getOrNull()
    private fun chineseWeekday(c: Char) = "一二三四五六日".indexOf(if (c == '天') '日' else c).takeIf { it >= 0 }?.plus(1)
    private fun amPm(s: String) = when (s.lowercase()) { "a" -> Part.Am; "p" -> Part.Pm; else -> null }

    /** "It may 5 times" is not a date. */
    private fun month(word: String): Int? =
        if (word == "may" || word == "mar" || word == "march") null else MONTHS.indexOf(word.take(3).lowercase()) + 1

    private fun time(hour: Int, minute: Int, part: Part?, digital: Boolean = false, counts24: Boolean = false, loose: Boolean = false, nextDay: Boolean = false) =
        if (hour > 24 || minute > 59 || hour == 24 && minute > 0) null else What.Time(hour, minute, part, digital, counts24, loose, nextDay)

    /** 25, 二十五, 廿五, 零五. */
    fun number(s: String): Int {
        s.toIntOrNull()?.let { return it }
        val text = s.replace("廿", "二十")
        val ten = text.indexOf('十')
        if (ten < 0) return text.fold(0) { a, c -> a * 10 + (DIGITS[c] ?: 0) }
        val tens = if (ten == 0) 1 else DIGITS[text[ten - 1]] ?: 1
        return tens * 10 + (text.getOrNull(ten + 1)?.let { DIGITS[it] } ?: 0)
    }

    fun of(line: String, chinese: Boolean): List<Piece> {
        val all = rules.flatMap { r ->
            r.regex.findAll(line).mapNotNull { m -> r.make(m, chinese)?.let { Piece(m.range.first, m.range.last + 1, it) } }.toList()
        }.sortedWith(compareBy({ it.from }, { it.from - it.to }))
        val out = mutableListOf<Piece>()
        for (p in all) {
            val last = out.lastOrNull()
            if (last != null && p.from < last.to) continue
            // "下午 3:00" is one time.
            if (last != null && last.what is What.OfDay && p.what is What.Time && p.what.part == null && line.substring(last.to, p.from).matches(BETWEEN)) {
                out[out.lastIndex] = Piece(last.from, p.to, p.what.copy(part = last.what.part))
            } else {
                out += p
            }
        }
        return out
    }

    private val BETWEEN = Regex("""\s?,?\s?(?:at |的)?""")
}
