package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.Selector

/** The simplest description that leads back to [element] and to nothing else on this screen. */
internal fun selectorFor(screen: Screen, element: Element): Selector {
    val plain = Selector(element.role, element.label, element.viewId)
    val near = nearest(screen, element)
    val tries = listOf(plain, plain.copy(text = element.text), plain.copy(near = near), plain.copy(text = element.text, near = near))
    val found = tries.firstOrNull { findOne(screen, it)?.ref == element.ref }
    if (found != null) return found.copy(at = element.box.center)

    val equals = candidates(screen, plain)
    return plain.copy(nth = equals.indexOfFirst { it.ref == element.ref }.coerceAtLeast(0), at = element.box.center)
}

internal fun findOne(screen: Screen, s: Selector): Element? {
    val fits = candidates(screen, s)
    // Nothing but "some icon without a name": one hit proves nothing unless its surroundings fit too.
    if (s.text.isEmpty() && s.viewId.isEmpty() && s.near.isEmpty()) return null
    if (fits.size <= 1 && (s.text.isNotEmpty() || s.viewId.isNotEmpty())) return fits.firstOrNull()

    val close = if (s.near.isEmpty()) fits else closestTo(screen, s.near, fits)
    if (close.size == 1) return close[0]
    if (s.nth > 0) return close.getOrNull(s.nth)
    // The first of several has the same 0 as a selector that knows no position, so its place has to agree.
    val at = s.at ?: return null
    val byDistance = close.sortedBy { distance(it, at.x, at.y) }
    val first = byDistance.firstOrNull() ?: return null
    return first.takeIf { distance(it, at.x, at.y) < 0.03 && it === close[0] && distance(byDistance[1], at.x, at.y) > 0.03 }
}

private fun distance(e: Element, x: Double, y: Double) = maxOf(abs(e.box.center.x - x), abs(e.box.center.y - y))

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
        // Never a button with the same id and other words: "删除" may stand where "保存" stood. A field stays a field.
        { sameId.filter { text.isEmpty() || s.role == Role.Input || s.role == Role.Slider } },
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

/** The text of the row around [e], or else of the closest line above it. */
private fun nearest(screen: Screen, e: Element): String {
    val others = screen.elements.filter { it.ref != e.ref && it.text.isNotEmpty() && fold(it.text) != fold(e.text) }
    val row = others.filter { it.box.covers(e.box) }.minByOrNull { it.box.area }
    val lines = others.filter { it.role in ANCHORS }
    return (row ?: lines.filter { gap(it, e) != null }.minByOrNull { gap(it, e)!! })?.text ?: ""
}

private val ANCHORS = setOf(Role.Title, Role.Text, Role.Dialog, Role.Item)

/** How far [e] is below [anchor]; 0 inside it or beside it, null above it. */
private fun gap(anchor: Element, e: Element): Double? = when {
    e.box.center.y < anchor.box.top -> null
    e.box.center.y <= anchor.box.bottom -> 0.0
    else -> e.box.center.y - anchor.box.bottom
}

private fun closestTo(screen: Screen, near: String, fits: List<Element>): List<Element> {
    val text = fold(near)
    val anchors = screen.elements.filter { text in fold(it.text) }
    val gaps = fits.mapNotNull { e -> anchors.mapNotNull { gap(it, e) }.minOrNull()?.let { e to it } }
    val best = gaps.minOfOrNull { it.second } ?: return emptyList()
    return gaps.filter { it.second <= best + 0.005 }.map { it.first }
}
