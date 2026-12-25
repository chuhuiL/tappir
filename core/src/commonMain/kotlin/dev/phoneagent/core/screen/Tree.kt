package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.WindowKind

internal class Node(val raw: RawNode, val order: Int) {
    var parent: Node? = null
    val kids = mutableListOf<Node>()

    /** The part of it that is on the display. */
    var box: Box = raw.box

    /** A person can see it. */
    var shown = false

    /** Its place when the tree is read from top to bottom, and the place of the last node in it. */
    var first = 0
    var last = 0

    // A box holds only so many letters. A long text in a tiny one is there for us and not for people.
    val text = if (raw.secret || raw.editable || raw.kind == NodeKind.Web) "" else clean(raw.text).take((raw.box.area / LETTER).coerceIn(0.0, 1e6).toInt())

    // Nobody sees these two on the display, so they get room for a name and not for a story.
    val description = short(raw.description, 120)
    val state = short(raw.state, 40)

    val speaks get() = text.isNotEmpty() || description.isNotEmpty() || state.isNotEmpty() || raw.editable
    val touchable get() = raw.tappable || raw.holdable || raw.editable || raw.kind == NodeKind.Slider
    val isSwitch get() = raw.kind == NodeKind.Toggle || raw.kind == NodeKind.Radio || raw.checked != null && raw.kind != NodeKind.Tab

    fun ancestors(): Sequence<Node> = generateSequence(parent) { it.parent }

    fun isInside(other: Node) = first > other.first && last <= other.last

    /** The smallest thing that holds both, or null when nothing does. */
    fun shared(other: Node): Node? = ancestors().firstOrNull { it === other || other.isInside(it) }
}

/** About 5 by 9 pixels on a common phone, less than any readable letter takes. */
private const val LETTER = 2e-5

internal val Box.area get() = width * height

