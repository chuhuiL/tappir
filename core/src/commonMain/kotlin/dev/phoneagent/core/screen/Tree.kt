package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.WindowKind

internal class Node(val raw: RawNode, val order: Int) {
    var parent: Node? = null
    val kids = mutableListOf<Node>()

    /** The part of it that is on the display. */
    var box: Box = raw.box

    /** A person can see it. */
    var shown = false

    val text = if (raw.secret || raw.editable) "" else clean(raw.text)

    // Nobody sees these two on the display, so they get room for a name and not for a story.
    val description = short(raw.description, 120)
    val state = short(raw.state, 40)

    val speaks get() = text.isNotEmpty() || description.isNotEmpty() || state.isNotEmpty() || raw.editable
    val touchable get() = raw.tappable || raw.holdable || raw.editable || raw.kind == NodeKind.Slider
    val isSwitch get() = raw.kind == NodeKind.Toggle || raw.kind == NodeKind.Radio || raw.checked != null && raw.kind != NodeKind.Tab

    fun ancestors(): Sequence<Node> = generateSequence(parent) { it.parent }

    fun isInside(other: Node) = ancestors().any { it === other }

    /** The smallest thing that holds both, or null when nothing does. */
    fun shared(other: Node): Node? = ancestors().firstOrNull { it === other || other.isInside(it) }
}

internal val Box.area get() = width * height

