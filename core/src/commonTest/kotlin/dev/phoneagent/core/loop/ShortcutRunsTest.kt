package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.BlankKind
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.Walk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ShortcutRunsTest {
    private fun alarm(hour: String, minute: String) = Route(Platform.Android, "clock", steps = listOf(
        RouteStep(PageMark("home"), Move.OpenPage("时钟/新建闹钟", mapOf("hour" to hour, "minute" to minute, "label" to "起床"))),
    ))
    private val wakeMe = Shortcut(id = "w", name = "叫我", sentence = "{几点}叫我", blanks = listOf(Blank("几点", BlankKind.Time)))
    private val given = mapOf("几点" to "早上七点半")

    @Test
    fun aRouteThatUsesPartsOfATimeCanReplaceTheOldOne() {
        assertTrue(ShortcutRuns.keepsBlanks(alarm("{几点:h}", "{几点:m}"), wakeMe, given))
        val named = wakeMe.copy(blanks = listOf(Blank("时间", BlankKind.Time, usual = "早上七点半")))
        assertEquals(alarm("{几点:h}", "{几点:m}"), ShortcutRuns.withBlanksOf(alarm("{时间:h}", "{时间:m}"), named, wakeMe, given))
        assertNull(ShortcutRuns.withBlanksOf(alarm("{多久:min}", "0"), wakeMe, wakeMe, given), "a blank nobody can fill")
    }

    @Test
    fun partsOfATimeAreFilledInTheSentence() {
        assertEquals("07:30叫我，写{起床}", ShortcutRuns.fill("{几点:hh:mm}叫我，写{{起床}}", given))
    }

    private fun Shortcut.with(steps: List<RouteStep>, misses: Int = 0) = copy(routes = listOf(Route(Platform.Android, "clock", steps = steps, misses = misses)))

    @Test
    fun aRouteThatLeavesTheRestToTheModelOnPurposeIsNotAMiss() = runTest {
        val rig = RunnerRig(this, Chat().page) { ScriptedBrain(true, say(Move.GiveUp("到这"))) }
        rig.shortcuts.save(wakeMe.with(alarm("{几点:h}", "{几点:m}").steps + RouteStep(PageMark(""), Move.ReadList)))
        val shown = mutableListOf<String>()
        rig.walk = { _, t, _, _ -> Walk.Lost(t, 1, "后面要看页面上的内容。").also { shown += rig.state.now } }
        rig.runner.runShortcut("w", given)
        advanceUntilIdle()
        assertEquals(0, rig.shortcuts.get("w")!!.routes.single().misses)
        assertFalse(rig.state.ending!!.text.contains("不一样"))
    }

    @Test
    fun aRouteThatKeepsFailingIsForgotten() = runTest {
        val rig = RunnerRig(this, Chat().page) { ScriptedBrain(true, say(Move.GiveUp("到这"))) }
        rig.shortcuts.save(wakeMe.with(alarm("{几点:h}", "{几点:m}").steps, misses = 1))
        rig.walk = { _, t, _, _ -> Walk.Lost(t, 0, "页面不一样。") }
        rig.runner.runShortcut("w", given)
        advanceUntilIdle()
        assertEquals(2, rig.shortcuts.get("w")!!.routes.single().misses)
        rig.runner.runShortcut("w", given)
        advanceUntilIdle()
        assertTrue(assertNotNull(rig.shortcuts.get("w")).routes.isEmpty())
    }
}
