// Parts from OpenPhoneUse, app/src/main/java/com/phoneuse/service/NodeMatch.kt, revision c178889af0, MIT. Changed.
package dev.phoneagent.app.control

import android.view.accessibility.AccessibilityNodeInfo
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.NodeKind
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
     * The node that was [before] in an earlier look, [seconds] ago. [sameView] is true for the very same view of the
     * app. Lists reuse a view for another row, so its words must match too. Null when it is gone, changed or moved, or
     * when two nodes fit.
     */
    fun again(before: Seen, seconds: Int = 0, sameView: (Seen) -> Boolean): Seen? {
        val same: (String, String) -> Boolean = { a, b -> a == b || ticked(a, b, seconds) }
        val fits = nodes.filter { it.raw.visible && saysTheSame(before, it, same) }
        val found = fits.firstOrNull(sameView) ?: fits.singleOrNull { it.area.staysAt(before.area) } ?: return null
        return found.takeIf { it.area.staysAt(before.area) }
    }

    /**
     * Everything the row of [n] says, with its switches. A row often has no words of its own, and every row has the same
     * "delete" button: only the whole row tells which one it is. A list itself says nothing here, it may change. So may
     * what is typed into fields, by the agent's own last move. Something as high as a form is not a row.
     */
    fun row(n: Seen): List<String> {
        if (n.raw.scrollable) return emptyList()
        val line = listOf(n) + ancestors(n)
        val top = line.firstOrNull { part ->
            val list = nodes.getOrNull(part.raw.parent)
            list != null && (list.raw.scrollable || list.raw.kind == NodeKind.List) && part.area.height * 3 <= list.area.height
        } ?: n
        val inside = hashSetOf(top.raw.ref)
        // Parents come before their children, and a whole branch before the next one.
        val branch = nodes.drop(top.raw.ref + 1).takeWhile { it.raw.parent in inside && inside.add(it.raw.ref) }
        return (listOf(top) + branch).filter { !it.raw.editable }.map { "${it.raw.text}|${it.raw.description}|${it.raw.checked}" }
    }

    /** [before] is from tree [then]. */
    fun sameRow(before: Seen, then: Tree, now: Seen, seconds: Int = 0): Boolean {
        val a = then.row(before)
        val b = row(now)
        return a.size == b.size && a.indices.all { a[it] == b[it] || ticked(a[it], b[it], seconds) }
    }

    /** The same things in the same places. Numbers may differ, because clocks and counters never stand still. */
    fun sameAs(o: Tree): Boolean = nodes.size == o.nodes.size && nodes.indices.all { i ->
        nodes[i].raw.visible == o.nodes[i].raw.visible && nodes[i].area.almost(o.nodes[i].area) && saysTheSame(nodes[i], o.nodes[i]) { a, b -> a == b || a.replace(NUMBER, "0") == b.replace(NUMBER, "0") }
    }

    private fun saysTheSame(a: Seen, b: Seen, same: (String, String) -> Boolean): Boolean =
        a.className == b.className && a.raw.viewId == b.raw.viewId && a.raw.kind == b.raw.kind &&
            a.raw.checked == b.raw.checked && a.raw.secret == b.raw.secret &&
            same(a.raw.text, b.raw.text) && same(a.raw.description, b.raw.description)

    companion object {
        private val NUMBER = Regex("""\d+""")
        private val TIME = Regex("""(?:(\d{1,2})[:：])?(\d{1,2})[:：](\d{2})""")

        /** A running clock: the words are the same and the time differs by no more than has passed. An alarm at 9:00 is not the one at 8:30. */
        internal fun ticked(a: String, b: String, seconds: Int): Boolean {
            if (a.replace(TIME, "0:00") != b.replace(TIME, "0:00")) return false
            fun times(s: String) = TIME.findAll(s).map { m -> m.groupValues.drop(1).fold(0) { sum, part -> sum * 60 + (part.toIntOrNull() ?: 0) } }.toList()
            return times(a).zip(times(b)).all { (x, y) -> kotlin.math.abs(x - y) <= seconds + 1 }
        }
    }
}
