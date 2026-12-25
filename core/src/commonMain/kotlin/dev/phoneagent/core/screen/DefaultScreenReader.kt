package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Change
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.SystemClock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal const val MAX_ELEMENTS = 80

/** [zone] is only needed to tell a clock on the page from the time of an alarm. */
class DefaultScreenReader(private val zone: () -> TimeZone = SystemClock::zone) : ScreenReader {

    override fun read(raw: RawScreen, lang: Lang): Screen {
        val listing = Listing(raw)
        val all = listing.elements
        val kept = mostUseful(all, MAX_ELEMENTS)
        var next = 1
        val elements = kept.map { if (it.number > 0) it.copy(number = next++) else it }
        return Screen(
            raw = raw,
            title = title(raw, elements, listing.dialogOpen, Say(lang)),
            elements = elements,
            dialogOpen = listing.dialogOpen,
            moreBelow = listing.moreBelow || kept.size < all.size,
            fingerprint = fingerprint(raw.app, listing.dialogOpen, all, secondOfDay(raw)),
            blind = elements.none { it.ref != NO_NODE && (it.text.isNotEmpty() || it.role == Role.Input) },
        )
    }

    override fun compare(before: Screen, after: Screen, move: Move, typed: Map<String, String>, lang: Lang): Change =
        Comparison(before, after, move, typed, Say(lang), secondOfDay(before.raw), secondOfDay(after.raw)).change()

    override fun mark(screen: Screen): PageMark = markOf(screen)

    override fun matches(screen: Screen, mark: PageMark): Boolean = isPage(screen, mark)

    override fun selector(screen: Screen, element: Element): Selector = selectorFor(screen, element)

    override fun find(screen: Screen, selector: Selector): Element? = findOne(screen, selector)

    private fun secondOfDay(raw: RawScreen) = Instant.fromEpochMilliseconds(raw.takenAtMs).toLocalDateTime(zone()).time.toSecondOfDay()

    private fun title(raw: RawScreen, elements: List<Element>, dialogOpen: Boolean, say: Say): String {
        val app = clean(raw.appName).ifEmpty { raw.app }
        val page = short(pageTitle(raw, elements, dialogOpen))
        val where = when {
            dialogOpen -> if (page.isEmpty()) say("弹窗", "pop-up") else say("弹窗", "pop-up ") + say.quote(page)
            foldName(page) == fold(app) -> ""
            else -> page
        }
        return listOf(app, where).filter { it.isNotEmpty() }.joinToString(SEP)
    }
}
