// Parts from OpenPhoneUse, app/src/main/java/com/phoneuse/service/NodeMatch.kt, revision c178889af0, MIT. Changed.
package dev.phoneagent.app.control

import android.view.accessibility.AccessibilityNodeInfo
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.RawNode

/** One node of one look, with what the driver needs to find and touch it later. */
internal class Seen(
    val raw: RawNode,
    val area: Area,
    val className: String = "",
    /** Among its siblings, the higher one is drawn later, so on top. 0: the app didn't say. */
    val order: Int = 0,
    /** Where this list can still go. Empty for things that don't scroll. */
    val goes: Set<Direction> = emptySet(),
    /** Says that something is still on its way. */
    val loading: Boolean = false,
    /** Null in tests only. */
    val info: AccessibilityNodeInfo? = null,
) {
    val takesTouch: Boolean get() = raw.visible && (raw.tappable || raw.holdable || raw.editable)
}

/** The nodes of one moment. [Seen.raw] refs are positions in [nodes]. */
internal class Tree(val nodes: List<Seen>) {
    val loading: Boolean get() = nodes.any { it.loading && it.raw.visible }

    private val touchables = nodes.filter { it.takesTouch }

    fun ancestors(n: Seen): Sequence<Seen> = generateSequence(nodes.getOrNull(n.raw.parent)) { nodes.getOrNull(it.raw.parent) }

    /**
     * Something else in the same window lies over [n] at this point and would get the touch: a button bar over a
     * list, the dark area beside a side panel. Apps that don't report a drawing order are given the benefit of the doubt.
     */
    fun coveredAt(n: Seen, x: Int, y: Int): Boolean {
        val line = listOf(n) + ancestors(n)
        return touchables.any { it.raw.window == n.raw.window && it.area.has(x, y) && drawnOver(it, line) }
    }

    private fun drawnOver(other: Seen, line: List<Seen>): Boolean {
        if (other in line) return false
        val otherLine = listOf(other) + ancestors(other)
        val meet = otherLine.firstOrNull { it in line } ?: return false
        val up = otherLine.getOrNull(otherLine.indexOf(meet) - 1) ?: return false
        // Inside the node itself: part of it, not on top of it.
        val down = line.getOrNull(line.indexOf(meet) - 1) ?: return false
        return up.order > 0 && down.order > 0 && up.order > down.order
    }

    /** Where a finger can reach [n], or null when other windows ([above]) or other views cover all of it. */
    fun freePoint(n: Seen, display: Area, above: List<Area>): Pair<Int, Int>? {
        val shown = n.area.cutTo(display)
        if (shown.isEmpty) return null
        return shown.points().firstOrNull { (x, y) -> above.none { it.has(x, y) } && !coveredAt(n, x, y) }
    }

    /**
     * The list to move: the closest one around [from], or the largest on the page. One that can still go that way
     * wins over one that is at its end. A row of cards that only moves sideways is no answer to "down".
     */
    fun list(way: Direction, from: Seen?): Seen? {
        val around = if (from == null) nodes.asSequence() else sequenceOf(from) + ancestors(from)
        val lists = around.filter { it.raw.scrollable && it.raw.visible && it.fits(way) }.toList()
        val best = lists.filter { way in it.goes }.ifEmpty { lists }
        return if (from == null) best.maxByOrNull { it.area.size } else best.firstOrNull()
    }

    private fun Seen.fits(way: Direction): Boolean {
        val upright = goes.any { it == Direction.Down || it == Direction.Up }
        val sideways = goes.any { it == Direction.Left || it == Direction.Right }
        return if (way == Direction.Down || way == Direction.Up) upright || !sideways else sideways || !upright
    }

    /**
     * The node that was [before] in an earlier look. [sameView] is true for the very same view of the app. Lists reuse
     * a view for another row, so its words must match too. Null when it is gone, changed, or when two nodes fit.
     */
    fun again(before: Seen, sameView: (Seen) -> Boolean): Seen? {
        val sameWords = nodes.filter { it.raw.visible && saysTheSame(before, it) }
        val found = sameWords.firstOrNull(sameView) ?: sameWords.singleOrNull { it.area.staysAt(before.area) } ?: return null
        return found.takeIf { it.area.staysAt(before.area) }
    }

    /** The same things in the same places, whatever their clocks say. */
    fun sameAs(o: Tree): Boolean =
        nodes.size == o.nodes.size && nodes.indices.all { nodes[it].area == o.nodes[it].area && saysTheSame(nodes[it], o.nodes[it]) }

    private fun saysTheSame(a: Seen, b: Seen): Boolean =
        a.className == b.className && a.raw.viewId == b.raw.viewId && a.raw.kind == b.raw.kind &&
            a.raw.checked == b.raw.checked && a.raw.secret == b.raw.secret &&
            sameText(a.raw.text, b.raw.text) && sameText(a.raw.description, b.raw.description)

    private fun sameText(a: String, b: String) = a == b || a.replace(TIME, "0:00") == b.replace(TIME, "0:00")

    private companion object {
        /** A running clock is still the same clock. */
        val TIME = Regex("""\d{1,2}([:：]\d{2}){1,2}""")
    }
}
