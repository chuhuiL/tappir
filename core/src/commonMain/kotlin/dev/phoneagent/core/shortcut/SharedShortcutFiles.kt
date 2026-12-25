package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.BlankKind
import dev.phoneagent.core.contract.ImportCheck
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutFiles
import dev.phoneagent.core.contract.Trigger
import dev.phoneagent.core.contract.kind
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.math.roundToInt

/**
 * Writes a shortcut for other people and reads one from other people.
 *
 * Out: a text from a screen leaves the phone only when it is made of the phone's own words ([UiWords]) or stands in the
 * sentence. Everything else is replaced by a blank or left out; a route that can't live without it is left out whole.
 * In: whatever is not understood is refused, not skipped.
 */
class SharedShortcutFiles(
    /** What the policy says about a saved step. The words known here count as well; the higher class wins. */
    private val policyRisk: (RouteStep) -> Risk = { Risk.Look },
    private val newId: () -> String = RecordedShortcutMaker::freshId,
) : ShortcutFiles {

    override fun export(shortcut: Shortcut): String {
        val cleaned = Cleaner(shortcut).clean()
        // The route may have stayed at home, but what the shortcut does is the same.
        val clean = cleaned.copy(risk = (shortcut.routes + cleaned.routes).flatMap { r -> r.steps.indices.map { riskOf(r.steps, it) } }.fold(shortcut.risk) { a, b -> maxOf(a, b) })
        val body = json.encodeToJsonElement(Shortcut.serializer(), clean).jsonObject
        return json.encodeToString(JsonObject.serializer(), JsonObject(linkedMapOf<String, JsonElement>("format" to JsonPrimitive(FORMAT)) + body))
    }

    override fun check(text: String, lang: Lang): ImportCheck {
        val say = Say(lang)
        if (text.length > MOST_CHARS) return ImportCheck.Bad(say.tooBig())
        if (depth(text) > MOST_DEPTH) return ImportCheck.Bad(say.notAShortcut())
        val read = try {
            val tree = json.parseToJsonElement(text.removePrefix("\uFEFF"))
            if (strings(tree).any(::hidesSomething)) return ImportCheck.Bad(say.hidden())
            val format = (tree.jsonObject["format"] as? JsonPrimitive)?.content?.toIntOrNull()
            if (format != null && format > FORMAT) return ImportCheck.Bad(say.newer())
            json.decodeFromJsonElement(Shortcut.serializer(), tree)
        } catch (e: IllegalArgumentException) { // Every error of the JSON library is one of these.
            return ImportCheck.Bad(reason(e, say))
        }
        problem(read, say)?.let { return ImportCheck.Bad(it) }
        return accept(read, say)
    }

    private fun accept(read: Shortcut, say: Say): ImportCheck {
        val words = (listOf(read.sentence) + read.goals).maxOf(StepRisk::ofWords)
        val risk = maxOf(read.risk, words)
        val timed = read.triggers.filterIsInstance<Trigger.AtTime>()
        val shortcut = read.copy(
            id = newId(),
            origin = Origin.Imported,
            risk = risk,
            blanks = read.blanks.map { it.copy(usual = "", ask = true) },
            triggers = timed.map { it.copy(on = false) },
            routes = read.routes.map { it.copy(lastGoodMs = 0, misses = 0) },
        )
        val many = read.routes.size > 1
        val steps = read.goals.map(say::goal) + read.routes.flatMap { r ->
            r.steps.indices.map { i -> (if (many) "${platformName(r.platform)}: " else "") + say.step(r.steps[i], riskOf(r.steps, i)) }
        }
        return ImportCheck.Ok(shortcut, steps, listOfNotNull(
            say.riskIs(risk),
            say.noRoute().takeIf { read.routes.isEmpty() },
            say.hasLink().takeIf { strings(json.encodeToJsonElement(Shortcut.serializer(), shortcut)).any(Personal::hasLink) },
            say.triggersOff().takeIf { read.triggers.isNotEmpty() },
            say.usualRemoved().takeIf { read.blanks.any { it.usual.isNotEmpty() || !it.ask } },
            say.firstRun(),
        ))
    }

    /** A button may say 好 and be called "send_button". The id counts as much as the words. */
    private fun riskOf(steps: List<RouteStep>, index: Int): Risk {
        val byId = steps.map { step -> step.copy(selector = step.selector?.copy(text = "")) }
        return maxOf(StepRisk.of(steps, index), StepRisk.of(byId, index), policyRisk(steps[index]))
    }

    /** The first thing that is wrong, in the owner's words, or null. */
    private fun problem(s: Shortcut, say: Say): String? {
        fun bad(where: String) = say.badPart(where)
        if (s.format != FORMAT) return say.newer()
        if (s.sentence.isBlank() || s.sentence.length > 500 || s.name.isBlank() || s.name.length > 40) return bad("sentence, name")
        if (s.icon.isBlank() || s.icon.length > 16 || s.icon.any { it.isLetterOrDigit() } || s.about.length > 1000 || s.author.length > 60) return bad("icon, about, author")
        if (s.goals.size > 12 || s.goals.any { it.isBlank() || it.length > 200 }) return bad("goals")
        if (s.blanks.size > 8 || s.blanks.map { it.name }.toSet().size != s.blanks.size) return bad("blanks")
        if (s.blanks.any { !Blanks.valid(it.name) || it.choices.size > 20 || it.choices.any { c -> c.isBlank() || c.length > 60 } || (it.kind == BlankKind.Choice && it.choices.size < 2) }) return bad("blanks")
        if (s.triggers.size > 10 || s.triggers.any { it is Trigger.AtTime && !NextRun.isValid(it) }) return bad("triggers")
        if (s.routes.size > Platform.entries.size || s.routes.map { it.platform }.toSet().size != s.routes.size) return bad("routes")

        val known = s.blanks.map { it.name }.toSet()
        val templates = listOf(s.sentence) + s.goals + s.routes.flatMap { r -> r.steps.flatMap { it.templates() } }
        for (hole in templates.flatMap(::pieces).filterIsInstance<Piece.Hole>()) {
            if (hole.name !in known || (hole.part != null && hole.part !in Blanks.parts)) return bad("{${hole.name}}")
        }
        for (r in s.routes) {
            // Pages that the phone opens by itself belong to no app that is known in advance.
            val noApp = r.app.isEmpty() && r.steps.all { it.on.app.isEmpty() }
            if (r.steps.isEmpty() || r.steps.size > MOST_STEPS || r.appVersion.length > 60 || !(noApp || isAppId(r.app))) return bad("routes")
            r.steps.forEachIndexed { i, step ->
                stepProblem(step)?.let { return bad("$it, ${platformName(r.platform)} ${i + 1}") }
                val needed = riskOf(r.steps, i)
                if (needed == Risk.Never) return say.forbidden(say.step(step, needed))
                if (needed > s.risk) return say.riskTooLow(say.step(step, Risk.Look), s.risk, needed)
            }
        }
        return null
    }

    private fun stepProblem(step: RouteStep): String? {
        val m = step.move
        val s = step.selector
        val anywhere = Detours.fromAnywhere(m)
        val texts = step.templates() + m.target
        return when {
            // Known moves, but not for a saved route: it can't ask, give up or say that it is done.
            m is Move.Ask || m is Move.HandOver || m is Move.Done || m is Move.GiveUp -> m.kind.wire
            texts.any { it.length > 300 } -> "text"
            s != null && s.viewId.length > 150 -> "viewId"
            (step.on.landmarks.size + (step.then?.landmarks?.size ?: 0)) > 40 -> "landmarks"
            !(anywhere || m == Move.ReadList) && !isAppId(step.on.app) -> "on"
            step.then != null && !isAppId(step.then.app) -> "then"
            m is Move.OpenApp && (m.name.isBlank() || m.name.length > 60) -> "open_app"
            m is Move.OpenPage && (m.name.isBlank() || m.name.length > 60 || m.values.size > 10 || m.values.keys.any { it.length > 40 }) -> "open_page"
            m is Move.Wait && m.ms !in 0..10_000 -> "wait"
            m is Move.Scroll && m.element != 0 -> "element"
            m is Move.Drag -> m.kind.wire.takeIf { Sliders.percent(m) == null || s?.role != Role.Slider || s.text.isBlank() }
            m is Move.Tap || m is Move.Hold || m is Move.Type -> when {
                elementOf(m) != 0 || pointOf(m) != null -> "element"
                s == null || (s.text.isBlank() && s.viewId.isBlank()) || s.nth !in 0..100 -> "selector"
                m is Move.Tap && m.target !in setOf("", Say.ON, Say.OFF) -> "target"
                m is Move.Tap && s.role == Role.Toggle && m.target.isEmpty() -> "target"
                m !is Move.Tap && m.target.isNotEmpty() -> "target"
                else -> null
            }
            else -> null
        }
    }

    private fun elementOf(m: Move) = when (m) { is Move.Tap -> m.element; is Move.Hold -> m.element; is Move.Type -> m.element; else -> 0 }
    private fun pointOf(m: Move) = when (m) { is Move.Tap -> m.at; is Move.Hold -> m.at; else -> null }

    private fun isAppId(app: String) = app.length <= 150 && appId.matches(app)

    private fun platformName(p: Platform) = if (p == Platform.IPhone) "iPhone" else "Android"

    private fun reason(e: IllegalArgumentException, say: Say): String {
        val m = e.message.orEmpty()
        fun name(r: Regex) = r.find(m)?.groupValues?.get(1)?.filter { it.isLetterOrDigit() || it in "_-" }?.take(30)?.ifEmpty { null }
        name(unknownMove)?.let { return say.unknownMove(it) }
        name(unknownKey)?.let { return say.unknownField(it) }
        return say.notAShortcut()
    }

    companion object {
        const val FORMAT = 1
        /** Read no more than this from a file before calling [check]. Real shortcuts have a tenth of it. */
        const val MOST_CHARS = 64 * 1024
        private const val MOST_STEPS = 60
        private const val MOST_DEPTH = 12

        @OptIn(ExperimentalSerializationApi::class)
        private val json = Json { classDiscriminator = "do"; prettyPrint = true; prettyPrintIndent = "  "; ignoreUnknownKeys = false }
        private val appId = Regex("[A-Za-z][A-Za-z0-9_-]*(?:\\.[A-Za-z0-9_-]+)*")
        private val unknownMove = Regex("Serializer for subclass '([^']*)'")
        private val unknownKey = Regex("unknown key '([^']*)'")

        /** Brackets inside brackets, so that a file made of a million "[" never reaches the parser. */
        private fun depth(text: String): Int {
            var now = 0
            var most = 0
            var quoted = false
            var i = 0
            while (i < text.length) {
                when (text[i]) {
                    '\\' -> if (quoted) i++
                    '"' -> quoted = !quoted
                    '[', '{' -> if (!quoted) most = maxOf(most, ++now)
                    ']', '}' -> if (!quoted) now--
                }
                i++
            }
            return most
        }

        /** Every text of a file, names of fields included. */
        internal fun strings(e: JsonElement): List<String> = when (e) {
            is JsonObject -> e.flatMap { (k, v) -> strings(v) + k }
            is JsonArray -> e.flatMap(::strings)
            is JsonPrimitive -> if (e.isString) listOf(e.content) else emptyList()
        }

        /**
         * Characters that make a text look different from what it is: control characters, zero-width and
         * right-to-left marks, tags, letters that draw nothing, long gaps that push words out of sight.
         */
        internal fun hidesSomething(text: String): Boolean {
            if (gap.containsMatchIn(text)) return true
            for ((i, c) in text.withIndex()) when {
                // Joins the parts of one emoji. Anywhere else it is a hidden character.
                c == '\u200D' -> if (i == 0 || i == text.lastIndex || !(text[i - 1].isLowSurrogate() || text[i - 1] == '\uFE0F' || text[i - 1] in '\u2600'..'\u27BF') ||
                    !(text[i + 1].isHighSurrogate() || text[i + 1] in '\u2600'..'\u27BF')) return true
                c.category in hiddenKinds || c in invisible || c in '\uFE00'..'\uFE0D' -> return true
                c.isHighSurrogate() -> if (text.getOrNull(i + 1)?.isLowSurrogate() != true || c >= '\uDB40') return true
                c.isLowSurrogate() -> if (text.getOrNull(i - 1)?.isHighSurrogate() != true) return true
            }
            return false
        }

        private val gap = Regex("[\\s\u00A0\u2000-\u200A\u3000]{6,}")
        private val hiddenKinds = setOf(
            CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR,
            CharCategory.PRIVATE_USE, CharCategory.UNASSIGNED,
        )
        private const val invisible = "\u034F\u115F\u1160\u17B4\u17B5\u2800\u3164\uFFA0"
    }
}

