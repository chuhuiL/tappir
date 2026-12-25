package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.BlankKind
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.TaskRecord

/**
 * Explains the texts of a finished task by the sentence that started it. A text that was typed or tapped is one of:
 * a word of the sentence (it becomes a blank), a word of the phone itself (it stays), or something the model found or
 * made up that day. The last kind must not be repeated blindly.
 */
internal class Words(task: TaskRecord, private val say: Say) {
    /** How a value is read when a clock or a counter wants digits. */
    private enum class Sort { Text, Time, Length, Count }
    private class Slot(val name: String, val sort: Sort, val value: String, val spots: List<IntRange>, val person: Boolean = false)

    private val said = task.said
    /** The task came from a shortcut: its blanks are fixed and this run only shows a new way. Nothing may be added. */
    private val fixed = task.shortcutId != null
    private val slots = mutableListOf<Slot>()
    private val added = mutableListOf<Slot>()
    private val fromOwner = (listOf(said) + task.ownerSaid).joinToString("\n")
    private val notes = (task.notes + task.pages).joinToString("\n")
    /** What the screens had shown before the step that is being looked at. */
    var seenSoFar = ""

    init {
        if (fixed) for ((name, value) in task.blanks.entries.sortedByDescending { it.value.length }) {
            slots += Slot(name, sortOf(name, value), value, places(said, value).map { it until it + value.length }.filter(::isFree))
        }
    }

    val blanks: List<Blank> get() = (slots.sortedBy { it.spots.firstOrNull()?.first ?: Int.MAX_VALUE } + added).map { s ->
        Blank(s.name, when {
            s.person -> BlankKind.Person
            s.sort == Sort.Time -> BlankKind.Time
            // "5分钟" needs its unit, and a keyboard with digits only couldn't type it.
            s.sort == Sort.Count || isNumeric(s.value) -> BlankKind.Number
            else -> BlankKind.Text
        }, usual = s.value)
    }

    fun sentence(): String {
        val parts = mutableListOf<Piece>()
        var from = 0
        for ((spot, slot) in slots.flatMap { s -> s.spots.map { it to s } }.sortedBy { it.first.first }) {
            if (spot.first > from) parts += Piece.Plain(said.substring(from, spot.first))
            parts += Piece.Hole(slot.name)
            from = spot.last + 1
        }
        if (from < said.length) parts += Piece.Plain(said.substring(from))
        return added.fold(rebuild(parts)) { s, slot -> say.withText(s, slot.name) }
    }

    /** Looks for a typed text in the sentence. Call it for the longest text first. */
    fun claimTyped(text: String, person: Boolean, message: Boolean) {
        val core = core(text)
        if (fixed || core.isEmpty() || isNumeric(core) || (!message && UiWords.only(core))) return
        claim(core, person || Personal.isName(said, core), if (message) say.words else say.thing)
    }

    /** Looks for the words of a tapped row in the sentence: the whole text, or its first parts. */
    fun claimTapped(label: String, role: Role) {
        if (fixed || role == Role.Toggle || role == Role.Slider || role == Role.Tab || role == Role.Input) return
        val mostlyFixed = role == Role.Button || role == Role.Icon
        for (part in listOf(label.trim()) + label.split(gaps).take(3)) {
            val core = core(part)
            if (core.length < 2 || isNumeric(core) || UiWords.only(core)) continue
            if (slots.any { it.value.equals(core, ignoreCase = true) }) return
            val person = Personal.isName(said, core)
            if (mostlyFixed && !person) continue
            if (claim(core, person, say.thing)) return
        }
    }

    private fun claim(core: String, person: Boolean, name: String): Boolean {
        if (slots.any { it.value.equals(core, ignoreCase = true) }) return true
        val spots = places(said, core).map { it until it + core.length }.filter(::isFree)
        if (spots.isEmpty()) return false
        add(if (person) say.who else name, Sort.Text, core, spots, person)
        return true
    }

