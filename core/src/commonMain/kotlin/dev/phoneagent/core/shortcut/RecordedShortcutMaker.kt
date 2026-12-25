package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.SaveDraft
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutMaker
import dev.phoneagent.core.contract.TaskRecord
import kotlin.random.Random

/**
 * Makes a shortcut from the log of a finished task, without a model.
 *
 * A saved step holds nothing that was true on one day only. Where the task needed judgement, such as a code read from
 * a message, the route ends with [Move.ReadList]: up to there code walks alone, from there the model goes on.
 *
 * For a task that a shortcut started it uses the blanks of that shortcut, so its route can replace the old one.
 */
class RecordedShortcutMaker(private val newId: () -> String = ::freshId) : ShortcutMaker {

    override fun draft(task: TaskRecord, ending: Ending, platform: Platform, appVersion: String): SaveDraft? {
        if (ending !is Ending.Done || task.said.isBlank()) return null
        if (task.log.none { it.worked && Detours.isPhoneMove(it) }) return null
        val say = Say(task.lang)
        val words = Words(task, say)
        val made = RouteBuilder(task, ending, words, say).build()
        val sentence = words.sentence()
        val risk = riskOf(task, made.steps)
        val route = made.steps.takeIf { ending.certain && it.isWorthWalking() }?.let { route(platform, appVersion, it) }
        return SaveDraft(
            Shortcut(
                id = newId(),
                name = Naming.name(sentence, task.lang),
                icon = Naming.icon(sentence),
                sentence = sentence,
                lang = task.lang,
                blanks = words.blanks,
                goals = task.goals.mapNotNull { words.goal(it.text) },
                routes = listOfNotNull(route),
                risk = risk,
            ),
            droppedSteps = made.dropped,
            warnings = listOfNotNull(
                when {
                    !ending.certain -> say.modelAlways(say.whyUncertain())
                    made.stop == null -> null
                    route == null -> say.modelAlways(made.stop)
                    else -> say.modelFrom(made.steps.size, made.stop)
                },
                say.asksEachTime().takeIf { risk == Risk.ReachOut || risk == Risk.Serious },
                say.yoursInside().takeIf { risk >= Risk.OwnerOnly },
            ),
        )
    }

    private fun route(platform: Platform, appVersion: String, steps: List<RouteStep>): Route {
        val apps = steps.map { it.on.app }.filter { it.isNotEmpty() } + listOfNotNull(steps.last().then?.app)
        return Route(platform, app = apps.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty(), appVersion = appVersion, steps = steps)
    }

    private fun List<RouteStep>.isWorthWalking() = any { it.move != Move.ReadList }

    companion object {
        internal fun riskOf(task: TaskRecord, steps: List<RouteStep>): Risk {
            val logged = task.log.filter { it.worked }.maxOfOrNull { maxOf(it.risk, if (it.move is Move.HandOver) Risk.OwnerOnly else Risk.Look) } ?: Risk.Look
            return maxOf(logged, steps.indices.maxOfOrNull { StepRisk.of(steps, it) } ?: Risk.Look)
        }

        /** Random, so that no two phones make the same id and a shared file can't overwrite anything. */
        internal fun freshId(): String = (1..12).map { "abcdefghijklmnopqrstuvwxyz234567"[Random.nextInt(32)] }.joinToString("")
    }
}

/** Turns the log into steps. [Made.stop] says why the model is needed from the last step on. */
private class RouteBuilder(private val task: TaskRecord, private val ending: Ending.Done, private val words: Words, private val say: Say) {
    class Made(val steps: List<RouteStep>, val dropped: Int, val stop: String?)
    private class Linked(val step: RouteStep, val line: LogLine?)
    private class Converted(val steps: List<Linked>, val stop: String?, val stoppedAt: LogLine?)

    fun build(): Made {
        val asked = isQuestion()
        // Whoever asked something is done when the page is there. The way back to the home screen is not part of it.
        val lines = Detours.drop(if (asked) withoutWayBack(task.log) else task.log, task.said)
        claim(lines)

        var done = convert(lines)
        // Words that were read in another app: the model has to begin there, not where they were typed.
        done.stoppedAt?.let(::readBefore)?.let { earlier -> convert(earlier).let { done = Converted(it.steps, done.stop, null) } }
        // "…, then tell me the battery level" wants an answer too, after all the switches.
        val stop = done.stop ?: if (asked || wantsAnswer.containsMatchIn(plainText(words.sentence()))) say.whyReads() else null
        val steps = linked(startSomewhere(done.steps)) + if (stop == null) emptyList() else listOf(RouteStep(PageMark(""), Move.ReadList))
        return Made(steps, dropped = task.log.count(Detours::isPhoneMove) - lines.count(Detours::isPhoneMove), stop = stop)
    }