/** Takes everything out of a shortcut that belongs to its owner. */
private class Cleaner(private val from: Shortcut) {
    private val say = Say(from.lang)
    private val blanks = from.blanks.toMutableList()
    private var s = from

    fun clean(): Shortcut {
        // A line break in the sentence is fine here and refused over there.
        s = s.copy(sentence = visible(s.sentence), goals = s.goals.map(::visible), name = visible(s.name), about = visible(s.about), author = visible(s.author))
        // Braces around something that is no blank of this shortcut are just braces around words.
        val known = from.blanks.map { it.name }.toSet()
        s = s.mapTemplates { t -> rebuild(pieces(t).map { p -> if (p is Piece.Hole && (p.name !in known || p.part != null && p.part !in Blanks.parts)) Piece.Plain(listOfNotNull(p.name, p.part).joinToString(":")) else p }) }
        // What the owner filled in, wherever it was written out again.
        for (b in from.blanks.sortedByDescending { it.usual.length }) if (b.usual.isNotBlank()) hide(b.usual.trim(), b.name)
        for (i in blanks.indices) if (!isImpersonal(blanks[i].name)) rename(i, newName(if (blanks[i].kind == BlankKind.Person) say.who else say.thing))
        // Blanks the owner turned back into words: typed or tapped texts that stand in the sentence.
        for ((words, name) in s.routes.flatMap { r -> r.steps.flatMap(::ownWords) }.distinctBy { it.first }.sortedByDescending { it.first.length }) {
            if (places(plainText(s.sentence), words).isEmpty()) continue
            val person = Personal.isName(s.sentence, words)
            hide(words, if (person) newBlank(BlankKind.Person, say.who) else newBlank(BlankKind.Text, name))
        }
        // Whatever still looks like a name, a message or a number.
        for (n in 1..MOST_FINDS) {
            val f = Personal.find(s.sentence) ?: break
            val blank = newBlank(f.kind, when (f.what) {
                Personal.What.Who -> say.who
                Personal.What.Message -> say.words
                Personal.What.Digits -> say.digits
                Personal.What.Email -> say.email
                Personal.What.Link -> say.link
            })
            if (f.tail) s = s.copy(sentence = cutTail(s.sentence, f.words, blank))
            for (words in f.words.split('\u0000').map(Words::core)) if (words.any { it.isLetterOrDigit() } && (words.length > 1 || !f.tail)) hide(words, blank)
            // "QQ12345678" is one word, and the number has to go all the same.
            s = s.copy(sentence = rebuild(pieces(s.sentence).flatMap { p ->
                if (p !is Piece.Plain || f.words !in p.text) listOf(p) else p.text.split(f.words).flatMapIndexed { i, t -> if (i == 0) listOf(Piece.Plain(t)) else listOf(Piece.Hole(blank), Piece.Plain(t)) }
            }))
        }
        val shown = blanks.map { b ->
            val choices = b.choices.takeIf { all -> all.all { UiWords.only(it, s.sentence) || Words.isNumeric(it) && it.length < 5 } }.orEmpty()
            Blank(b.name, if (b.kind == BlankKind.Choice && choices.isEmpty()) BlankKind.Text else b.kind, choices = choices)
        }
        val routes = s.routes.mapNotNull(::route)
        // A name that was only the beginning of the sentence may end in the middle of 欧阳娜娜, so it is made again.
        val isOwn = from.name.isNotBlank() && from.name != Naming.name(from.sentence, from.lang)
        val name = s.name.takeIf { isOwn && isImpersonal(it) } ?: Naming.name(s.sentence, s.lang)
        return Shortcut(
            id = "shared", name = name, icon = s.icon, sentence = s.sentence, lang = s.lang,
            blanks = shown.filter { b -> used(routes).any { it == b.name } },
            // All or none: half a list would tell the model that the rest doesn't matter. Without one it writes its own.
            goals = s.goals.takeIf { all -> all.all(::isPublic) }.orEmpty(),
            routes = routes,
            risk = s.risk,
            about = s.about.takeIf(::isImpersonal).orEmpty(),
            author = s.author,
        )
    }

