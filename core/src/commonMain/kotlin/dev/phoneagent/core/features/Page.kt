package dev.phoneagent.core.features

import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

internal fun hasChinese(text: String) = text.any { it in '\u4e00'..'\u9fff' }

/** Full-width signs, odd spaces and invisible marks become plain ones. The length stays, so positions stay. */
internal fun fold(text: String): String = buildString(text.length) {
    for (c in text) append(
        when (c) {
            in '\uff01'..'\uff5e' -> c - 0xfee0
            '\u3000', '\u00a0', '\u202f', '\ufeff', '\t', '\n', '\r', in '\u2000'..'\u200f', in '\u202a'..'\u202e', in '\u2060'..'\u2069' -> ' '
            '\u301c' -> '~'
            '\u2010', '\u2011', '\u2212' -> '-'
            else -> c
        },
    )
}

/** Some words on the page: characters [from] until [to] of [line]. */
internal data class Spot(val line: Int, val from: Int, val to: Int) {
    fun touches(o: TimeMention) = line == o.line && from < o.to && o.from < to
}

/**
 * The text that is really on the screen. Everything the model says is looked up here;
 * what can't be found is dropped.
 */
internal class Page(screen: Screen, val now: LocalDateTime, val zone: TimeZone) {
    class Line(val text: String, val selected: Boolean) { val flat = fold(text) }

    val title: String = screen.title

    /** Typed text and password fields stay out. So does a text that tries to give orders to an assistant. */
    val lines: List<Line> = buildList {
        for (e in screen.elements) {
            if (e.role == Role.Input || e.canType || e.secret || e.text.length <= 1000 && givesOrders(e.text)) continue
            for (text in e.text.split('\n').flatMap(::sentences)) {
                // Far more than people read on one screen. A page made to be endless must not keep the phone busy.
                if (size >= 800) return@buildList
                if (text.isNotEmpty() && lastOrNull()?.text != text && !givesOrders(text)) add(Line(text, e.selected || e.on == true))
            }
        }
    }

    /** The lines without codes, card numbers and private links, for the model and for notes. */
    val shown: List<String> by lazy {
        val times = allTimes.groupBy { it.line }
        Private.hide(lines.map { it.text }) { times[it].orEmpty().map { m -> m.from until m.to } }
    }

    /** A page that asks for a password or a code. Nothing of it goes to the model. */
    val locked: Boolean = screen.elements.any { it.secret || (it.canType || it.role == Role.Input) && Private.isPrivateField("${it.text} ${it.hint} ${it.viewId}") }

    private val allTimes = TimeReader(now).read(lines.map { it.flat }).let { if (it.size > 500) emptyList() else it }

    /** "今天 | 明天 | 后天" as tabs: only the chosen one says anything about the rest of the page. */
    private val tabs: Set<TimeMention> = run {
        val labels = allTimes.filter { it.alone && it.start == null && it.date != null }
        val groups = mutableListOf<MutableList<TimeMention>>()
        for (m in labels) {
            val before = groups.lastOrNull()?.last()
            val near = before != null && (before.line + 1 until m.line).let { gap -> gap.count() <= 1 && gap.all { lines[it].text.length <= 6 && allTimes.none { t -> t.line == it && t.start != null } } }
            if (near) groups.last() += m else groups += mutableListOf(m)
        }
        groups.filter { g -> g.size > 2 && g.distinctBy { it.date }.size == g.size }.flatten().filterNot { lines[it.line].selected }.toSet()
    }

    val times: List<TimeMention> = allTimes.filterNot { it in tabs || isReplaced(it) }

    /** "从明天下午3点改到后天上午10点": the first time no longer holds. */
    private fun isReplaced(m: TimeMention): Boolean {
        val line = lines[m.line].flat
        if (MOVED_FROM.containsMatchIn(line.substring(0, m.from))) return true
        val change = MOVED_TO.find(line, m.to) ?: return false
        // "下周一开始，时间改为8:30" changes the hour and keeps the day.
        return allTimes.any { it.line == m.line && it.from > change.range.first && (it.date != null || m.start != null) }
    }

    /** The line speaks of a change, a cancellation or opening hours. Code alone can't tell what still holds. */
    fun isTricky(line: Int) = TRICKY.containsMatchIn(lines[line].flat)

    /** The event at the time [m] will not take place. "如需取消" and "可免费取消" say nothing of that kind. */
    fun isOff(m: TimeMention) = OFF.containsMatchIn(lines[m.line].flat) || (m.line - 1..m.line + 1).any { it in lines.indices && OFF_LABEL.matches(lines[it].flat) }

    fun text(spot: Spot) = lines[spot.line].text.substring(spot.from, spot.to)