    /** The template for a text that was typed or handed to a page. Null: it is not explained by the sentence. */
    fun typed(text: String, field: String, message: Boolean): String? {
        val core = core(text)
        // "1,2,3,4,5" for 工作日 is as true next week as it is today.
        if (core.isEmpty() || (Fields.isRepeat(field) && repeats.containsMatchIn(said))) return Blanks.escape(text)
        slots.firstOrNull { it.value.equals(core, ignoreCase = true) && !(it.sort != Sort.Text && isNumeric(core)) }?.let { s ->
            val at = text.indexOf(core)
            return Blanks.escape(text.take(at)) + "{${s.name}}" + Blanks.escape(text.drop(at + core.length))
        }
        if (isNumeric(core)) return numeric(core, field)
        // "12月27日" was the day after tomorrow only once.
        if (day.findAll(core).any { places(fromOwner, it.value).isEmpty() }) return null
        // The phone's own words, looked for in a search field, are part of the way.
        if (!message && (UiWords.only(core) || (Fields.isSearch(field) && !isFresh(core)))) return Blanks.escape(text)
        if (!message) return if (isFresh(core)) null else Blanks.escape(text)
        if (isFresh(core) || slots.any { places(core, it.value).isNotEmpty() }) return null
        if (fixed) return if (places(said, core).isNotEmpty()) Blanks.escape(text) else null
        added.firstOrNull { it.value == core }?.let { return "{${it.name}}" }
        // The model wrote it. The owner sees it before every run and can change it.
        if (added.size == MOST_ADDED) return null
        return "{${add(say.words, Sort.Text, core, emptyList(), to = added).name}}"
    }

    /**
     * The template for what an element says. After a blank only text that sticks to it is kept: in "李娜，138 0013 8000"
     * the rest belongs to that one person. Null: it was right on that day only.
     */
    fun label(text: String, role: Role, hasId: Boolean): String? {
        val t = text.trim()
        if (t.isEmpty()) return ""
        if (isNumeric(t)) return numeric(t, "") ?: "".takeIf { hasId && role in named }
        for (s in slots.sortedByDescending { it.value.length }) {
            if (isNumeric(s.value)) continue
            val at = places(t, s.value).firstOrNull() ?: continue
            val before = t.take(at)
            val after = t.drop(at + s.value.length).takeWhile { it.isLetterOrDigit() }
            return if (UiWords.only(before)) Blanks.escape(before) + "{${s.name}}" + Blanks.escape(after) else null
        }
        if (UiWords.only(t) || !isDated(t) || places(said, t).isNotEmpty()) return Blanks.escape(t)
        return "".takeIf { hasId && role in named }
    }

    /** "回复最新的短信" opened 李娜's messages that day. Her row is no part of the way. */
    fun isPicked(label: String, role: Role): Boolean {
        val t = label.trim()
        return role == Role.Item && picked.containsMatchIn(plainText(sentence())) && t.any { it.isLetter() } && !UiWords.only(t) && places(said, t).isEmpty() && slots.none { places(t, it.value).isNotEmpty() }
    }

    /**
     * A goal for every run: "7:30 的闹钟是开的" would be wrong as soon as the time is another one. Null when it names a
     * number or a day that the sentence doesn't explain.
     */
    fun goal(text: String): String? {
        var t = hide(text)
        for (s in slots) t = rebuild(pieces(t).flatMap { p ->
            val spot = (p as? Piece.Plain)?.let { s.spotIn(it.text) } ?: return@flatMap listOf(p)
            listOf(Piece.Plain(p.text.take(spot.first)), Piece.Hole(s.name), Piece.Plain(p.text.drop(spot.last + 1)))
        })
        val left = plainText(t)
        return t.takeIf { left.isNotBlank() && dated.findAll(left).all { it.value in said } }
    }

    /** Where a text says the same time or number as this blank, in whatever words. */
    private fun Slot.spotIn(text: String): IntRange? = when (sort) {
        Sort.Time -> Spoken.times(text).firstOrNull { it.value == Spoken.time(value) }?.let { it.at until it.at + it.words.length }
        Sort.Length -> Spoken.lengths(text).firstOrNull { it.value == Spoken.seconds(value) }?.let { it.at until it.at + it.words.length }
        Sort.Count -> places(text, "${Spoken.number(value)}").firstOrNull()?.let { it until it + "${Spoken.number(value)}".length }
        Sort.Text -> places(text, value).firstOrNull()?.takeIf { isNumeric(value) }?.let { it until it + value.length }
    }

    /** For titles and landmarks: values become blanks. */
    fun hide(text: String): String =
        slots.sortedByDescending { it.value.length }.filter { !isNumeric(it.value) }.fold(Blanks.escape(text.trim())) { s, slot -> swap(s, slot.value, slot.name) }

