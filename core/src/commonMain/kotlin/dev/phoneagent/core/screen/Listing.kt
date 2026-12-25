package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Role

/** Turns the nodes of one look into the lines a person would read out. Not yet shortened or numbered. */
internal class Listing(raw: RawScreen) {
    private val tree = Tree(raw)
    private val controls: Set<Node> = findControls()

    /** Texts that became the name of a switch or field and need no line of their own. */
    private val used = mutableSetOf<Node>()

    val dialogOpen get() = tree.dialog != null
    val moreBelow get() = tree.moreBelow

    /** Number 1 marks what can be used, 0 the rest. */
    val elements: List<Element> = withDialogLine(inReadingOrder(withoutEchoes(controls.mapNotNull(::control) + texts())))

    private fun findControls(): Set<Node> {
        val direct = tree.nodes.filter { it.touchable && !it.isPage }.toSet()
        val found = direct.toMutableSet()
        for (n in tree.nodes) {
            if (n in direct || n.isPage) continue
            val kind = n.raw.kind
            val button = n.isSwitch || kind == NodeKind.Button || kind == NodeKind.Tab || kind == NodeKind.Input
            val wheel = n.raw.scrollable && n.speaks && n.kids.isEmpty()
            val row = n.ancestors().firstOrNull { it in direct }
            // A switch that can't be tapped itself is worked by its row. Two in one row are two switches.
            if (row == null && (button || wheel) || row != null && n.isSwitch && inside(row, direct).count { it.isSwitch } > 1) found += n
        }
        // A wrapper that says nothing and only holds other controls is no control.
        return found.filterNot { c ->
            !c.speaks && inside(c, found).none { it.shown && it.speaks } && found.any { it !== c && it.isInside(c) }
        }.toSet()
    }

    /** Lists, web pages and roots that react to a tap. Their content is listed, they are not. */
    private val Node.isPage: Boolean
        get() = !raw.editable &&
            (raw.kind == NodeKind.List || raw.kind == NodeKind.Web || kids.isNotEmpty() && (box.area > 0.5 || raw.scrollable))

    /** Everything in [c] that is not in another control. */
    private fun inside(c: Node, controls: Set<Node> = this.controls): List<Node> =
        c.kids.filter { it !in controls }.flatMap { listOf(it) + inside(it, controls) }

    /** What a row says. Visible text wins over descriptions, because nobody sees a description. */
    private fun words(c: Node): List<String> {
        val inner = inside(c).filter { it.shown && it !in used && !(it.isSwitch && (it.text.isEmpty() || isState(it.text))) }
        val texts = inner.filter { it.text.isNotEmpty() }
        // An unread badge often comes before the name.
        val badge = texts.size > 1 && BADGE.matches(texts[0].text) && texts[0].box.height < texts[1].box.height
        val seen = (if (badge) texts.drop(1) + texts[0] else texts).map { it.text }.filterNot(::isMark)
        val own = c.text
        val all = when {
            own.isEmpty() -> seen
            // iPhone rows repeat their texts in one long label. The first one is the name.
            seen.isNotEmpty() && seen.all { it in own } ->
                if (seen.sumOf { it.length } > own.length * 0.6 || !own.startsWith(seen[0])) seen else listOf(seen[0], own.removePrefix(seen[0]).trim(' ', ',', '，', '、'))
            else -> listOf(own) + seen
        }
        val spoken = all.ifEmpty { listOf(c.description) + inner.map { it.description } }
        val state = c.state.takeUnless { c.isSwitch || c.raw.kind == NodeKind.Slider || isState(it) || spoken.any { s -> it in s } }
        return (spoken + listOfNotNull(state)).filter { it.isNotEmpty() }.distinct()
    }

