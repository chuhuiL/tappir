package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.Selector

/** Puts the pages of one long list together. Two equal rows stay two rows, so that counting is right. */
internal class ListRows {
    private val rows = mutableListOf<String>()
    private var last: List<Element> = emptyList()

    val all: List<String> get() = rows

    fun add(screen: Screen) {
        val page = screen.elements.filter { it.text.isNotBlank() }
        // Title bars and tab bars stay in place while the list moves between them.
        val top = page.zip(last).takeWhile { (a, b) -> still(a, b) }.size
        if (top == page.size) return
        val bottom = page.asReversed().zip(last.asReversed()).takeWhile { (a, b) -> still(a, b) }.size.coerceAtMost(page.size - top)
        val foot = rows.takeLast(bottom)
        repeat(bottom) { rows.removeAt(rows.lastIndex) }
        val moving = page.subList(top, page.size - bottom).map(::line)
        val overlap = (minOf(rows.size, moving.size) downTo 1).firstOrNull { rows.takeLast(it) == moving.take(it) } ?: 0
        rows += moving.drop(overlap)
        rows += foot
        last = page
    }

    private fun still(a: Element, b: Element) = a.text == b.text && a.role == b.role && a.box == b.box

    private fun line(e: Element) = buildString {
        append(e.text)
        if (e.content.isNotEmpty()) append(": ").append(e.content)
        if (e.on != null) append(if (e.on) " [✓]" else " [ ]")
    }
}

/** What the model was shown, and how its numbers lead back to the phone. */
internal class Offer(
    val shown: Screen,
    /** Number in [shown] to the element on the display. */
    private val here: Map<Int, Element>? = null,
    /** Numbers of things that must be scrolled into view first. */
    val far: Map<Int, Selector> = emptyMap(),
) {
    fun onDisplay(number: Int): Element? = if (here == null) shown.element(number) else here[number]

    fun numberOf(real: Int): Int? = if (here == null) real else here.entries.firstOrNull { it.value.number == real }?.key
}

/**
 * One list for a page that is longer than the display, for small brains only. Ours never scrolled on its own:
 * it searched the visible rows again and again until the steps ran out.
 */
internal class WholePage(private val reader: ScreenReader) {
    private class Row(var element: Element, var selector: Selector)

    private var page: Screen? = null
    private var mark: PageMark? = null
    private val rows = mutableListOf<Row>()
    /** In the newest look. */
    private var visible = setOf<Selector>()

    fun knows(screen: Screen): Boolean {
        val p = page ?: return false
        if (p.app != screen.app || p.title != screen.title) return false
        // Some apps give every page the same title.
        val telling = screen.title.isNotBlank() && screen.title != screen.raw.appName
        return telling || mark?.let { reader.matches(screen, it) } == true
    }

    fun start(screen: Screen) {
        page = screen
        mark = reader.mark(screen)
        rows.clear()
        add(screen)
    }

    fun forget() { page = null }

    /** After every scroll. */
    fun add(screen: Screen) = add(screen, scrolled = true)

    private fun add(screen: Screen, scrolled: Boolean) {
        val now = named(screen)
        for ((e, s) in now) {
            val row = rows.firstOrNull { it.selector == s }
                // "WLAN · 关" that says "WLAN · 开" now is still one row.
                ?: rows.firstOrNull { r -> !scrolled && r.selector in visible && r.element.role == e.role && r.element.box == e.box && now.none { it.second == r.selector } }
            if (row == null) rows += Row(e, s) else { row.element = e; row.selector = s }
        }
        visible = now.map { it.second }.toSet()
    }

    fun offer(screen: Screen): Offer {
        if (!knows(screen)) return Offer(screen)
        add(screen, scrolled = false)
        val inSight = named(screen).associate { (e, s) -> s to e }
        val here = mutableMapOf<Int, Element>()
        val far = mutableMapOf<Int, Selector>()
        var n = 0
        val list = rows.map { row ->
            val now = inSight[row.selector]
            val e = now ?: row.element
            if (e.number == 0 || e.role == Role.Title) return@map e.copy(number = 0)
            n++
            if (now != null) here[n] = now else far[n] = row.selector
            e.copy(number = n)
        }
        return Offer(Screen(screen.raw, screen.title, list, screen.dialogOpen, false, screen.fingerprint, screen.blind), here, far)
    }

    /** Without the position, which changes while scrolling. Two alarms at 7:00 stay two. */
    private fun named(screen: Screen): List<Pair<Element, Selector>> {
        val count = mutableMapOf<Selector, Int>()
        return screen.elements.map { e ->
            val s = reader.selector(screen, e).copy(nth = 0, at = null)
            val n = count[s] ?: 0
            count[s] = n + 1
            e to s.copy(nth = n)
        }
    }
}
