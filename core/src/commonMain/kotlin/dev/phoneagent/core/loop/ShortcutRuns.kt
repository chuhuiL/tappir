package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Shortcut

/** Small pure helpers for running a saved shortcut. */
internal object ShortcutRuns {
    private val BLANK = Regex("""\{([^{}]+)\}""")

    /** Fills all blanks in one pass, so that a value containing braces stays text. */
    fun fill(text: String, values: Map<String, String>): String = BLANK.replace(text) { values[it.groupValues[1]] ?: it.value }

    /**
     * The new [route] with the blanks of the saved shortcut [old]. The maker names blanks by itself, so they are
     * matched by their values. Null when a value of this run is still in there: "text {who}" would from now on
     * always write to the same person.
     */
    fun withBlanksOf(route: Route, made: Shortcut, old: Shortcut, values: Map<String, String>): Route? {
        val names = made.blanks.mapNotNull { b -> values.entries.firstOrNull { it.value.trim() == b.usual.trim() && b.usual.isNotBlank() }?.let { b.name to "{${it.key}}" } }.toMap()
        val renamed = route.copy(steps = route.steps.map { it.map { text -> fill(text, names) } })
        return renamed.takeIf { keepsBlanks(it, old, values) }
    }

    fun keepsBlanks(route: Route, shortcut: Shortcut, values: Map<String, String>): Boolean {
        val texts = route.steps.flatMap { textsOf(it.move) + textsOf(it.selector) }.filter { it.isNotEmpty() }
        val names = shortcut.blanks.map { it.name }.toSet()
        val used = texts.flatMap { t -> BLANK.findAll(t).map { it.groupValues[1] } }
        return used.all { it in names } && values.values.filter { it.isNotBlank() }.none { v ->
            texts.any { t -> if (v.length < 2) t == v else v in t }
        }
    }

    private fun RouteStep.map(f: (String) -> String): RouteStep {
        fun of(m: PageMark) = m.copy(title = f(m.title), landmarks = m.landmarks.map(f))
        val move = when (val m = move) {
            is Move.Type -> m.copy(text = f(m.text), target = f(m.target))
            is Move.Tap -> m.copy(target = f(m.target))
            is Move.Hold -> m.copy(target = f(m.target))
            is Move.OpenPage -> m.copy(values = m.values.mapValues { f(it.value) })
            else -> m
        }
        return RouteStep(of(on), move, selector?.let { it.copy(text = f(it.text), near = f(it.near)) }, then?.let(::of))
    }

    private fun textsOf(s: Selector?) = if (s == null) emptyList() else listOf(s.text, s.near)

    private fun textsOf(move: Move): List<String> = when (move) {
        is Move.Type -> listOf(move.text, move.target)
        is Move.OpenPage -> move.values.values.toList()
        else -> listOf(move.target)
    }
}
