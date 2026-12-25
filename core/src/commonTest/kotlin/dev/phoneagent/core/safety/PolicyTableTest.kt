package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal val policy = DefaultPolicy(setOf("dev.phoneagent.app"), setOf("Phone Agent"))

/** A miss is a move that goes through too easily, a false alarm is a question nobody needed. They are counted apart. */
class PolicyTableTest {
    private class Score(val misses: List<String>, val falseAlarms: List<String>)

    private fun score(cases: List<Case>, seen: (Element) -> Element): Score {
        val misses = mutableListOf<String>()
        val falseAlarms = mutableListOf<String>()
        for (c in cases) {
            val screen = with(c.screen) { Screen(raw, title, elements.map(seen), dialogOpen, moreBelow, fingerprint, blind) }
            val move = c.move(c.screen).let { m -> if (m is Move.Tap && m.target.isEmpty() && m.element > 0) m.copy(target = screen.element(m.element)!!.text) else m }
            val got = policy.risk(move, screen, task(c.typed, c.said))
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

    @Test
    fun namesThatAReviewerTried() = check(reviewed)

    /** Many apps draw their buttons as plain boxes. They arrive as rows, and the model calls them what they say. */
    @Test
    fun theSameScreensWithButtonsThatLookLikeRows() = check(harmless + risky) { if (it.role == Role.Button) it.copy(role = Role.Item) else it }

    private fun check(all: List<Case>, seen: (Element) -> Element = { it }) {
        val calm = all.count { it.expected <= Risk.Edit }
        val s = score(all, seen)
        println("safety table: ${all.size} screens, $calm harmless; ${s.misses.size} misses, ${s.falseAlarms.size} false alarms")
        (s.misses.map { "MISS $it" } + s.falseAlarms.map { "FALSE ALARM $it" }).forEach(::println)
        assertEquals(emptyList(), s.misses, "misses")
        assertEquals(emptyList(), s.falseAlarms, "false alarms")
    }
}
