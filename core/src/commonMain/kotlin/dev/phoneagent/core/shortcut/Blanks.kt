package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Shortcut

/**
 * Texts with blanks: "给{谁}发短信说{内容}".
 *
 * `{{` and `}}` stand for one brace that means nothing. A blank can also give just a part of its value, because
 * people say "七点半" and a clock wants 7 and 30: `{几点:h}` is 7, `{几点:hh:mm}` is 07:30, `{多久:min}` and
 * `{多久:sec}` are minutes and seconds, `{多少:n}` is a number in digits.
 */
object Blanks {
    const val LONGEST_NAME = 20
    val parts = setOf("h", "hh", "m", "mm", "h:mm", "hh:mm", "min", "sec", "n")

    /** Null when a value is missing or can't be read as the part that is needed. Values are never filled again. */
    fun fill(template: String, values: Map<String, String>): String? = buildString {
        for (p in pieces(template)) append(when (p) {
            is Piece.Plain -> p.text
            is Piece.Hole -> values[p.name]?.takeIf { it.isNotBlank() }?.let { part(it, p.part) } ?: return null
        })
    }

    /** Makes a text safe to put into a template: its braces stay braces. */
    fun escape(text: String): String = text.replace("{", "{{").replace("}", "}}")

    /** The names used in a template, in order. */
    fun names(template: String): Set<String> =
        pieces(template).filterIsInstance<Piece.Hole>().mapTo(linkedSetOf()) { it.name }

    /** What the owner filled in, and the usual value for the rest. */
    fun values(blanks: List<Blank>, given: Map<String, String> = emptyMap()): Map<String, String> = buildMap {
        for (b in blanks) {
            val v = given[b.name]?.takeIf { it.isNotBlank() } ?: b.usual
            if (v.isNotBlank()) put(b.name, v.trim())
        }
    }

    /** Blanks that still have no value. The shortcut can't start before the owner has filled them in. */
    fun missing(blanks: List<Blank>, given: Map<String, String> = emptyMap()): List<Blank> =
        values(blanks, given).let { have -> blanks.filter { it.name !in have } }

    /** What to show before a run: blanks that want an answer each time, and those that have no value. */
    fun toAsk(shortcut: Shortcut): List<Blank> = missing(shortcut.blanks).let { none -> shortcut.blanks.filter { it.ask || it in none } }

    /** Turns a blank back into the words it came from, everywhere in the shortcut. */
    fun undo(shortcut: Shortcut, name: String): Shortcut {
        val value = shortcut.blanks.firstOrNull { it.name == name }?.usual?.takeIf { it.isNotBlank() } ?: return shortcut
        val fixed = shortcut.mapTemplates { template ->
            rebuild(pieces(template).map { p ->
                if (p is Piece.Hole && p.name == name) part(value, p.part)?.let(Piece::Plain) ?: p else p
            })
        }
        return fixed.copy(blanks = fixed.blanks.filter { it.name != name })
    }

    internal fun valid(name: String): Boolean =
        name.length in 1..LONGEST_NAME && name == name.trim() && name.none { it in "{}:" || it.isISOControl() }

    private fun part(value: String, part: String?): String? {
        if (part == null) return value
        if (part == "min") return Spoken.minutes(value)?.toString()
        if (part == "sec") return Spoken.seconds(value)?.toString()
        if (part == "n") return Spoken.number(value)?.toString()
        return Spoken.time(value)?.show(part)
    }
}

internal sealed interface Piece {
    data class Plain(val text: String) : Piece
    data class Hole(val name: String, val part: String? = null) : Piece
}

