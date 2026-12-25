package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Shortcut

/** Small pure helpers for running a saved shortcut. */
internal object ShortcutRuns {
    private val BLANK = Regex("""\{([^{}]+)\}""")

    /** Fills all blanks in one pass, so that a value containing braces stays text. */
    fun fill(text: String, values: Map<String, String>): String = BLANK.replace(text) { values[it.groupValues[1]] ?: it.value }

    /**
     * A route may replace the saved one only when its blanks are still blanks. Otherwise "text {who}" would
     * from now on always write to the person of this run.
     */
    fun keepsBlanks(route: Route, shortcut: Shortcut, values: Map<String, String>): Boolean {
        val texts = route.steps.flatMap { textsOf(it.move) + textsOf(it.selector) }.filter { it.isNotEmpty() }
        val names = shortcut.blanks.map { it.name }.toSet()
        val used = texts.flatMap { t -> BLANK.findAll(t).map { it.groupValues[1] } }
        return used.all { it in names } && values.values.filter { it.isNotBlank() }.none { v ->
            texts.any { t -> if (v.length < 2) t == v else v in t }
        }
    }

    private fun textsOf(s: Selector?) = if (s == null) emptyList() else listOf(s.text, s.near)

    private fun textsOf(move: Move): List<String> = when (move) {
        is Move.Type -> listOf(move.text, move.target)
        is Move.OpenPage -> move.values.values.toList()
        else -> listOf(move.target)
    }
}
