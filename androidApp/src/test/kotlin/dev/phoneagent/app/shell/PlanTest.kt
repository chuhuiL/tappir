package dev.phoneagent.app.shell

import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.Trigger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant

class PlanTest {
    private val china = TimeZoneContext.System.get("Asia/Shanghai")
    private val york = TimeZoneContext.System.get("America/New_York")

    private fun at(text: String, zone: TimeZone = china) = LocalDateTime.parse(text).toInstant(zone, TransitionHandler.REJECT_TRANSITIONS).toEpochMilliseconds()

    private fun shortcut(id: String, vararg triggers: Trigger) = Shortcut(id = id, name = id, sentence = id, triggers = triggers.toList())

    @Test fun nextIsLaterTodayOrTomorrow() {
        val all = listOf(shortcut("a", Trigger.AtTime(8, 0)))
        // 2026-12-25 is a Friday.
        assertEquals(at("2026-12-25T08:00"), nextDue(all, at("2026-12-25T07:59"), china))
        assertEquals(at("2026-12-26T08:00"), nextDue(all, at("2026-12-25T08:00"), china))
    }

    @Test fun chosenDaysCanBeAWeekAway() {
        val fridays = listOf(shortcut("a", Trigger.AtTime(8, 0, setOf(5))))
        assertEquals(at("2027-01-01T08:00"), nextDue(fridays, at("2026-12-25T08:00"), china))
        val weekend = listOf(shortcut("a", Trigger.AtTime(8, 0, setOf(6, 7))))
        assertEquals(at("2026-12-26T08:00"), nextDue(weekend, at("2026-12-25T08:00"), china))
    }

    @Test fun nothingToDoWithoutAWorkingTime() {
        val now = at("2026-12-25T08:00")
        assertNull(nextDue(emptyList(), now, china))
        assertNull(nextDue(listOf(shortcut("a", Trigger.AtTime(8, 0, on = false), Trigger.Icon, Trigger.AtTime(25, 0))), now, china))
    }

    @Test fun theEarliestOfAllWins() {
        val all = listOf(shortcut("late", Trigger.AtTime(22, 0)), shortcut("early", Trigger.AtTime(9, 0), Trigger.AtTime(23, 0)))
        assertEquals(at("2026-12-25T09:00"), nextDue(all, at("2026-12-25T08:00"), china))
    }

    @Test fun aSkippedHourRunsRightAfterIt() {
        // On 2027-03-14 New York has no 02:30.
        val all = listOf(shortcut("a", Trigger.AtTime(2, 30)))
        assertEquals(at("2027-03-14T03:00", york), nextDue(all, at("2027-03-14T01:00", york), york))
        assertEquals(at("2027-03-15T02:30", york), nextDue(all, at("2027-03-14T03:00", york), york))
    }

    @Test fun aRepeatedHourRunsOnce() {
        // On 2027-11-07 New York has 01:30 twice.
        val all = listOf(shortcut("a", Trigger.AtTime(1, 30)))
        val first = nextDue(all, at("2027-11-07T00:00", york), york)!!
        assertEquals(at("2027-11-08T01:30", york), nextDue(all, first, york))
    }

    @Test fun aPhoneThatWasOffRemindsOnceForEachShortcut() {
        val all = listOf(shortcut("a", Trigger.AtTime(8, 0)), shortcut("b", Trigger.AtTime(9, 0, setOf(4))), shortcut("c", Trigger.AtTime(23, 0, setOf(5))))
        val due = missed(all, at("2026-12-01T08:00"), at("2026-12-25T12:00"), china)
        assertEquals(listOf("b" to at("2026-12-24T09:00"), "a" to at("2026-12-25T08:00"), ).sortedBy { it.second }, due.filter { it.shortcut.id != "c" }.map { it.shortcut.id to it.atMs })
        assertEquals(at("2026-12-18T23:00"), due.single { it.shortcut.id == "c" }.atMs)
    }

    @Test fun twoAtTheSameMinuteAreBothDue() {
        val all = listOf(shortcut("a", Trigger.AtTime(8, 0)), shortcut("b", Trigger.AtTime(8, 0)))
        val eight = at("2026-12-25T08:00")
        assertEquals(listOf("a", "b"), missed(all, eight, eight + 3_000, china).map { it.shortcut.id })
    }

    @Test fun theIconMenuShowsTheOwnersNewestFirst() {
        val seen = mapOf("ready" to 9L, "old" to 1L, "new" to 5L, "mid" to 3L, "import" to 4L)
        val all = listOf(
            shortcut("ready").copy(origin = Origin.BuiltIn), shortcut("old"), shortcut("new"), shortcut("mid"), shortcut("import").copy(origin = Origin.Imported),
        )
        assertEquals(listOf("new", "import", "mid"), newestThree(all) { seen.getValue(it) }.map { it.id })
        assertEquals(listOf("old", "ready"), newestThree(all.take(2)) { seen.getValue(it) }.map { it.id })
    }
}
