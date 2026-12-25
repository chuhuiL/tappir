package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.Selector

/** The simplest description that leads back to [element] and to nothing else on this screen. */
internal fun selectorFor(screen: Screen, element: Element): Selector {
    val plain = Selector(element.role, element.label, element.viewId)
    val row = rowAround(screen, element)
    val anchor = row ?: lineAbove(screen, element)
    // The name of a row stays, its last message doesn't. Only where the name is not enough, the whole row counts.
    val nears = listOfNotNull(anchor?.label, anchor?.text).distinct()
    // "删除" in a row says nothing without the row, not even when it is the only one today.
    val alone = if (row != null && fold(element.label) !in fold(row.text)) emptyList() else listOf(plain, plain.copy(text = element.text))
    val tries = alone + nears.map { plain.copy(near = it) } + nears.map { plain.copy(text = element.text, near = it) }
    val found = tries.firstOrNull { findOne(screen, it)?.ref == element.ref }
    if (found != null) return found.copy(at = element.box.center)

    val last = if (alone.isEmpty()) plain.copy(near = nears.lastOrNull() ?: "") else plain
    return last.copy(nth = fitting(screen, last).indexOfFirst { it.ref == element.ref }.coerceAtLeast(0), at = element.box.center)
}

internal fun findOne(screen: Screen, s: Selector): Element? {
    // Nothing but "some icon without a name": one hit proves nothing unless its surroundings fit too.
    if (s.text.isEmpty() && s.viewId.isEmpty() && s.near.isEmpty()) return null
    val close = fitting(screen, s)
    if (close.size <= 1) return close.firstOrNull()
    if (s.nth > 0) return close.getOrNull(s.nth)
    // The first of several has the same 0 as a selector that knows no position, so its place has to agree.
    val at = s.at ?: return null
    val byDistance = close.sortedBy { distance(it, at.x, at.y) }
    val first = byDistance.firstOrNull() ?: return null
    return first.takeIf { distance(it, at.x, at.y) < 0.03 && it === close[0] && distance(byDistance[1], at.x, at.y) > 0.03 }
}

private fun distance(e: Element, x: Double, y: Double) = maxOf(abs(e.box.center.x - x), abs(e.box.center.y - y))

/** What fits, and belongs to [Selector.near] if that is given. If "李强" is gone, the one "删除" that is left is somebody else's. */
private fun fitting(screen: Screen, s: Selector): List<Element> =
    candidates(screen, s).let { if (s.near.isEmpty()) it else closestTo(screen, s.near, it) }

/** Everything that fits by role, text and id, from the top. The first of these rules that finds anything decides. */
private fun candidates(screen: Screen, s: Selector): List<Element> {
    val kin = KIN.first { s.role in it }
    val all = inReadingOrder(screen.elements.filter { it.role in kin && (it.number > 0 || s.role in NOT_USABLE) })
    val text = fold(s.text)
    fun says(e: Element) = when {
        text.isEmpty() -> e.text.isEmpty()
        e.role == Role.Tab -> foldName(e.label) == foldName(s.text)
        else -> fold(e.text) == text || fold(e.label) == text || e.role == Role.Input && fold(e.hint) == text
    }
    val sameId = if (s.viewId.isEmpty()) emptyList() else all.filter { it.viewId == s.viewId }
    val rules = listOf(
        { sameId.filter(::says) },
        { if (text.isEmpty()) emptyList() else all.filter(::says) },
        // Never a button with the same id and other words: "删除" may stand where "保存" stood. A search field whose
        // hint takes turns is still the same field, but one that is called something else is not.
        { sameId.filter { text.isEmpty() || it.text.isEmpty() || s.role == Role.Input && fold(it.text) == fold(it.hint) } },
        { if (text.isEmpty() && s.viewId.isEmpty()) all.filter(::says) else emptyList() },
    )
    val found = rules.firstNotNullOfOrNull { rule -> rule().ifEmpty { null } } ?: return emptyList()
    return found.filter { it.role == s.role }.ifEmpty { found }
}

private val KIN = listOf(
    setOf(Role.Button, Role.Icon, Role.Item, Role.Tab), setOf(Role.Toggle, Role.Radio), setOf(Role.Input), setOf(Role.Slider),
    setOf(Role.Title, Role.Text, Role.Dialog),
)
private val NOT_USABLE = setOf(Role.Title, Role.Text, Role.Dialog)

/** The smallest thing with words that [e] sits in. */
private fun rowAround(screen: Screen, e: Element): Element? =
    screen.elements.filter { it.ref != e.ref && it.text.isNotEmpty() && fold(it.text) != fold(e.text) && it.box.covers(e.box) }.minByOrNull { it.box.area }

/** The closest heading or text beside or above [e]. */
private fun lineAbove(screen: Screen, e: Element): Element? =
    screen.elements.filter { it.role in LINES && it.ref != e.ref && it.text.isNotEmpty() && fold(it.text) != fold(e.text) && gap(it, e) != null }.minByOrNull { gap(it, e)!! }

private val LINES = setOf(Role.Title, Role.Text, Role.Dialog)

/** How far [e] is below [anchor]; 0 inside it or beside it, null when it doesn't belong to it. */
private fun gap(anchor: Element, e: Element): Double? = when {
    e.box.center in anchor.box -> 0.0
    // What a row holds is in it, never below it.
    anchor.role !in LINES || e.box.center.y < anchor.box.top -> null
    e.box.center.y <= anchor.box.bottom -> 0.0
    else -> e.box.center.y - anchor.box.bottom
}

/** Those of [fits] that stand closest to a line or row that says all of [near]. */
private fun closestTo(screen: Screen, near: String, fits: List<Element>): List<Element> {
    fun parts(s: String) = s.split(SEP).map(::fold)
    val wanted = parts(near)
    val anchors = screen.elements.filter { e -> parts(e.text).containsAll(wanted) }
    val gaps = fits.mapNotNull { e -> anchors.filter { it.ref != e.ref && !isCutOff(screen, it, e) }.mapNotNull { gap(it, e) }.minOrNull()?.let { e to it } }
    val best = gaps.minOfOrNull { it.second } ?: return emptyList()
    return gaps.filter { it.second <= best + 0.005 }.map { it.first }
}

/** Another heading stands between the two, or [e] has a text of its own beside it. */
private fun isCutOff(screen: Screen, anchor: Element, e: Element): Boolean {
    val gap = gap(anchor, e) ?: return true
    if (gap == 0.0) return false
    return screen.elements.any { o ->
        o.ref != anchor.ref && o.ref != e.ref && o.role in LINES && (anchor.role == Role.Text || o.role == Role.Title) && gap(o, e)?.let { it < gap && (o.role == Role.Title || it == 0.0) } ?: false
    }
}
