package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.Trigger
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.ExperimentalTransitionHandlerApi
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * When a time trigger fires next. Nothing is stored: ask again after every run, after a restart and whenever the
 * phone's clock or time zone changes. After a run pass the time it was set for, not the time it really started,
 * so that an alarm that came a moment early doesn't fire twice.
 */
object NextRun {
    data class Due(val atMs: Long, val shortcut: Shortcut)

    /**
     * The first time after [afterMs], or null when it is switched off or makes no sense. A time that the clock jumps
     * over in spring comes as much later as the clock jumped; a time that exists twice in autumn fires once.
     */
    @OptIn(ExperimentalTransitionHandlerApi::class)
    fun of(trigger: Trigger.AtTime, afterMs: Long, zone: TimeZone): Long? {
        if (!trigger.on || !isValid(trigger)) return null
        val today = Instant.fromEpochMilliseconds(afterMs).toLocalDateTime(zone).date
        // Two weeks, because a place can leave out a whole day when it changes sides of the date line.
        for (days in 0..14) {
            val date = today.plus(days, DateTimeUnit.DAY)
            if (trigger.days.isNotEmpty() && date.dayOfWeek.isoDayNumber !in trigger.days) continue
            val at = date.atTime(trigger.hour, trigger.minute).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)
            if (at.toLocalDateTime(zone).date == date && at.toEpochMilliseconds() > afterMs) return at.toEpochMilliseconds()
        }
        return null
    }

    /** The one that comes first. Set a single alarm for it. */
    fun first(shortcuts: List<Shortcut>, afterMs: Long, zone: TimeZone): Due? = shortcuts.flatMap { s ->
        s.triggers.filterIsInstance<Trigger.AtTime>().mapNotNull { of(it, afterMs, zone)?.let { at -> Due(at, s) } }
    }.minByOrNull { it.atMs }

    /** Everything set for exactly this time: two shortcuts may share it. */
    fun allAt(shortcuts: List<Shortcut>, atMs: Long, zone: TimeZone): List<Shortcut> = shortcuts.filter { s ->
        s.triggers.any { it is Trigger.AtTime && of(it, atMs - 1, zone) == atMs }
    }

    internal fun isValid(t: Trigger.AtTime) = t.hour in 0..23 && t.minute in 0..59 && t.days.all { it in 1..7 }
}