    private fun convert(lines: List<LogLine>): Converted {
        val steps = mutableListOf<Linked>()
        for ((i, line) in lines.withIndex()) {
            words.together = typedTogether(lines, i)
            words.seenSoFar = before(line).filter { it.move !is Move.Type }.joinToString("\n") { it.result }
            val made = step(line)
            if (made.step == null) return Converted(steps, made.why, line.takeIf { made.fresh })
            steps += Linked(made.step, line)
        }
        return Converted(steps, null, null)
    }

    /** The numbers that were handed to one page at once, or typed one after the other on one page. */
    private fun typedTogether(lines: List<LogLine>, at: Int): List<Pair<String, String>> {
        val move = lines[at].move
        if (move is Move.OpenPage) return move.values.filter { Words.isNumeric(it.value) }.map { it.value.trim() to it.key }
        fun belongs(l: LogLine) = l.move is Move.Type && l.trace?.before?.app == lines[at].trace?.before?.app && l.trace?.before?.title == lines[at].trace?.before?.title
        if (move !is Move.Type) return emptyList()
        val run = lines.take(at).takeLastWhile(::belongs) + lines.drop(at).takeWhile(::belongs)
        return run.map { (it.move as Move.Type).text.trim() to field(it) }.filter { Words.isNumeric(it.first) }
    }

    /** The way to the app that was open before [line]'s app was, or null when there was none. */
    private fun readBefore(line: LogLine): List<LogLine>? {
        val before = before(line).filter { it.worked }
        val left = before.indexOfLast { Detours.fromAnywhere(it.move) || opensApp(it) }
        return Detours.drop(withoutWayBack(before.take(maxOf(left, 0))), task.said).ifEmpty { null }
    }

    private fun before(line: LogLine) = task.log.takeWhile { it.step != line.step || it.move != line.move || it.trace?.before != line.trace?.before }

    private fun withoutWayBack(log: List<LogLine>): List<LogLine> =
        log.dropLastWhile { !it.worked || !Detours.isPhoneMove(it) || it.move == Move.Back || it.move == Move.Home }.ifEmpty { log }

    private fun claim(lines: List<LogLine>) {
        class Typed(val text: String, val field: String, val byHand: Boolean)
        val typed = lines.flatMap { l ->
            when (val m = l.move) {
                is Move.Type -> listOf(Typed(m.text, field(l), true))
                is Move.OpenPage -> m.values.filter { !Fields.isLabel(it.key) }.map { Typed(it.value, it.key, false) }
                else -> emptyList()
            }
        }
        typed.sortedByDescending { it.text.length }.forEach { words.claimTyped(it.text, Fields.isRecipient(it.field), if (it.byHand) Fields.isMessage(it.field) else Fields.isBody(it.field)) }
        lines.forEach { l ->
            val s = l.trace?.selector
            if (s != null && (l.move is Move.Tap || l.move is Move.Hold) && !opensApp(l)) { words.claimTapped(s.text, s.role); words.claimTapped(s.near, s.role) }
        }
    }

    private class Step(val step: RouteStep?, val why: String = "", val fresh: Boolean = false)

    private fun step(line: LogLine): Step {
        val move = line.move
        if (move is Move.HandOver) return Step(null, say.whyYours())
        val on = line.trace?.before?.let(::mark) ?: PageMark("")
        if (Detours.fromAnywhere(move)) {
            if (move !is Move.OpenPage) return Step(RouteStep(PageMark(""), move))
            val values = move.values.mapValues { (key, v) -> words.typed(v, key, message = Fields.isBody(key)) ?: return Step(null, say.whyFresh(v), fresh = true) }
            return Step(RouteStep(PageMark(""), move.copy(values = values)))
        }
        if (opensApp(line)) return Step(RouteStep(PageMark(""), Move.OpenApp(line.trace!!.selector!!.text)))
        if (line.trace == null) return Step(null, say.whyNoTrace())
        when (move) {
            Move.Back, Move.Enter -> return Step(RouteStep(on, move))
            is Move.Drag -> return Sliders.wanted(line)?.let { (name, percent) -> Step(RouteStep(on, Sliders.move(percent), Selector(Role.Slider, name))) } ?: Step(null, say.whyNoTrace())
            is Move.Scroll -> return Step(RouteStep(on, Move.Scroll(move.direction), line.trace.selector?.let(::where)))
            else -> Unit
        }
        val found = line.trace.selector ?: return Step(null, say.whyNoTrace())
        if (!settings.containsMatchIn(line.trace.before.app) && words.isPicked(found.text, found.role)) return Step(null, say.whyFresh(found.text))
        val selector = selector(found) ?: return Step(null, say.whyFresh(found.text), fresh = true)
        return when (move) {
            is Move.Tap -> {
                val wanted = Switches.wanted(line)
                if (found.role == Role.Toggle && wanted == null) Step(null, say.whySwitch())
                else if (found.role == Role.Slider) Step(null, say.whyNoTrace())
                else Step(RouteStep(on, Move.Tap(target = when (wanted) { true -> Say.ON; false -> Say.OFF; null -> "" }), selector))
            }
            is Move.Hold -> Step(RouteStep(on, Move.Hold(), selector))
            is Move.Type -> if (move.text.isEmpty() && Fields.isSecret(field(line))) Step(null, say.whyYours())
            else words.typed(move.text, field(line), Fields.isMessage(field(line)))
                ?.let { Step(RouteStep(on, Move.Type(text = it), selector)) } ?: Step(null, say.whyFresh(move.text), fresh = true)
            else -> Step(null, say.whyNoTrace())
        }
    }