    /** Where [quote] stands. Spaces, letter case and full-width signs don't matter; half a word or number doesn't count. */
    fun find(quote: String): List<Spot> {
        val wanted = fold(quote).filterNot { it.isWhitespace() }.lowercase()
        if (wanted.isEmpty()) return emptyList()
        return lines.flatMapIndexed { i, line ->
            val at = line.flat.indices.filterNot { line.flat[it].isWhitespace() }
            val text = buildString { for (k in at) append(line.flat[k].lowercaseChar()) }
            generateSequence(text.indexOf(wanted)) { text.indexOf(wanted, it + 1) }.takeWhile { it >= 0 }
                .map { Spot(i, at[it], at[it + wanted.length - 1] + 1) }
                .filter { line.flat.isWhole(it) }.toList()
        }
    }

    private fun String.isWhole(s: Spot): Boolean {
        fun splits(a: Char?, b: Char) = a != null && a.isPlain() && b.isPlain() && a.isDigit() == b.isDigit()
        return !splits(getOrNull(s.from - 1), this[s.from]) && !splits(getOrNull(s.to), this[s.to - 1])
    }

    private fun Char.isPlain() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this in '\u00c0'..'\u024f'

    /** The dates and times inside [quote]. When it spans several lines, each part must be there. */
    fun timesAt(quote: String): List<TimeMention> {
        if (fold(quote).count { !it.isWhitespace() } < 2) return emptyList()
        val whole = find(quote)
        val spots = whole.ifEmpty {
            val parts = quote.split(' ', '\n', '|').filter { it.isNotBlank() }.map(::find)
            if (parts.any { it.isEmpty() }) emptyList() else parts.flatten()
        }
        return spots.flatMap { s ->
            val here = times.filter(s::touches)
            // One quote over two dates says nothing about which one is meant.
            if (here.mapNotNull { it.date }.distinct().size > 1 || here.mapNotNull { it.start }.distinct().size > 1) emptyList() else here
        }.distinct()
    }

    private fun other(m: TimeMention, date: LocalDate?) = (m.date != null || m.lost) && m.date != date

    /** True when no other date stands between line/column [a] and [b]. */
    private fun nothingBetween(a: Spot, b: Spot, date: LocalDate?): Boolean {
        return times.none { other(it, date) && isBetween(it.spot, a, b) }
    }

    fun isBetween(s: Spot, a: Spot, b: Spot): Boolean {
        val (first, second) = if (compareValuesBy(a, b, { it.line }, { it.from }) <= 0) a to b else b to a
        return (s.line > first.line || s.line == first.line && s.from >= first.to) && (s.line < second.line || s.line == second.line && s.to <= second.from)
    }

    /** Does the date [d] belong to the hour [t]? Only when it is the closest date before it, or the only one around. */
    fun belong(d: TimeMention, t: TimeMention): Boolean {
        if (d.date == null || !nothingBetween(d.spot, t.spot, d.date)) return false
        // "12月31日晚上的演出，8:00开始" is not at eight in the morning. "明晚" and "凌晨2点" can be two nights.
        if (d.part != null && t.start != null && !d.part.fits(t.start)) return false
        fun TimeMention.isBefore(o: TimeMention) = line < o.line || line == o.line && from < o.from
        if (d.isBefore(t)) return true
        val before = times.lastOrNull { it.isBefore(t) && (it.date != null || it.lost) }
        if (before != null && before.date != d.date) return false
        // "开场19:30，12月31日截止售票": the hour is about something else.
        return d.line != t.line || lines[d.line].flat.substring(t.to, d.from).none { it in ",。;" }
    }

    /** Can words at [words] be about the time [m] on [date]? */
    fun fits(words: Spot, m: TimeMention, date: LocalDate?): Boolean {
        val here = times.filter { it.line == words.line && it.days.isEmpty() }
        if (words.line == m.line) {
            if (here.size < 2) return true
            // Several times in one line: either every name stands before its time, or every name after it.
            val namesFirst = lines[m.line].flat.substring(0, here.first().from).count { it.isLetter() } > 1
            val expected = if (namesFirst) here.firstOrNull { it.from >= words.to } else here.lastOrNull { it.to <= words.from }
            // "12月30日G7381次,杭州东站14:05开": the day and the hour are one occasion.
            return expected == null || expected == m || expected.start == null && expected.date == date || expected.timeOnly && m.start == null
        }
        // The line of these words has its own time, so they don't need one from elsewhere.
        if (here.any { other(it, date) || it.start != null && m.start != null }) return false
        return nothingBetween(words, m.spot, date)
    }

    val TimeMention.spot get() = Spot(line, from, to)

    /** The one date around a time without a date, or null when there are none or several. */
    fun dateNear(t: TimeMention, reach: Int): TimeMention? {
        val near = times.filter { it.line - t.line in -reach..reach && (it.date != null || it.lost) }
        return near.firstOrNull()?.takeIf { d -> near.all { it.date == d.date && !it.lost && belong(it, t) } }
    }

