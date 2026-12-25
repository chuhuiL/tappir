package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.Trigger
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NextRunTest {
    private val shanghai = TimeZone.of("Asia/Shanghai")
    private val berlin = TimeZone.of("Europe/Berlin")

    private fun ms(local: String, zone: TimeZone) = LocalDateTime.parse(local).toInstant(zone).toEpochMilliseconds()
    private fun next(t: Trigger.AtTime, after: String, zone: TimeZone) = NextRun.of(t, ms(after, zone), zone)?.let { local(it, zone) }
    private fun local(ms: Long, zone: TimeZone) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).toString()

    @Test
    fun laterTodayOrTomorrow() {
        val t = Trigger.AtTime(7, 30)
        assertEquals("2026-12-25T07:30", next(t, "2026-12-25T07:29:59", shanghai))
        assertEquals("2026-12-26T07:30", next(t, "2026-12-25T07:30", shanghai))
    }

    @Test
    fun onlyOnItsDays() {
        // 2026-12-25 is a Friday.
        assertEquals("2026-12-28T07:30", next(Trigger.AtTime(7, 30, setOf(1, 2, 3, 4, 5)), "2026-12-25T08:00", shanghai))
        assertEquals("2027-01-01T07:30", next(Trigger.AtTime(7, 30, setOf(5)), "2026-12-25T07:30", shanghai))
    }

    @Test
    fun overTheEndOfAMonthAndALeapDay() {
        assertEquals("2028-02-29T00:05", next(Trigger.AtTime(0, 5), "2028-02-28T23:00", shanghai))
        assertEquals("2027-03-01T00:05", next(Trigger.AtTime(0, 5), "2027-02-28T23:00", shanghai))
        assertEquals("2027-01-01T00:00", next(Trigger.AtTime(0, 0), "2026-12-31T23:59", shanghai))
    }

    @Test
    fun aTimeTheClockJumpsOverStillComesThatDay() {
        // Berlin, 28 March 2027: 02:00 becomes 03:00.
        val t = Trigger.AtTime(2, 30)
        assertEquals("2027-03-28T03:30", next(t, "2027-03-28T01:00", berlin))
        assertEquals("2027-03-29T02:30", next(t, "2027-03-28T03:30", berlin))
        assertEquals("2027-03-28T07:30", next(Trigger.AtTime(7, 30), "2027-03-27T07:30", berlin))
        assertEquals(23 * 3_600_000L, NextRun.of(Trigger.AtTime(7, 30), ms("2027-03-27T07:30", berlin), berlin)!! - ms("2027-03-27T07:30", berlin))
    }

    @Test
    fun aTimeThatExistsTwiceFiresOnce() {
        // Berlin, 31 October 2027: 03:00 becomes 02:00, so 02:30 comes twice.
        val t = Trigger.AtTime(2, 30)
        val first = NextRun.of(t, ms("2027-10-31T00:00", berlin), berlin)!!
        assertEquals("2027-10-31T02:30", local(first, berlin))
        assertEquals("2027-11-01T02:30", local(NextRun.of(t, first, berlin)!!, berlin))
        // Even when somebody asks in the hour that is repeated.
        assertEquals("2027-11-01T02:30", local(NextRun.of(t, first + 30 * 60_000, berlin)!!, berlin))
    }

    @Test
    fun followsThePhoneToAnotherTimeZone() {
        val t = Trigger.AtTime(7, 30)
        val now = ms("2026-12-25T12:00", shanghai)
        assertEquals("2026-12-26T07:30", local(NextRun.of(t, now, shanghai)!!, shanghai))
        assertEquals("2026-12-25T07:30", local(NextRun.of(t, now, berlin)!!, berlin))
    }

    @Test
    fun aDayThatAPlaceNeverHadIsLeftOut() {
        // Samoa went from 29 to 31 December 2011. The 30th was a Friday.
        val apia = TimeZone.of("Pacific/Apia")
        assertEquals("2012-01-06T09:00", next(Trigger.AtTime(9, 0, setOf(5)), "2011-12-29T10:00", apia))
        assertEquals("2011-12-31T09:00", next(Trigger.AtTime(9, 0), "2011-12-29T10:00", apia))
    }

    @Test
    fun nothingForNonsenseOrWhenSwitchedOff() {
        val now = ms("2026-12-25T12:00", shanghai)
        for (t in listOf(Trigger.AtTime(24, 0), Trigger.AtTime(7, 60), Trigger.AtTime(-1, 0), Trigger.AtTime(7, 0, setOf(8)), Trigger.AtTime(7, 0, on = false))) {
            assertNull(NextRun.of(t, now, shanghai))
        }
    }

    @Test
    fun oneAlarmForTheFirstAndEveryoneAtThatTime() {
        fun s(id: String, vararg t: Trigger) = Shortcut(id = id, name = id, sentence = id, triggers = t.toList())
        val all = listOf(s("a", Trigger.AtTime(9, 0)), s("b", Trigger.Icon, Trigger.AtTime(8, 0)), s("c", Trigger.AtTime(8, 0), Trigger.AtTime(6, 0)), s("d", Trigger.AtTime(7, 0, on = false)))
        val due = NextRun.first(all, ms("2026-12-25T07:00", shanghai), shanghai)!!
        assertEquals("2026-12-25T08:00", local(due.atMs, shanghai))
        assertEquals(listOf("b", "c"), NextRun.allAt(all, due.atMs, shanghai).map { it.id })
        assertNull(NextRun.first(listOf(s("x", Trigger.Icon)), 0, shanghai))
    }
}
