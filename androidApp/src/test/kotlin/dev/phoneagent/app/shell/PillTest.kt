package dev.phoneagent.app.shell

import dev.phoneagent.app.R
import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PillTest {
    private val room = Room(Box(0.0, 0.05, 1.0, 0.95), pillWidth = 0.5, pillHeight = 0.06)
    private val spot = Spot(right = true, y = 0.5)

    @Test fun staysWhenNothingIsInTheWay() {
        assertEquals(spot, freeSpot(spot, Box(0.0, 0.05, 0.3, 0.1), room))
    }

    @Test fun stepsAsideByTheShortestWayAndOnItsOwnSide() {
        val target = touched(Move.Tap(at = room.box(spot).center), null, room.box(spot).center)!!
        val free = assertNotNull(freeSpot(spot, target, room))
        assertFalse(room.box(free).overlaps(target))
        assertTrue(free.right)
        assertTrue(kotlin.math.abs(free.y - spot.y) <= 0.21)
    }

    @Test fun findsASpotForEveryTapOnTheScreen() {
        for (x in 0..20) for (y in 0..20) {
            val at = Point(x / 20.0, y / 20.0)
            val target = touched(Move.Tap(at = at), null, at)!!
            val free = assertNotNull(freeSpot(spot, target, room), "$at")
            assertFalse(room.box(free).overlaps(target), "$at")
            assertTrue(room.box(free).let { it.top >= 0.05 - 1e-9 && it.bottom <= 0.95 + 1e-9 }, "$at")
        }
    }

    @Test fun admitsWhenThereIsNoSpot() {
        assertNull(freeSpot(spot, touched(Move.Drag(Point(0.05, 0.02), Point(0.95, 0.98)), null, null)!!, room))
    }

    @Test fun aHugeElementIsTouchedInItsMiddleOnly() {
        val page = Element(1, 1, Role.Item, "map", box = Box(0.0, 0.1, 1.0, 0.9))
        val target = touched(Move.Tap(1), page, null)!!
        assertTrue(target.height < 0.2)
        val button = page.copy(box = Box(0.1, 0.9, 0.9, 0.95))
        assertTrue(touched(Move.Tap(1), button, null)!!.width >= 0.8)
        assertNull(touched(Move.Back, null, null))
    }

    // --- words

    private val words: Words = { "#$it" }

    @Test fun stopIsThereInEveryWorkingPhase() {
        for (phase in Phase.entries.filter { it.working }) {
            assertTrue(FaceButton.Stop in assertNotNull(faceOf(AgentState(phase), words)).buttons, "$phase")
        }
        assertNull(faceOf(AgentState(), words))
    }

    @Test fun anUncertainEndNeverSaysDone() {
        fun title(end: Ending) = faceOf(AgentState(Phase.Finished, ending = end), words)!!.title
        assertEquals(words(R.string.shell_done), title(Ending.Done("7:00", certain = true)))
        assertEquals(words(R.string.shell_done_unsure), title(Ending.Done("7:00", certain = false)))
        assertEquals(words(R.string.shell_half_done), title(Ending.NotDone("", partly = true)))
        assertNotEquals(title(Ending.Done("")), title(Ending.NotDone("")))
    }

    @Test fun saveIsOfferedOnlyWhenTheTaskCanBeSaved() {
        val end = AgentState(Phase.Finished, ending = Ending.Done("ok"))
        assertFalse(FaceButton.Save in faceOf(end, words)!!.buttons)
        assertTrue(FaceButton.Save in faceOf(end.copy(canSave = true), words)!!.buttons)
        assertEquals("ok", faceOf(end, words)!!.detail)
    }

    // --- fingers

    @Test fun onlyATouchDeviceCountsAsAFinger() {
        assertTrue(madeByFinger(deviceId = 3, flags = 0))
        // An accessibility gesture has -1, adb and mirroring tools have 0 or -1.
        assertFalse(madeByFinger(deviceId = -1, flags = 0))
        assertFalse(madeByFinger(deviceId = 0, flags = 0))
        // Something of another app lies over our window, fully or in part.
        assertFalse(madeByFinger(deviceId = 3, flags = 0x1))
        assertFalse(madeByFinger(deviceId = 3, flags = 0x2))
        // Android 14 and 15 put this flag on real fingers while an accessibility service is on.
        assertTrue(madeByFinger(deviceId = 3, flags = 0x800))
    }

    @Test fun phoneMakersAreRecognised() {
        assertEquals(Maker.Xiaomi, Maker.of("Xiaomi", "Redmi"))
        assertEquals(Maker.Honor, Maker.of("HONOR", "HONOR"))
        assertEquals(Maker.Oppo, Maker.of("OnePlus", "OnePlus"))
        assertEquals(Maker.Vivo, Maker.of("vivo", "iQOO"))
        assertNull(Maker.of("Google", "google"))
    }
}