    /**
     * Numbers that were typed together, with the names of their fields. "7" and "30" belong to "七点半" and not to
     * "七点", although the 7 alone fits both.
     */
    var together: List<Pair<String, String>> = emptyList()

    /** One way to read a part of the sentence as a time, a length or a count. */
    private class Reading(val sort: Sort, val words: String, val spot: IntRange?, val slot: Slot?)

    private fun readings(): List<Reading> = slots.map { Reading(it.sort, it.value, it.spots.firstOrNull(), it) } + if (fixed) emptyList() else {
        fun <T> found(sort: Sort, all: List<Spoken.Found<T>>) = all.map { Reading(sort, it.words, it.at until it.at + it.words.length, null) }
        val counts = counted.findAll(said).filter { m -> said.getOrNull(m.range.first - 1).let { it == null || it !in "0123456789:." } }
        (found(Sort.Time, Spoken.times(said)) + found(Sort.Length, Spoken.lengths(said)) + counts.map { Reading(Sort.Count, it.value, it.range, null) } +
            // "Set an alarm for 8": only the hour and the minutes together tell that it is a time.
            counts.filter { together.size > 1 }.map { Reading(Sort.Time, it.value, it.range, null) }).filter { isFree(it.spot!!) }
    }

    /**
     * 7, 07 and 30 come from "七点半"; 5 comes from "五分钟". [field] tells hours from minutes when both fit. Null when
     * nothing fits, and when two places of the sentence fit equally well: a guess would set the wrong alarm next time.
     */
    private fun numeric(text: String, field: String): String? {
        val fits = readings().filter { it.part(text, field) != null }
        val score = fits.associateWith { r -> together.count { (t, f) -> r.part(t, f) != null } }
        val best = fits.filter { score[it] == score.values.max() }.ifEmpty { return literal(text) }
        val one = best.first()
        // "5分钟" holds the count 5 as well. That is one place, and the first reading is the fuller one.
        fun samePlace(a: Reading, b: Reading) = if (a.slot != null || b.slot != null) a.slot === b.slot else a.spot!!.first <= b.spot!!.last && b.spot.first <= a.spot.last
        if (best.any { !samePlace(one, it) }) return null
        val slot = one.slot ?: add(when (one.sort) { Sort.Time -> say.time; Sort.Length -> say.howLong; else -> say.number }, one.sort, one.words, listOf(one.spot!!))
        return "{${slot.name}${one.part(text, field)}}"
    }

    private fun literal(text: String): String? {
        if (fixed) return if (places(said, text).isNotEmpty()) Blanks.escape(text) else null
        // "138-0013-8000" was typed without the dashes.
        val digits = text.filter { it.isDigit() }
        if (digits.length < LONG) return null
        val spot = longNumber.findAll(said).firstOrNull { m -> m.value.filter { it.isDigit() } == digits && isFree(m.range) }?.range ?: return null
        return "{${add(say.digits, Sort.Text, text, listOf(spot)).name}}"
    }

    /** The part of a blank's value that is this text, or null: ":h" for 7 in "七点半". */
    private fun Reading.part(text: String, field: String): String? = when {
        words.filter { it.isDigit() }.let { it.length >= LONG && it == text.filter { c -> c.isDigit() } } -> ""
        sort == Sort.Time -> Spoken.time(words)?.let { part(it, text, field) }?.let { ":$it" }
        sort == Sort.Length -> lengthPart(words, text)?.let { ":$it" }
        sort == Sort.Count -> ":n".takeIf { "${Spoken.number(words)}" == text }
        else -> null
    }

    private fun sortOf(name: String, value: String): Sort = when {
        Regex("多久|long|分钟|minute", RegexOption.IGNORE_CASE).containsMatchIn(name) && Spoken.seconds(value) != null -> Sort.Length
        Regex("点|时间|time", RegexOption.IGNORE_CASE).containsMatchIn(name) && Spoken.time(value) != null -> Sort.Time
        Spoken.number(value) != null -> Sort.Count
        Spoken.seconds(value) != null -> Sort.Length
        Spoken.time(value) != null -> Sort.Time
        else -> Sort.Text
    }

    private fun lengthPart(length: String, text: String): String? = when (text) {
        "${Spoken.minutes(length)}" -> "min"
        "${Spoken.seconds(length)}" -> "sec"
        else -> null
    }