internal fun pieces(template: String): List<Piece> {
    val out = mutableListOf<Piece>()
    val plain = StringBuilder()
    var i = 0
    while (i < template.length) {
        val c = template[i]
        val twice = i + 1 < template.length && template[i + 1] == c
        if ((c == '{' || c == '}') && twice) { plain.append(c); i += 2; continue }
        val end = if (c == '{') template.indexOf('}', i) else -1
        val inside = if (end > 0) template.substring(i + 1, end) else ""
        val name = inside.substringBefore(':')
        if (end > 0 && Blanks.valid(name)) {
            if (plain.isNotEmpty()) { out += Piece.Plain(plain.toString()); plain.clear() }
            out += Piece.Hole(name, inside.substringAfter(':', "").ifEmpty { null })
            i = end + 1
        } else { plain.append(c); i++ }
    }
    if (plain.isNotEmpty()) out += Piece.Plain(plain.toString())
    return out
}

internal fun rebuild(pieces: List<Piece>): String = pieces.joinToString("") { p ->
    when (p) {
        is Piece.Plain -> Blanks.escape(p.text)
        is Piece.Hole -> if (p.part == null) "{${p.name}}" else "{${p.name}:${p.part}}"
    }
}

/** The words of a template that are not blanks. */
internal fun plainText(template: String): String =
    pieces(template).joinToString(" ") { (it as? Piece.Plain)?.text ?: "" }.trim()

/** Puts [hole] wherever [value] stands in the plain words of a template. */
internal fun swap(template: String, value: String, hole: String): String {
    if (value.isBlank()) return template
    return rebuild(pieces(template).flatMap { p ->
        if (p !is Piece.Plain) return@flatMap listOf(p)
        val spots = places(p.text, value)
        if (spots.isEmpty()) return@flatMap listOf(p)
        buildList {
            var from = 0
            for (s in spots) {
                if (s > from) add(Piece.Plain(p.text.substring(from, s)))
                add(Piece.Hole(hole))
                from = s + value.length
            }
            if (from < p.text.length) add(Piece.Plain(p.text.substring(from)))
        }
    })
}

/**
 * Where [value] stands in [text] as words of its own: "Ann" is not in "Annabel", 5 is not in 15. Chinese has no
 * gaps between words, so there a single character counts only when it is the whole text.
 */
internal fun places(text: String, value: String): List<Int> {
    if (value.isEmpty()) return emptyList()
    if (value.length == 1 && !wordy(value[0])) return if (text.trim() == value) listOf(text.indexOf(value)) else emptyList()
    val out = mutableListOf<Int>()
    var i = text.indexOf(value, ignoreCase = true)
    while (i >= 0) {
        val end = i + value.length
        val free = (i == 0 || !(wordy(text[i - 1]) && wordy(value.first()))) &&
            (end == text.length || !(wordy(text[end]) && wordy(value.last())))
        if (free) out += i
        i = text.indexOf(value, if (free) end else i + 1, ignoreCase = true)
    }
    return out
}

/** Letters and digits of scripts that put gaps between words. */
private fun wordy(c: Char) = c.isLetterOrDigit() && c.code < 0x2E80

/** Every text of a shortcut that may hold blanks. Names of apps and pages are not among them. */
internal fun Shortcut.mapTemplates(f: (String) -> String): Shortcut = copy(
    sentence = f(sentence),
    goals = goals.map(f),
    routes = routes.map { r -> r.copy(steps = r.steps.map { it.mapTemplates(f) }) },
)

internal fun RouteStep.mapTemplates(f: (String) -> String): RouteStep = copy(
    on = on.mapTemplates(f),
    then = then?.mapTemplates(f),
    selector = selector?.copy(text = f(selector.text), near = f(selector.near)),
    move = when (val m = move) {
        is Move.Type -> m.copy(text = f(m.text))
        is Move.OpenPage -> m.copy(values = m.values.mapValues { f(it.value) })
        else -> m
    },
)

internal fun PageMark.mapTemplates(f: (String) -> String) = copy(title = f(title), landmarks = landmarks.map(f))

internal fun RouteStep.templates(): List<String> = buildList { mapTemplates { add(it); it } }