    private fun selector(s: Selector): Selector? {
        val text = words.label(s.text, s.role, s.viewId.isNotEmpty()) ?: return null
        val near = words.label(s.near, Role.Text, false).orEmpty()
        // The place among equal rows was true for that one person only.
        val moved = Blanks.names(text).isNotEmpty() || Blanks.names(near).isNotEmpty() || (text.isEmpty() && s.text.isNotEmpty())
        return s.copy(text = text, near = near, nth = if (moved) 0 else s.nth, at = if (moved) null else s.at)
    }

    /** The list that was scrolled. Its text would be its rows, so only id and role are kept. */
    private fun where(s: Selector) = Selector(s.role, viewId = s.viewId)

    private fun mark(m: PageMark) = PageMark(m.app, words.hide(m.title), m.landmarks.map(words::hide))

    /** A task may begin inside an app that was open already. The next run starts from somewhere else. */
    private fun startSomewhere(steps: List<Linked>): List<Linked> {
        val first = steps.firstOrNull() ?: return steps
        val app = first.line?.trace?.before?.app.orEmpty()
        if (Detours.fromAnywhere(first.step.move) || app.isEmpty()) return steps
        return listOf(Linked(RouteStep(PageMark(""), if (isLauncher(app)) Move.Home else Move.OpenApp(first.line!!.app.ifEmpty { app })), null)) + steps
    }

    /** Where a step must lead is noted only where no next step checks it anyway. */
    private fun linked(steps: List<Linked>): List<RouteStep> = steps.mapIndexed { i, s ->
        val next = steps.getOrNull(i + 1)
        if (next == null || Detours.fromAnywhere(next.step.move)) s.step.copy(then = s.line?.trace?.after?.let(::mark)) else s.step
    }

    private fun opensApp(line: LogLine): Boolean {
        val t = line.trace ?: return false
        return line.move is Move.Tap && isLauncher(t.before.app) && t.after != null && t.after.app != t.before.app && !t.selector?.text.isNullOrBlank()
    }

    private fun isLauncher(app: String) = launcher.containsMatchIn(app)

    private fun field(line: LogLine): String = line.trace?.selector?.let { "${it.text} ${it.near} ${it.viewId}" } ?: (line.move as? Move.Type)?.target.orEmpty()

    private fun isQuestion(): Boolean {
        val lines = task.log.filter { it.worked }
        if (lines.any { it.risk > Risk.Look || it.move is Move.HandOver || (it.move as? Move.OpenPage)?.values?.isNotEmpty() == true }) return false
        val asks = if (task.lang == Lang.Zh) askZh else askEn
        return lines.any { it.move == Move.ReadList } || asks.containsMatchIn(task.said) || ending.text.any { it.isDigit() } || ending.text.length > 40
    }

    private companion object {
        /** "调到最大" is about a value there, not about a row. */
        val settings = Regex("settings|preferences", RegexOption.IGNORE_CASE)
        val launcher = Regex("launcher|springboard|miui\\.home|trebuchet", RegexOption.IGNORE_CASE)
        val askZh = Regex("[？?]|吗|呢$|多少|几(?:点|个|条|号|天|次|度)|什么|哪|谁|怎么|是否|有没有|是不是|看看|看一下|查|读|念|告诉我|总结")
        val wantsAnswer = Regex("告诉我|跟我说|念给我|读给我|[？?]|\\b(?:tell me|let me know)\\b", RegexOption.IGNORE_CASE)
        val askEn = Regex("\\?|^(?:what|when|where|who|which|how|is|are|do|does|did|has|have)\\b|\\b(?:tell me|check|read|look up|find out|summari[sz]e)\\b", RegexOption.IGNORE_CASE)
    }
}