    private fun part(time: Spoken.Time, text: String, field: String): String? {
        val fits = listOf("h:mm", "hh:mm", "h", "hh", "m", "mm").filter { time.show(it) == text }
        val hour = fits.firstOrNull { it.startsWith("h") }
        val minute = fits.firstOrNull { it.startsWith("m") }
        return if (hour == null || minute == null) hour ?: minute
        else if (Regex("分|min", RegexOption.IGNORE_CASE).containsMatchIn(field)) minute
        else if (Regex("时|点|hour", RegexOption.IGNORE_CASE).containsMatchIn(field)) hour else null
    }

    /** Read from a screen that day, such as a pick-up code: the next run needs a new one. */
    fun isFresh(text: String): Boolean {
        if (places(fromOwner, text).isNotEmpty()) return false
        return places("$notes\n$seenSoFar", text).isNotEmpty() || numbers.findAll(text).any { places(fromOwner, it.value).isEmpty() }
    }

    private fun isFree(range: IntRange) = slots.none { s -> s.spots.any { it.first <= range.last && range.first <= it.last } }

    private fun add(name: String, sort: Sort, value: String, spots: List<IntRange>, person: Boolean = false, to: MutableList<Slot> = slots): Slot {
        val used = (slots + added).map { it.name }
        val free = if (name !in used) name else (2..99).first { "$name$it" !in used }.let { "$name$it" }
        return Slot(free, sort, value, spots, person).also { to += it }
    }

    companion object {
        private const val LONG = 5
        private const val MOST_ADDED = 2
        private val gaps = Regex("[\\s，,·|/()（）:：]+")
        private val longNumber = Regex("\\+?[0-9](?:[\\s()-]{0,2}[0-9]){4,}")
        private val numbers = Regex("[0-9]{3,}")
        private val counted = Regex("(?:[0-9]{1,4}(?![0-9:.])|[一二两三四五六七八九十]{1,3}(?=个|份|张|次|遍|块|元|度|层|号|条|位|人|杯|瓶|件|本|只|页|集|首|倍))")
        private val dated = Regex("[0-9０-９]|星期.|周[一二三四五六日天]|礼拜|(?:mon|tues|wednes|thurs|fri|satur|sun)day", RegexOption.IGNORE_CASE)
        private const val MONTH = "(?:jan|feb|mar|apr|may|june?|july?|aug|sept?|oct|nov|dec)[a-z]*\\.?"
        private val day = Regex("(?:[0-9]{1,2}\\s?月)?[0-9]{1,2}\\s?[日号]|[0-9]{1,2}\\s?月|(?:星期|周|礼拜)[一二三四五六日天]|[0-9]{1,2}/[0-9]{1,2}|" +
            "\\b(?:mon|tues|wednes|thurs|fri|satur|sun)day\\b|\\b$MONTH [0-9]{1,2}\\b|\\b[0-9]{1,2} $MONTH\\b", RegexOption.IGNORE_CASE)
        /** Which row it is, only the page can tell, and next time it is another one. */
        private val picked = Regex("最新|最近|最后|最早|最大|最小|最便宜|最贵|最高|最低|最多|最少|最好|第[一二三四五六七八九十0-9]|随便|任意|上一|下一|未读|新(?:消息|短信|信息|邮件|来)|" +
            "\\b(?:latest|newest|last|recent|oldest|first|second|third|biggest|largest|smallest|cheapest|best|top|any|random|unread|next)\\b", RegexOption.IGNORE_CASE)
        /** Elements whose id alone may stand for them. Rows of a list share one id. */
        private val named = setOf(Role.Button, Role.Icon, Role.Tab, Role.Input, Role.Toggle)

        private val repeats = Regex("每|工作日|周|星期|礼拜|every|week|daily|(?:mon|tues|wednes|thurs|fri|satur|sun)day", RegexOption.IGNORE_CASE)

        fun isDated(text: String) = dated.containsMatchIn(text)
        fun isNumeric(text: String) = text.any { it.isDigit() } && text.none { it.isLetter() }

        /** Without the quotation marks and full stops around it. */
        fun core(text: String) = text.trim { it.isWhitespace() || it in "。，,.!！?？;；:：「」“”\"'《》" }
    }
}
