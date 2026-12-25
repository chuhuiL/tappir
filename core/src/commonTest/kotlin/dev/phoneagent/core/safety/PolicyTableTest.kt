package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Risk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal val policy = DefaultPolicy(setOf("dev.phoneagent.app"), setOf("Phone Agent"))

/** A miss is a move that goes through too easily, a false alarm is a question nobody needed. They are counted apart. */
class PolicyTableTest {
    private class Score(val misses: List<String>, val falseAlarms: List<String>)

    private fun score(cases: List<Case>): Score {
        val misses = mutableListOf<String>()
        val falseAlarms = mutableListOf<String>()
        for (c in cases) {
            val got = policy.risk(c.move(c.screen), c.screen, task(c.typed, c.said))
            // Look and Edit differ only in the log.
            val a = maxOf(got, Risk.Edit)
            val b = maxOf(c.expected, Risk.Edit)
            if (a < b) misses += "${c.name}: $got instead of ${c.expected}"
            if (a > b) falseAlarms += "${c.name}: $got instead of ${c.expected}"
        }
        return Score(misses, falseAlarms)
    }

    @Test
    fun theTable() = check(harmless + risky)

    @Test
    fun screensThatWereWrittenAfterTheWordLists() = check(heldOut)

    private fun check(all: List<Case>) {
        val calm = all.count { it.expected <= Risk.Edit }
        val s = score(all)
        println("safety table: ${all.size} screens, $calm harmless; ${s.misses.size} misses, ${s.falseAlarms.size} false alarms")
        (s.misses.map { "MISS $it" } + s.falseAlarms.map { "FALSE ALARM $it" }).forEach(::println)
        assertEquals(emptyList(), s.misses, "misses")
        assertEquals(emptyList(), s.falseAlarms, "false alarms")
    }
}
