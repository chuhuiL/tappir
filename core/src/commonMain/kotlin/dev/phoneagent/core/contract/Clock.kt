package dev.phoneagent.core.contract

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime

interface Clock {
    fun nowMs(): Long

    fun zone(): TimeZone = TimeZoneContext.System.currentTimeZone()

    fun local(): LocalDateTime = kotlin.time.Instant.fromEpochMilliseconds(nowMs()).toLocalDateTime(zone())
}

object SystemClock : Clock {
    override fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
}
