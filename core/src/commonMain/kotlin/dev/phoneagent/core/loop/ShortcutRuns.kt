package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.shortcut.Blanks
import dev.phoneagent.core.shortcut.Piece
import dev.phoneagent.core.shortcut.mapTemplates
import dev.phoneagent.core.shortcut.pieces
import dev.phoneagent.core.shortcut.plainText
import dev.phoneagent.core.shortcut.rebuild
import dev.phoneagent.core.shortcut.templates

/** Small pure helpers for running a saved shortcut. */
internal object ShortcutRuns {
    /** A sentence or goal for people and the model: a blank that can't be read as asked stays visible. */
    fun fill(text: String, values: Map<String, String>): String = Blanks.fill(text, values) ?: text

    /**
     * The new [route] with the blanks of the saved shortcut [old]. When the maker named the blanks itself, they are
     * matched by their values. Null when a value of this run is still in there: "text {who}" would from now on
     * always write to the same person.
     */
    fun withBlanksOf(route: Route, made: Shortcut, old: Shortcut, values: Map<String, String>): Route? {
        val names = made.blanks.mapNotNull { b ->
            values.entries.firstOrNull { b.usual.isNotBlank() && it.value.trim() == b.usual.trim() }?.let { b.name to it.key }
        }.toMap()
        fun renamed(template: String) = rebuild(pieces(template).map { if (it is Piece.Hole) it.copy(name = names[it.name] ?: it.name) else it })
        return route.copy(steps = route.steps.map { it.mapTemplates(::renamed) }).takeIf { keepsBlanks(it, old, values) }
    }

    fun keepsBlanks(route: Route, shortcut: Shortcut, values: Map<String, String>): Boolean {
        val texts = route.steps.flatMap { it.templates() }.filter { it.isNotEmpty() }
        val names = shortcut.blanks.map { it.name }.toSet()
        return texts.all { names.containsAll(Blanks.names(it)) } && values.values.filter { it.isNotBlank() }.none { v ->
            texts.map(::plainText).any { t -> if (v.length < 2) t == v else v in t }
        }
    }

    /** The maker ends a route with [Move.ReadList] where the rest depends on what the page says that day. */
    fun leavesTheRest(route: Route, atStep: Int): Boolean = route.steps.getOrNull(atStep)?.move == Move.ReadList

    /** After this many walks that got lost and were not repaired, the route is only in the way. */
    const val MOST_MISSES = 3
}