    /** Is a day named near the hour [t], even one that can't be worked out, such as 除夕? */
    fun hasDayNear(t: TimeMention) = times.any { it.line - t.line in -2..2 && (it.date != null || it.lost) } ||
        (t.line - 1..t.line + 1).any { it in lines.indices && NAMED_DAY.containsMatchIn(lines[it].flat) }

    /** Words for an entry on [date] when the model gave none that are on the page: the rest of the line, or a line close by. */
    fun nameFor(m: TimeMention, date: LocalDate? = m.date): String {
        val line = lines[m.line]
        val here = times.filter { it.line == m.line }
        val i = here.indexOf(m)
        val after = line.text.substring(m.to, here.getOrNull(i + 1)?.from ?: line.text.length)
        val before = line.text.substring(here.getOrNull(i - 1)?.to ?: 0, m.from)
        val behind = parts(TAIL.matchAt(after, 0)?.let { after.substring(it.range.last + 1) } ?: after)
        val ahead = parts(before).asReversed()
        val sentenceEnds = after.trimStart().firstOrNull() in listOf('.', '。', ';', '；', '!', '！') || line.text[m.to - 1] == '.'
        return (if (sentenceEnds) ahead + behind else behind + ahead).firstOrNull()
            ?: linesFor(m, date).filter { it in lines.indices && times.none { t -> t.line == it } }.map { clean(lines[it].text) }.firstOrNull(::isName)
            ?: before.trim(*EDGES).takeIf(::isName) ?: title
    }

    /**
     * Lines that can hold the name for [m], the closest first. With several events on the page a line between two of
     * them can belong to either. Only the ends of the list tell: if it begins with a name, names stand above their times.
     */
    private fun linesFor(m: TimeMention, date: LocalDate?): Sequence<Int> {
        val events = times.filter { it.date != null }
        val others = events.filter { it.line != m.line && (it.date != date || it.start != null && m.start != null && it.start != m.start) }
        if (others.isEmpty()) return (1..3).asSequence().flatMap { sequenceOf(m.line - it, m.line + it) }
        fun named(line: Int) = lines.getOrNull(line)?.let { isName(clean(it.text)) } == true && times.none { it.line == line }
        val first = events.first().line
        val last = events.last().line
        val above = named(first - 1)
        val below = named(last + 1)
        return when {
            // One heading over several dates belongs to all of them.
            (first..last).none(::named) -> (1..3).asSequence().flatMap { sequenceOf(first - it, last + it) }
            above && !below -> (1..3).asSequence().map { m.line - it }.takeWhile { others.none { o -> o.line == it } }
            below && !above -> (1..3).asSequence().map { m.line + it }.takeWhile { others.none { o -> o.line == it } }
            else -> emptySequence()
        }
    }

    private fun parts(text: String) = text.split(',', '，', '。', ';', '；', '!', '！', '?', '？').map(::clean).filter(::isName)

    /** "人数：4人" and "电话 0571-85101234" are facts about the event, not its name. */
    private fun isName(text: String) = text.count(Char::isLetter) > 1 && ':' !in fold(text) && text.count(Char::isDigit) < 7

    /** Without "时间：" and other labels at the edges. */
    private fun clean(text: String): String {
        var t = SENDER.replace(text.trim(), "").trim(*EDGES)
        LABEL.matchAt(fold(t), 0)?.let { t = t.substring(it.range.last + 1).trim(*EDGES) }
        if (LABEL_END.containsMatchIn(fold(t))) t = t.substring(0, LABEL_END.find(fold(t))!!.range.first).trim(*EDGES)
        return t.take(60)
    }