    private fun visible(text: String) = if (!SharedShortcutFiles.hidesSomething(text)) text else
        text.replace(Regex("\\s+"), " ").let { t -> if (SharedShortcutFiles.hidesSomething(t)) t.filter { it.code < 0x2000 && !it.isISOControl() || it.isLetterOrDigit() || it in "，。！？、：；「」“”‘’（）《》…—" } else t }.trim()

    private fun isImpersonal(text: String) = text.isNotBlank() && !Personal.hasLongNumber(text) && Personal.find(Blanks.escape(text)) == null

    /** Puts one blank in place of [tail], the end of the sentence. Every blank inside [tail] is one zero character. */
    private fun cutTail(template: String, tail: String, blank: String): String {
        var left = tail.length
        val kept = pieces(template).toMutableList()
        while (left > 0 && kept.isNotEmpty()) {
            val last = kept.removeAt(kept.lastIndex)
            if (last is Piece.Plain && last.text.length > left) kept += Piece.Plain(last.text.dropLast(left))
            left -= if (last is Piece.Plain) last.text.length else 1
        }
        val quote = (kept.lastOrNull() as? Piece.Plain)?.text?.lastOrNull()?.let { mapOf('「' to "」", '“' to "”", '"' to "\"")[it] }
        return rebuild(kept + Piece.Hole(blank) + listOfNotNull(quote?.let(Piece::Plain)))
    }