internal fun Box.overlaps(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom

internal fun Box.covers(o: Box) = left <= o.left + EDGE && top <= o.top + EDGE && right >= o.right - EDGE && bottom >= o.bottom - EDGE

internal fun Box.cut(o: Box) = Box(maxOf(left, o.left), maxOf(top, o.top), minOf(right, o.right), minOf(bottom, o.bottom))

private const val EDGE = 0.002

/** About 4 pixels across or 9 down on a common phone. Nobody can read a text of that size. */
private const val TINY = 0.004
private val DISPLAY = Box(0.0, 0.0, 1.0, 1.0)

internal fun link(nodes: List<RawNode>): List<Node> {
    val all = nodes.mapIndexed { i, n -> Node(n, i) }
    val byRef = all.associateBy { it.raw.ref }
    // Some phones report a flat list. There, whatever lies in a row belongs to it.
    val rows = if (nodes.any { it.parent >= 0 }) emptyList() else all.filter { it.raw.kind == NodeKind.Item && it.raw.tappable && it.raw.box.area < 0.5 }
    for (n in all) {
        val p = byRef[n.raw.parent] ?: rows.filter { it !== n && it.raw.box.area > n.raw.box.area && it.raw.box.covers(n.raw.box) }.minByOrNull { it.raw.box.area } ?: continue
        if (p === n || p.raw.window != n.raw.window || p.isInside(n)) continue
        n.parent = p
        p.kids += n
    }
    return all
}

/** What a person can see of the page, or of the dialog in front of it. */
internal class Tree(raw: RawScreen) {
    val dialog: String?
    val nodes: List<Node>
    val moreBelow: Boolean

    init {
        val kinds = raw.windows.associate { it.id to it.kind }
        val all = link(raw.nodes)
        fun kind(n: Node) = kinds[n.raw.window] ?: WindowKind.App

        for (n in all) {
            n.box = n.ancestors().filter { it.raw.scrollable && it.raw.box.area > 0 }.fold(n.raw.box.cut(DISPLAY)) { box, list -> box.cut(list.raw.box) }
        }
        val visible = all.filter { it.raw.visible && it.box.width >= TINY && it.box.height >= TINY }

        // Android reports the window in front first.
        val front = raw.windows.firstOrNull { w ->
            w.kind == WindowKind.Dialog && visible.any { it.raw.window == w.id && (it.speaks || it.touchable || it.box.area > 0.02) }
        }
        dialog = front?.let { clean(it.title).takeIf(::isForPeople) ?: "" }
        val page = when {
            front != null -> visible.filter { it.raw.window == front.id }
            else -> frontPage(raw, visible.filter { kind(it) == WindowKind.App }).ifEmpty { tallSystemWindow(visible.filter { kind(it) == WindowKind.System }) }
        }

        val keyboard = keyboardTop(visible.filter { kind(it) == WindowKind.Keyboard })
        for (n in page) n.box = n.box.copy(bottom = minOf(n.box.bottom, keyboard))
        val free = page.filter { it.box.height >= TINY }

        val painters = free.filter { it.raw.kind == NodeKind.Image || it.text.isNotEmpty() || it.raw.tappable }
        val buried = buriedLayers(free)
        nodes = free.filterNot { n -> n in buried || painters.any { it.hides(n, free) } }
        for (n in nodes) n.shown = true

        val window = page.firstOrNull()?.raw?.window
        val content = all.filter { it.raw.window == window && it.raw.box.height > 0 && (it.speaks || it.touchable) }
        moreBelow = free.size < page.size || content.any { it.raw.box.top >= 1 - EDGE } || page.any { list -> goesOn(list, content) }
    }

    /** A see-through page such as a share sheet leaves the page behind it in the tree. Both halves of a split display stay. */
    private fun frontPage(raw: RawScreen, nodes: List<Node>): List<Node> {
        val own = raw.windows.filter { it.kind == WindowKind.App && it.app == raw.app }.map { it.id }
        val full = own.indexOfFirst { id -> nodes.any { it.raw.window == id && it.box.area > 0.9 } }
        return if (full < 0) nodes else nodes.filter { it.raw.window in own.take(full + 1) }
    }

    /** The open notification shade is a page of its own. A status bar is not. */
    private fun tallSystemWindow(nodes: List<Node>) =
        nodes.groupBy { it.raw.window }.values.firstOrNull { w -> w.any { it.box.height > 0.5 } && w.any { it.speaks } } ?: emptyList()

    /** The window of a keyboard often spans the whole display, so its keys are measured. A floating one covers little. */
    private fun keyboardTop(nodes: List<Node>): Double {
        val keys = nodes.filter { it.raw.tappable && it.box.area < 0.2 }
        val docked = keys.isNotEmpty() && keys.maxOf { it.box.bottom } > 0.85 && keys.maxOf { it.box.right } - keys.minOf { it.box.left } > 0.6
        return if (docked) keys.minOf { it.box.top } else 1.0
    }

    /** True when this node is drawn over [n]. The tree says nothing about paint, so only clear cases count. */
    private fun Node.hides(n: Node, page: List<Node>): Boolean {
        if (order <= n.order || !box.covers(n.box) || n.isInside(this) || isInside(n)) return false
        // A picture over the whole page with nothing to tap on it is a watermark; the page shines through.
        if (raw.kind == NodeKind.Image) return box.area < 0.8 || raw.tappable || page.any { it.order > order && it.raw.tappable }
        // Texts side by side in one row often have boxes that overlap.
        if ((shared(n)?.box?.height ?: 1.0) < 0.25) return false
        return text.isNotEmpty() || raw.tappable && page.any { it.text.isNotEmpty() && it.isInside(this) }
    }

    /**
     * Some apps open a page on top of the old one and leave both in the tree. When the texts of two layers of the
     * same size run into each other, only the upper one can be read.
     */
    private fun buriedLayers(page: List<Node>): Set<Node> {
        val texts = mutableMapOf<Node, MutableList<Node>>()
        for (t in page) if (t.text.isNotEmpty()) for (a in t.ancestors()) if (a.box.area > 0.5) texts.getOrPut(a) { mutableListOf() } += t
        val buried = mutableSetOf<Node>()
        for (layers in texts.keys.filter { it.parent != null }.groupBy { it.parent }.values) {
            // The last ones are on top. More than a few would be no page but an attempt to keep us busy.
            val upper = layers.sortedBy { it.order }.takeLast(5).filter { texts.getValue(it).size >= 3 }
            buried += layers.filter { low ->
                val below = texts.getValue(low)
                upper.any { high ->
                    high.order > low.order && high.box.covers(low.box) &&
                        below.count { b -> texts.getValue(high).any { it.box.overlaps(b.box) } } >= below.size * 0.4
                }
            }
        }
        return if (buried.isEmpty()) buried else page.filter { n -> n in buried || n.ancestors().any { it in buried } }.toSet()
    }

    private fun goesOn(list: Node, content: List<Node>): Boolean {
        if (!list.raw.scrollable || list.box.height < 0.2 || list.box.bottom < 0.6) return false
        return content.any {
            it.isInside(list) && (it.kids.isEmpty() || it.raw.box.height < 0.5) && it.raw.box.bottom >= list.box.bottom - 0.02 && it.raw.box.left < list.box.right && it.raw.box.right > list.box.left
        }
    }
}
