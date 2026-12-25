package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.NodeKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class FingerprintTest {
    private val quarterPastEight = (20 * 3600 + 15 * 60) * 1000L

    private fun alarms(clock: String = "20:15", at: Long = quarterPastEight, alarm: String = "07:15", on: Boolean = true, focused: Boolean = false, shift: Double = 0.0, countdown: String = "9 小时 34 分钟后响铃") =
        screen(at = at) {
            text(clock)
            at(0.1 + shift)
            text(countdown)
            field(hint = "搜索", focused = focused)
            row(alarm, "起床") { switch(on) }
        }.fingerprint

    @Test
    fun clocksCursorsAndPositionsDoNotCount() {
        val first = alarms()
        assertEquals(first, alarms(clock = "20:16", at = quarterPastEight + 60_000))
        assertEquals(first, alarms(focused = true))
        assertEquals(first, alarms(shift = 0.05))
        assertEquals(first, alarms(countdown = "9 小时 33 分钟后响铃"))
    }

    @Test
    fun statesAndTheTimeOfAnAlarmCount() {
        val first = alarms()
        assertNotEquals(first, alarms(on = false))
        assertNotEquals(first, alarms(alarm = "07:30"))
        assertNotEquals(first, screen(app = "other") { }.fingerprint)
    }

    @Test
    fun aClockThatCanBeTappedIsStillAClock() {
        fun home(clock: String, at: Long) = screen(at = at) { row(clock, "12月24日 星期四"); node(NodeKind.Image, edit = { copy(description = "微信", tappable = true) }) }.fingerprint
        assertEquals(home("20:15", quarterPastEight), home("20:16", quarterPastEight + 60_000))
        assertEquals(home("晚上8:15", quarterPastEight), home("8:16 PM", quarterPastEight + 60_000))
    }

    @Test
    fun aSearchFieldWhoseHintTakesTurnsIsTheSame() {
        assertEquals(screen { field(hint = "羽绒服") }.fingerprint, screen { field(hint = "暖手宝") }.fingerprint)
        assertNotEquals(screen { field(hint = "羽绒服") }.fingerprint, screen { field("手套", hint = "羽绒服") }.fingerprint)
    }

    @Test
    fun theCountdownOfAnAdDoesNotCountButASettingInSecondsDoes() {
        assertEquals(screen { button("跳过 5") }.fingerprint, screen { button("跳过 4") }.fingerprint)
        assertNotEquals(screen { row("自动锁定", "15 秒") }.fingerprint, screen { row("自动锁定", "30 秒") }.fingerprint)
    }

    @Test
    fun aChangeBelowTheLastListedElementCounts() {
        fun page(last: String) = screen { repeat(100) { i -> text(if (i == 99) last else "第${i}行", height = 8) } }.fingerprint
        assertNotEquals(page("甲"), page("乙"))
    }

    @Test
    fun anAlarmForTheNextMinuteIsNotAClock() {
        fun editing(time: String) = screen(at = quarterPastEight + 30_000) { row(time, "闹钟") }.fingerprint
        assertNotEquals(editing("20:15"), editing("20:16"))
    }
}
