package dev.phoneagent.app.shell

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Point

/** Where the pill sits: at the left or right side, [y] from 0 (top) to 1 (bottom) of the height it has. */
data class Spot(val right: Boolean, val y: Double) {
    companion object {
        /** Clear of title bars above and of bottom bars and keyboards below. */
        val First = Spot(right = true, y = 0.42)
    }
}

/** [area] is the display without the system bars. All values are fractions of the whole display, like every [Box]. */
data class Room(val area: Box, val pillWidth: Double, val pillHeight: Double) {
    fun box(spot: Spot): Box {
        val left = if (spot.right) area.right - pillWidth else area.left
        val top = area.top + (area.height - pillHeight).coerceAtLeast(0.0) * spot.y
        return Box(left, top, left + pillWidth, top + pillHeight)
    }
}

/** The closest spot at which the pill does not touch [keepClear], or null when there is none. */
fun freeSpot(now: Spot, keepClear: Box, room: Room): Spot? {
    val heights = (0..10).map { it / 10.0 }.sortedBy { kotlin.math.abs(it - now.y) }
    val others = heights.map { Spot(now.right, it) } + heights.map { Spot(!now.right, it) }
    return (listOf(now) + others).firstOrNull { !room.box(it).overlaps(keepClear) }
}

/** The part of the display that [move] is about to touch, with a margin. Null when it touches nothing. */
fun touched(move: Move, element: Element?, point: Point?): Box? = when (move) {
    is Move.Tap, is Move.Hold, is Move.Type -> {
        val at = element?.box
        when {
            // The finger may land anywhere on a normal button. On a page-sized element it lands in the middle.
            at != null && at.width * at.height < 0.2 -> at.grown()
            at != null -> at.center.grown()
            else -> point?.grown()
        }
    }
    is Move.Scroll -> element?.box ?: Box(0.3, 0.2, 0.7, 0.8)
    is Move.Drag -> Box(
        minOf(move.from.x, move.to.x), minOf(move.from.y, move.to.y),
        maxOf(move.from.x, move.to.x), maxOf(move.from.y, move.to.y),
    ).grown()
    else -> null
}

fun Box.overlaps(o: Box): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom

private fun Point.grown() = Box(x, y, x, y).grown()

/** About 6 mm on a phone. */
private fun Box.grown() = Box(left - 0.06, top - 0.03, right + 0.06, bottom + 0.03)
