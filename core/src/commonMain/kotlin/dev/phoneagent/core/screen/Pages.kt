package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen

/** Knows which elements sit in a list, whose rows change, and which belong to the page itself. */
private class Lists(raw: RawScreen) {
    private val byRef = raw.nodes.associateBy { it.ref }

    operator fun contains(ref: Int): Boolean =
        generateSequence(byRef[ref]) { byRef[it.parent] }.drop(1).take(100).any(::isList)

    private fun isList(n: RawNode) = n.kind == NodeKind.List || n.scrollable && n.kind != NodeKind.Web
}

/** What the page calls itself: its heading, else what the phone reports, else the text in the bar at the top. */
internal fun pageTitle(raw: RawScreen, elements: List<Element>, dialogOpen: Boolean): String {
    if (dialogOpen) return elements.firstOrNull { it.role == Role.Dialog }?.text ?: ""
    val lists = Lists(raw)
    fun top(role: Role, below: Double) = elements.firstOrNull {
        it.role == role && it.number == 0 && it.box.top < below && it.ref !in lists && isTitle(it.text)
    }?.text
    val reported = clean(raw.page).takeIf(::isForPeople)
    return top(Role.Title, 0.15)
        ?: reported?.takeIf { fold(it) != fold(raw.appName) }
        ?: top(Role.Text, 0.12)
        ?: top(Role.Title, 0.3)
        ?: reported ?: ""
}

/** Names and phone numbers are titles. Clocks and "9 小时后响铃" are not. */
private fun isTitle(s: String) =
    s.length <= 40 && !isTime(s) && !RELATIVE.containsMatchIn(s) && (s.any(Char::isLetter) || s.count(Char::isDigit) >= 5)

/**
 * The title and up to [MAX_LANDMARKS] things that belong to the page and not to its content: "tab*:闹钟" for the
 * open tab, "button:保存", "field:姓名", "switch:蓝牙", "id:fab". Rows of a list are "row:…" and are used only when
 * a page has nothing else to be known by.
 */
internal fun markOf(screen: Screen): PageMark {
    val title = pageTitle(screen.raw, screen.elements, screen.dialogOpen)
    val lists = Lists(screen.raw)
    val (rows, fixed) = screen.elements.filter { it.number > 0 || it.role == Role.Button }.partition { it.role == Role.Item || it.ref in lists }
    val names = fixed.mapNotNull(::landmark).distinct()
    val ids = (fixed + rows).map { idWords(it.viewId) }.filter { it.isNotEmpty() }.distinct().map { "id:$it" }
    // Many phones report the name of the app as the title of every page in it. Such a title proves nothing.
    val isKnown = title.isNotEmpty() && (fold(title) != fold(screen.raw.appName) || screen.elements.any { it.number == 0 && fold(it.text) == fold(title) })
    val content = if (isKnown || names.size >= 3) emptyList() else rows.mapNotNull(::rowLandmark).distinct().take(6)
    val dialog = if (screen.dialogOpen) listOf(DIALOG) else emptyList()
    return PageMark(screen.app, title, (dialog + names.take(10) + content + ids).take(MAX_LANDMARKS))
}

private const val MAX_LANDMARKS = 16
private const val DIALOG = "dialog"
private const val OPEN_TAB = "tab*:"

private fun landmark(e: Element): String? {
    val name = pageWord(e) ?: return null
    return when (e.role) {
        Role.Tab -> (if (e.selected) OPEN_TAB else "tab:") + name
        // Shops rotate the hint of their search field.
        Role.Input -> if (e.text == clean(e.hint) && e.viewId.isNotEmpty()) null else "field:$name"
        Role.Toggle, Role.Radio, Role.Slider -> "switch:$name"
        else -> "button:$name"
    }
}

private fun rowLandmark(e: Element): String? = pageWord(e)?.let { "row:$it" }

/** Short and without a digit: names of settings are, messages, alarms and phone numbers are not. */
private fun pageWord(e: Element): String? = foldName(e.label).takeIf { it.length in 1..20 && it.none(Char::isDigit) }

internal fun isPage(screen: Screen, mark: PageMark): Boolean {
    val here = markOf(screen)
    if (here.app != mark.app || (DIALOG in here.landmarks) != (DIALOG in mark.landmarks)) return false
    if (steadyTitle(here.title, screen.raw.appName) != steadyTitle(mark.title, screen.raw.appName)) return false

    val present = here.landmarks.toSet()
    fun openTabs(all: Collection<String>) = all.filter { it.startsWith(OPEN_TAB) }
    if (openTabs(mark.landmarks).any { it !in present } && openTabs(present).isNotEmpty()) return false

    val expected = mark.landmarks.filter { it != DIALOG }
    // Nothing to compare but the title. Rows are here only when the title proves nothing.
    if (expected.isEmpty()) return present.none { if (mark.title.isEmpty()) it != DIALOG else it.startsWith("row:") }
    // Buttons come and go, and a keyboard may cover half of a form, so a title needs little support.
    val share = expected.count { it in present }.toDouble() / expected.size
    val titleProvesNothing = mark.title.isEmpty() || expected.any { it.startsWith("row:") }
    return if (!titleProvesNothing) expected.size < 3 || share >= 0.25 else share >= 0.5
}

/** "12月24日" is the same calendar page as "12月25日", but the note "12月24日计划" is not "12月25日计划". */
private fun steadyTitle(title: String, appName: String): String {
    val name = foldName(title)
    // Sun and April are also people.
    if (name.any { it in 'a'..'z' } && name.none(Char::isDigit)) return name
    val rest = name.replace(DATE, "").removePrefix(fold(appName))
    return if (rest.none(Char::isLetterOrDigit)) name.replace(DATE, "#") else name
}

private val DATE = Regex(
    """(\d{4}年)?\d{1,2}月(\d{1,2}[日号])?|\d{4}年|(星期|周)[一二三四五六日天]|今天|明天|today|tomorrow|""" +
        """(january|jan|february|feb|march|mar|april|apr|may|june|jun|july|jul|august|aug|september|sept|sep|october|oct|november|nov|december|dec)\.?(\d{4}|\d{1,2}(,?\d{4})?)|""" +
        """(monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|wed|thu|fri|sat|sun)(?=,|\.|$|\d)""",
)