internal fun Box.overlaps(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom

internal fun Box.covers(o: Box) = left <= o.left + EDGE && top <= o.top + EDGE && right >= o.right - EDGE && bottom >= o.bottom - EDGE

internal fun Box.cut(o: Box) = Box(maxOf(left, o.left), maxOf(top, o.top), minOf(right, o.right), minOf(bottom, o.bottom))

private const val EDGE = 0.002

/** About 4 pixels across or 9 down on a common phone. Nobody can read a text of that size. */
private const val TINY = 0.004
internal val DISPLAY = Box(0.0, 0.0, 1.0, 1.0)

internal fun link(nodes: List<RawNode>): List<Node> {
    val all = nodes.mapIndexed { i, n -> Node(n, i) }
    val byRef = all.associateBy { it.raw.ref }
    // Some phones report a flat list. There, whatever lies in a row belongs to it.
    val rows = if (nodes.any { it.parent >= 0 }) emptyList() else all.filter { it.raw.kind == NodeKind.Item && it.raw.tappable && it.raw.box.area < 0.5 }
    for (n in all) {
        val p = byRef[n.raw.parent] ?: rows.filter { it !== n && it.raw.box.area > n.raw.box.area && it.raw.box.covers(n.raw.box) }.minByOrNull { it.raw.box.area } ?: continue
        if (p === n || p.raw.window != n.raw.window || p.ancestors().any { it === n }) continue
        n.parent = p
        p.kids += n
    }
    // Without recursion: a page decides how deep its tree is.
    var place = 0
    val open = ArrayDeque<Node>()
    for (root in all) if (root.parent == null) {
        open += root
        while (open.isNotEmpty()) {
            val n = open.removeLast()
            n.first = ++place
            n.last = place
            open += n.kids
        }
    }
    for (n in all.sortedByDescending { it.first }) n.parent?.let { it.last = maxOf(it.last, n.last) }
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
            n.box = n.ancestors().filter { it.raw.scrollable }.fold(n.raw.box.cut(DISPLAY)) { box, list -> box.cut(list.raw.box) }
        }
        val visible = all.filter { it.raw.visible && it.box.width >= TINY && it.box.height >= TINY }

        // Android reports the window in front first.
        val popUps = raw.windows.filter { w ->
            w.kind == WindowKind.Dialog && visible.any { it.raw.window == w.id && (it.speaks || it.touchable || it.box.area > 0.02) }
        }
        fun canBeUsed(w: RawWindow) = visible.any { it.raw.window == w.id && it.touchable }
        fun isTip(w: RawWindow) = !canBeUsed(w) && visible.any { it.raw.window == w.id && it.text.isNotEmpty() }
        // Words with nothing to tap lie on a page that can still be used. Without such a page they are a sign like "正在加载".
        val usablePage = raw.windows.any { it.kind == WindowKind.App && canBeUsed(it) }
        val tips = if (popUps.all(::isTip) && usablePage) popUps.map { it.id } else emptyList()
        // Android hides everything in a window that asks for a permission, except its title.
        val closed = raw.windows.firstOrNull { it.kind == WindowKind.Dialog && clean(it.title).isNotEmpty() }.takeIf { popUps.isEmpty() && !usablePage }
        val front = popUps.firstOrNull(::canBeUsed) ?: popUps.firstOrNull().takeIf { tips.isEmpty() } ?: closed
        dialog = front?.let { short(it.title, 60).takeIf(::isForPeople) ?: "" }
        fun shade() = tallSystemWindow(visible.filter { kind(it) == WindowKind.System })
        val inFront = raw.windows.filter { it.app == raw.app }.map { it.kind }
        val page = when {
            front != null -> visible.filter { it.raw.window == front.id }
            // The app behind the open shade is still in the tree.
            WindowKind.System in inFront && WindowKind.App !in inFront && shade().isNotEmpty() -> shade()
            else -> frontPage(raw, visible.filter { kind(it) == WindowKind.App }).ifEmpty { shade() } + visible.filter { it.raw.window in tips }
        }

        val keyboard = keyboardTop(visible.filter { kind(it) == WindowKind.Keyboard })
        for (n in page) n.box = n.box.copy(bottom = minOf(n.box.bottom, keyboard))
        val free = page.filter { it.box.height >= TINY }

        val withText = free.filter { it.text.isNotEmpty() }.flatMapTo(mutableSetOf()) { it.ancestors() }
        val lastTappable = free.lastOrNull { it.raw.tappable }?.order ?: -1
        // A picture over the whole page with nothing to tap on it is a watermark; the page shines through.
        val painters = free.filter {
            if (it.raw.kind == NodeKind.Image) it.box.area < 0.8 || it.raw.tappable || lastTappable > it.order
            else it.text.isNotEmpty() || it.raw.tappable && it in withText
        }
        val buried = buriedLayers(free)
        nodes = free.filterNot { n -> n in buried || painters.any { it.hides(n) } }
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

    /** True when this painter is drawn over [n]. The tree says nothing about paint, so only clear cases count. */
    private fun Node.hides(n: Node): Boolean {
        if (order <= n.order || raw.window != n.raw.window || !box.covers(n.box) || n.isInside(this) || isInside(n)) return false
        // Texts side by side in one row often have boxes that overlap.
        return raw.kind == NodeKind.Image || (shared(n)?.box?.height ?: 1.0) >= 0.25
    }

    /**
     * Some apps open a page on top of the old one and leave both in the tree. When the texts of two layers of the
     * same size run into each other, only the upper one can be read.
     */
    private fun buriedLayers(page: List<Node>): Set<Node> {
        val stacks = page.filter { it.parent != null && it.box.area > 0.5 }.groupBy { it.parent }.values.filter { it.size > 1 }
        val texts = stacks.flatten().associateWith { mutableListOf<Node>() }
        if (texts.isNotEmpty()) for (t in page) if (t.text.isNotEmpty()) for (a in t.ancestors()) texts[a]?.add(t)
        val buried = mutableSetOf<Node>()
        for (stack in stacks) {
            val layers = stack.filter { texts.getValue(it).isNotEmpty() }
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