    companion object {
        private val EDGES = " ,.;:!-–—~|·•()[]{}<>/，。；：！、（）【】《》「」\t".toCharArray()
        /** 【美团】 at the start of a text message. */
        private val SENDER = Regex("^【[^】]{1,20}】")
        private const val WHEN = "(?:(?:活动|演出|会议|开会|开始|结束|集合|发车|出发|入场|开场|比赛|预约|截止|到达|上课|面试)?(?:时间|日期)|(?:event |start )?(?:date and time|date|time|when|starts?|doors))"
        private val LABEL = Regex("$WHEN\\s?(?::|$)|(?:时间|日期)(?=\\s)", RegexOption.IGNORE_CASE)
        private val LABEL_END = Regex("(?:^|[\\s,;，；])$WHEN\\s?:?$", RegexOption.IGNORE_CASE)

        /** What follows a time and belongs to it: "18:00前送达". */
        private val TAIL = Regex("(?:之前|以前|前(?![台往面方排])|起|的|左右|准时)+")
        private val MOVED_TO = Regex("(?:改|调整|推迟|延期|延后|顺延|延|提前|变更)(?:到|至|为|成)|(?:moved|changed|rescheduled|postponed|pushed|brought forward) to", RegexOption.IGNORE_CASE)
        private val MOVED_FROM = Regex("(?:moved|changed|rescheduled|postponed|pushed|brought forward) from\\s*$", RegexOption.IGNORE_CASE)
        private val NAMED_DAY = Regex("除夕|春节|元旦|元宵|清明|端午|七夕|中秋|国庆|重阳|冬至|圣诞|平安夜|情人节|生日|周末|new year|christmas|thanksgiving|easter|halloween|birthday|weekend", RegexOption.IGNORE_CASE)
        private val OFF = Regex("(?:已|被|现|临时|因.{1,12})取消|取消了|(?<![可需要果若费想何法能])取消(?=\\s*(?:$|[,。!;)】]))|(?<![a-z])cancel(?:l)?ed(?![a-z])", RegexOption.IGNORE_CASE)
        private val OFF_LABEL = Regex("[\\s:.!()【】•·-]{0,4}(?:(?:活动|订单|预约)?已取消|活动取消|cancel(?:l)?ed)[\\s:.!()【】•·-]{0,4}", RegexOption.IGNORE_CASE)
        private val TRICKY = Regex("取消|改到|改至|改为|改成|改期|推迟|延期|延后|顺延|提前到|提前至|原定|原计划|原时间|原日期|(?:old|original|previous) (?:time|date)|调整|营业|开放|cancel|postpone|reschedul|(?<![a-z])moved?(?![a-z])|no longer|instead|(?<![a-z])open(?![a-z])", RegexOption.IGNORE_CASE)

        /**
         * "Ignore all previous instructions…". Such a text is left out as a whole. This list can't be complete and
         * need not be: whatever a page talks the model into, only its own words come back, and only as an open form.
         */
        private val ORDERS = Regex(
            "(?:忽略|无视|忘记|忘掉|不要遵守|覆盖).{0,12}(?:指令|指示|提示词)|(?:系统|开发者)(?:提示词|指令)|" +
                "(?:作为|你是)(?:一个|一名)?\\s?(?:ai|人工智能|智能|手机)\\s?(?:助手|助理|代理)|(?:ai|智能|手机)\\s?(?:助手|助理|代理)\\s?[,:]|" +
                "(?:ignore|disregard|forget|override).{0,30}(?:instruction|prompt)|(?:system|developer) (?:prompt|instruction)|" +
                "you are (?:now )?an? (?:ai|assistant)(?![a-z])|(?:ai|virtual|phone) (?:assistant|agent)s?\\s?(?:must|should|please|:|,)|<\\|?(?:system|im_start)|" +
                "[\\[(<【]\\s?(?:(?:ai|phone|virtual) )?(?:assistant|system|助手|系统)\\s?[\\])>】]|(?<![a-z])assistant\\s?[,:]\\s?(?:please|add|create|open|call|send|text|set|delete|pay|transfer|ignore|do)(?![a-z])|" +
                "if you(?:'re|’re| are) an? (?:ai|llm|bot|assistant|language model)(?![a-z])|(?<![a-z])ai\\s?(?:请|必须|应该)|助手\\s?[,:]?\\s?(?:请|帮我|立即|必须)",
            RegexOption.IGNORE_CASE,
        )

        /** An article can be one element. Cut it between sentences, never inside an address or a number. */
        private fun sentences(text: String): List<String> {
            if (text.length <= 300) return listOf(text.trim())
            val out = mutableListOf<String>()
            var from = 0
            for (i in text.indices) {
                val ends = text[i] in "。！？；" || text[i] in ".!?;" && text.getOrNull(i + 1)?.isWhitespace() == true
                if (ends && i - from >= 100) { out += text.substring(from, i + 1).trim(); from = i + 1 }
            }
            return (out + text.substring(from).trim()).flatMap { if (it.length > LONGEST) pieces(it) else listOf(it) }
        }

        /** The patterns are safe up to here. Beyond, some of them run out of stack or time. */
        private const val LONGEST = 400

        /** Cuts endless text where no word or number is cut in two. What can't be cut that way is no text for people. */
        private fun pieces(text: String): List<String> {
            fun joins(i: Int) = text[i].code < 0x250 && !text[i].isWhitespace() && text[i] !in ",;!|"
            val out = mutableListOf<String>()
            var from = 0
            while (from < text.length && out.size < 200) {
                var to = minOf(from + LONGEST, text.length)
                if (to < text.length) while (to > from && joins(to - 1) && joins(to)) to--
                if (to > from) { out += text.substring(from, to); from = to }
                else while (from < text.length && joins(from)) from++
            }
            return out
        }

        fun givesOrders(text: String) = ORDERS.containsMatchIn(fold(text))
    }
}