    private fun control(c: Node): Element? {
        val raw = c.raw
        val switch = if (c.isSwitch) c else inside(c).filter { it.shown && it.isSwitch }.singleOrNull()
        val words = if (raw.editable) emptyList() else words(c).ifEmpty { if (switch == null && raw.kind != NodeKind.Slider) textsOver(c) else emptyList() }
        val role = role(c, switch, words)
        val row = c.ancestors().firstOrNull { it in controls }
        val text = when (role) {
            Role.Input -> c.description.ifEmpty { nameInside(c) }.ifEmpty { labelOf(c) }.ifEmpty { clean(raw.hint) }.ifEmpty { words.joinToString(SEP) }
            Role.Toggle, Role.Radio, Role.Slider -> words.filterNot(::isState).joinToString(SEP)
                .ifEmpty { row?.let { words(it).firstOrNull() } ?: labelOf(c) }
            else -> words.joinToString(SEP)
        }
        // Without a name, a sheet over the page or the edge of a cut-off row is of no use to anyone.
        if (text.isEmpty() && role != Role.Input && (c.box.area > 0.5 || c.box.height < 0.012 || !raw.enabled)) return null

        val typed = if (raw.secret) "" else clean(raw.text, keepLines = true)
        val scrolls = raw.scrollable && c.kids.isEmpty()
        val tap = raw.enabled && (raw.tappable || raw.editable || !raw.holdable && !scrolls && role != Role.Slider)
        return Element(
            number = if (raw.enabled) 1 else 0,
            ref = raw.ref,
            role = role,
            text = text,
            hint = if (role == Role.Input) clean(raw.hint) else "",
            content = when (role) {
                Role.Input -> if (fold(typed) == fold(raw.hint)) "" else typed
                Role.Slider -> c.state
                else -> ""
            },
            on = if (role == Role.Toggle || role == Role.Radio) switch?.isOn else null,
            selected = role != Role.Radio && raw.selected || role == Role.Tab && raw.checked == true,
            focused = role == Role.Input && raw.focused,
            secret = raw.secret,
            viewId = raw.viewId,
            box = c.box,
            canTap = tap,
            canHold = raw.enabled && raw.holdable,
            canType = raw.enabled && raw.editable,
            canScroll = raw.enabled && scrolls,
        )
    }

    private val Node.isOn: Boolean?
        get() = raw.checked ?: onOff(state) ?: onOff(text) ?: if (raw.kind == NodeKind.Radio) raw.selected else null

    private fun role(c: Node, switch: Node?, words: List<String>): Role {
        val kind = c.raw.kind
        return when {
            c.raw.editable || kind == NodeKind.Input && !c.raw.tappable -> Role.Input
            kind == NodeKind.Tab || kind != NodeKind.Radio && isOneOfTabs(c) -> Role.Tab
            kind == NodeKind.Slider -> Role.Slider
            switch != null -> if (switch.raw.kind == NodeKind.Radio) Role.Radio else Role.Toggle
            kind == NodeKind.Image -> Role.Icon
            // Compose reports a button as a plain box with an empty button in it.
            kind == NodeKind.Button || kind == NodeKind.Item && c.kids.any { it.raw.kind == NodeKind.Button && !it.raw.tappable && !it.speaks } -> Role.Button
            kind == NodeKind.Item -> Role.Item
            words.isEmpty() -> Role.Icon
            // Rows, messages and links in a text rather than buttons.
            words.size > 1 || c.box.width > 0.6 || words[0].length > 20 || !c.raw.tappable -> Role.Item
            else -> Role.Button
        }
    }

    /** Many bottom bars don't say that they are tabs: one selected among equals in a line across the display. */
    private fun isOneOfTabs(c: Node): Boolean {
        val line = c.parent?.kids?.filter { it.shown && it.touchable && abs(it.box.top - c.box.top) < 0.01 } ?: return false
        return line.size in 2..7 && line.count { it.raw.selected } == 1 && line.none { it.isSwitch || it.raw.editable } && line.sumOf { it.box.width } > 0.6
    }

    /** Compose puts the name of a field into the field. */
    private fun nameInside(c: Node): String =
        if (!c.raw.editable) "" else inside(c).firstOrNull { it.shown && it.text.length in 1..30 && fold(it.text) != fold(c.raw.text) }?.text ?: ""

    /** The name next to a field, switch or slider that has none of its own. */
    private fun labelOf(c: Node): String {
        val row = c.ancestors().firstOrNull { it in controls }
        fun sameLine(t: Node) = minOf(t.box.bottom, c.box.bottom) - maxOf(t.box.top, c.box.top) > 0.3 * minOf(t.box.height, c.box.height)
        val texts = tree.nodes.filter { t ->
            t.text.length in 1..(if (c.isSwitch) 80 else 30) && t !in controls && !t.isSwitch && t.raw.kind != NodeKind.Title && t !in used && !c.isInside(t) &&
                (sameLine(t) || t.box.bottom <= c.box.top + 0.01 && c.box.top - t.box.bottom < 0.04) && t.ancestors().firstOrNull { it in controls } === row
        }
        fun underneath(t: Node) = t.box.left < c.box.right && t.box.right > c.box.left
        // Either next to each other in the tree, or the only text and the only thing to use in their part of the page.
        fun together(t: Node) = t.shared(c)?.let { box ->
            box.box.height < 0.25 && ((box === c.parent || box === c.parent?.parent) && underneath(t) || controls.none { it !== c && it.isInside(box) })
        } ?: false
        val onLine = controls.filter { it !== c && it !== row && it.box.left < c.box.left && sameLine(it) }
        fun nothingBetween(t: Node) = onLine.none { it.box.left > t.box.left }

        val left = texts.filter { sameLine(it) && it.box.left < c.box.left && nothingBetween(it) }
            .sortedWith(compareBy({ -(it.box.left * 20).toInt() }, { it.box.top })).firstOrNull()
        val right = if (!c.isSwitch) null else texts.filter { sameLine(it) && it.box.left >= c.box.right - 0.01 }.minByOrNull { it.box.left }
        val above = texts.filter { it.box.bottom <= c.box.top + 0.01 && together(it) }
            .maxByOrNull { it.box.bottom }
        val label = left ?: right ?: above ?: return ""
        if (row == null) used += label
        return label.text
    }