    private fun used(routes: List<Route>) = (listOf(s.sentence) + s.goals + routes.flatMap { r -> r.steps.flatMap { it.templates() } }).flatMap { Blanks.names(it) }.toSet()

    /** Puts a blank in place of [value] everywhere. Names and descriptions can't hold blanks, so it is cut out there. */
    private fun hide(value: String, blank: String) {
        // The digits of a time or a count are everywhere; only in the sentence do they mean this value.
        val everywhere = !Words.isNumeric(value) || value.count { it.isDigit() } >= 5
        s = if (everywhere) s.mapTemplates { swap(it, value, blank) } else s.copy(sentence = swap(s.sentence, value, blank))
        if (!everywhere) return
        fun cut(text: String): String = places(text, value).asReversed().fold(text) { t, at -> t.removeRange(at, at + value.length) }.replace("  ", " ").trim()
        val name = cut(s.name)
        s = s.copy(name = if (name == s.name) name else "", about = if (places(s.about, value).isEmpty()) s.about else "", author = if (places(s.author, value).isEmpty()) s.author else "")
        for ((i, b) in blanks.withIndex()) if (places(b.name, value).isNotEmpty()) rename(i, newName(say.thing))
    }

    private fun rename(index: Int, name: String) {
        val old = blanks[index].name
        blanks[index] = blanks[index].copy(name = name)
        s = s.mapTemplates { t -> rebuild(pieces(t).map { if (it is Piece.Hole && it.name == old) it.copy(name = name) else it }) }
    }

