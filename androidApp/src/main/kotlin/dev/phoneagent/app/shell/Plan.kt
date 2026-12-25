package dev.phoneagent.app.shell

import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.Trigger
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/** One time at which one shortcut is due. */
data class Due(val atMs: Long, val shortcut: Shortcut, val time: LocalTime)

/** The first time after [afterMs] at which any shortcut is due, or null. */
fun nextDue(all: List<Shortcut>, afterMs: Long, zone: TimeZone): Long? =
    // Eight days, because "Mondays at 8" asked on a Monday at 9 is a week away.
    dues(all, afterMs + 1, afterMs + 8.days.inWholeMilliseconds, zone).minOfOrNull { it.atMs }

/** What was due from [fromMs] to [toMs], both included: for each shortcut the latest time only, oldest first. */
fun missed(all: List<Shortcut>, fromMs: Long, toMs: Long, zone: TimeZone): List<Due> =
    dues(all, fromMs, toMs, zone).groupBy { it.shortcut.id }.map { (_, list) -> list.maxBy { it.atMs } }.sortedBy { it.atMs }

private fun dues(all: List<Shortcut>, fromMs: Long, toMs: Long, zone: TimeZone): List<Due> {
    // A phone that was off for a month does not need a month of reminders.
    val from = maxOf(fromMs, toMs - 9.days.inWholeMilliseconds)
    val first = Instant.fromEpochMilliseconds(from).toLocalDateTime(zone).date.toEpochDays()
    val last = Instant.fromEpochMilliseconds(toMs).toLocalDateTime(zone).date.toEpochDays()
    return all.flatMap { shortcut ->
        shortcut.triggers.filterIsInstance<Trigger.AtTime>().filter { it.on && it.hour in 0..23 && it.minute in 0..59 }.flatMap { trigger ->
            val time = LocalTime(trigger.hour, trigger.minute)
            (first..last).map { LocalDate.fromEpochDays(it) }
                .filter { trigger.days.isEmpty() || it.dayOfWeek.isoDayNumber in trigger.days }
                // A time that the clock change skips becomes the moment right after the gap.
                .map { Due(LocalDateTime(it, time).toInstant(zone, TransitionHandler.FIND_EARLIEST_VALID_TIME).toEpochMilliseconds(), shortcut, time) }
        }
    }.filter { it.atMs in from..toMs }
}