    /** Some apps lay an empty button over the texts of a row instead of around them. */
    private fun textsOver(c: Node): List<String> {
        if (c.box.area > 0.3) return emptyList()
        val texts = tree.nodes.filter { t ->
            t.text.isNotEmpty() && t !in used && t !in controls && c.box.covers(t.box) && t.ancestors().none { it in controls }
        }
        used += texts
        return texts.map { it.text }.distinct()
    }

    private fun texts(): List<Element> = tree.nodes.mapNotNull { n ->
        val kind = n.raw.kind
        val group = kind == NodeKind.Item && !n.isPage
        if (n in controls || n in used || n.ancestors().any { it in controls || it.raw.kind == NodeKind.Item && !it.isPage }) return@mapNotNull null
        val words = when {
            group -> words(n)
            n.text.isNotEmpty() -> listOf(n.text).filterNot(::isMark)
            kind == NodeKind.List || kind == NodeKind.Web || inside(n).any { it.shown && it.text.isNotEmpty() } -> emptyList()
            else -> listOf(n.description, n.state).filter { it.isNotEmpty() }
        }
        val role = when (kind) {
            NodeKind.Title -> Role.Title
            NodeKind.Image -> Role.Icon
            else -> Role.Text
        }
        if (words.isEmpty()) null
        else Element(0, n.raw.ref, role, words.joinToString(SEP), viewId = n.raw.viewId, box = n.box, selected = n.raw.selected)
    }

    /** The same words reported twice at the same place, by a row and by the text in it. */
    private fun withoutEchoes(all: List<Element>): List<Element> {
        val said = all.map { fold(it.text) }
        return all.filterIndexed { i, e ->
            e.number > 0 || e.text.isEmpty() || all.withIndex().none { (j, o) ->
                j != i && o.box.overlaps(e.box) && if (o.number > 0) o.box.covers(e.box) && said[i] in said[j] else j < i && said[i] == said[j]
            }
        }
    }

    private fun withDialogLine(list: List<Element>): List<Element> {
        val name = tree.dialog ?: return list
        val title = list.firstOrNull { it.role == Role.Title } ?: list.firstOrNull { it.role == Role.Text && it.number == 0 }
        if (title != null) return listOf(title.copy(role = Role.Dialog)) + (list - title)
        val first = tree.nodes.firstOrNull()
        if (first == null && name.isEmpty()) return list
        return listOf(Element(0, first?.raw?.ref ?: NO_NODE, Role.Dialog, name, box = first?.box ?: DISPLAY)) + list
    }

    private companion object {
        val BADGE = Regex("""\d{1,3}\+?""")

        /** A bullet, or the comma between two links. It costs a line and says nothing. */
        fun isMark(s: String) = s.length < 4 && s.all { it.category.code.startsWith("P") || it in "●○◦▪|" }
    }
}

/** For the title of a window that has no nodes. */
internal const val NO_NODE = -1

internal fun abs(d: Double) = if (d < 0) -d else d

/** From top to bottom, and from left to right within a line. */
internal fun inReadingOrder(all: List<Element>): List<Element> {
    fun middle(b: Box, of: Box) = b.center.y in of.top..of.bottom
    val lines = mutableListOf<MutableList<Element>>()
    for (e in all.sortedBy { it.box.top }) {
        val line = lines.lastOrNull()
        if (line != null && middle(line[0].box, e.box) && middle(e.box, line[0].box)) line += e else lines += mutableListOf(e)
    }
    return lines.flatMap { line -> line.sortedBy { it.box.left } }
}

/**
 * The [limit] elements that matter most, in their old order. What controls the page always stays. The rest is
 * kept from the top down, so that scrolling brings back what was dropped. Pictures without a name go first.
 */
internal fun mostUseful(all: List<Element>, limit: Int): List<Element> {
    if (all.size <= limit) return all
    fun rank(e: Element) = when {
        e.role in ALWAYS || e.selected || e.focused || e.role == Role.Button && e.box.top > 0.85 -> 0
        e.text.isEmpty() || e.role == Role.Icon && e.number == 0 -> 2
        else -> 1
    }
    return all.withIndex().sortedBy { rank(it.value) }.take(limit).sortedBy { it.index }.map { it.value }
}

private val ALWAYS = setOf(Role.Dialog, Role.Title, Role.Input, Role.Tab)