    private fun newBlank(kind: BlankKind, name: String): String = newName(name).also { blanks += Blank(it, kind) }
    private fun newName(name: String): String = blanks.map { it.name }.let { used -> if (name !in used) name else (2..99).map { "$name$it" }.first { it !in used } }

    /** Texts of a step that are not the phone's own, and what to call the blank for them. */
    private fun ownWords(step: RouteStep): List<Pair<String, String>> {
        val texts = when (val m = step.move) {
            is Move.Type -> listOf(m.text to if (StepRisk.isSearch(step)) say.thing else say.words)
            is Move.OpenPage -> m.values.values.map { it to say.thing }
            else -> listOfNotNull(step.selector?.takeIf { it.role != Role.Toggle && it.role != Role.Tab }?.let { it.text to say.thing })
        }
        return texts.flatMap { (text, name) -> pieces(text).filterIsInstance<Piece.Plain>().map { Words.core(it.text) to name } }
            .filter { (words, _) -> words.length >= 2 && !UiWords.only(words) }
    }

    private fun isPublic(text: String) = UiWords.only(text, s.sentence) && !SharedShortcutFiles.hidesSomething(text)

    private fun route(r: Route): Route? {
        val steps = r.steps.mapIndexed { i, it -> step(it, r.steps.getOrNull(i + 1)) ?: return null }
        return Route(r.platform, r.app, r.appVersion, steps)
    }

    private fun step(step: RouteStep, next: RouteStep?): RouteStep? {
        val move = when (val m = step.move) {
            is Move.Tap -> Move.Tap(target = m.target.takeIf { it == Say.ON || it == Say.OFF }.orEmpty())
            is Move.Hold -> Move.Hold()
            is Move.Type -> if (isPublic(m.text)) Move.Type(text = m.text) else return null
            is Move.OpenPage -> if (m.values.values.all(::isPublic)) m else return null
            is Move.Scroll -> Move.Scroll(m.direction)
            // An icon on the home screen may be a person. The id of the app behind it says the same to a phone.
            is Move.OpenApp -> if (isPublic(m.name)) m else Move.OpenApp((next?.on?.app.orEmpty().ifEmpty { step.then?.app.orEmpty() }).ifEmpty { return null })
            else -> m
        }
        val selector = step.selector?.let { sel ->
            val id = sel.viewId.takeIf { viewId.matches(it) }.orEmpty()
            val text = sel.text.takeIf(::isPublic).orEmpty()
            // The rows of a list share one id. Without its words a row is any row.
            if (text.isEmpty() && (id.isEmpty() || sel.role == Role.Item && sel.text.isNotEmpty()) && move !is Move.Scroll) return null
            val near = sel.near.takeIf(::isPublic).orEmpty()
            // The third 删除 button was the third one on that list only.
            val moved = near != sel.near || text != sel.text
            Selector(sel.role, text, id, near, if (moved) 0 else sel.nth, sel.at?.takeIf { !moved }?.let { Point(short(it.x), short(it.y)) })
        }
        return RouteStep(mark(step.on), move, selector, step.then?.let(::mark))
    }

    private fun short(share: Double) = (share * 1000).roundToInt() / 1000.0

    /** The walker compares only what is left: a page without a saved title may have any. */
    private fun mark(m: PageMark) = PageMark(m.app, m.title.takeIf(::isPublic).orEmpty(), m.landmarks.filter {
        !SharedShortcutFiles.hidesSomething(it) && if (it.startsWith("id:")) viewId.matches(it) else UiWords.only(it, s.sentence, glued = true)
    })

    private companion object {
        const val MOST_FINDS = 60
        /** Ids are chosen by the maker of the app. A long number in one may be the id of a contact. */
        val viewId = Regex("(?!.*[0-9]{4})[A-Za-z0-9_.:/-]{1,150}")
    }
}
