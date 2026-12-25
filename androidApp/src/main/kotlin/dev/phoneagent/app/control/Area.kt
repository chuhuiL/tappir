// Parts from OpenPhoneUse, app/src/main/java/com/phoneuse/service/EdgeGuard.kt, revision c178889af0, MIT. Changed.
package dev.phoneagent.app.control

import dev.phoneagent.core.contract.Box
import kotlin.math.abs

/** A rectangle in display pixels. Right and bottom are just outside it. */
internal data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isEmpty: Boolean get() = width <= 0 || height <= 0
    val size: Long get() = if (isEmpty) 0 else width.toLong() * height

    fun has(x: Int, y: Int): Boolean = x in left until right && y in top until bottom

    fun cutTo(o: Area) = Area(maxOf(left, o.left), maxOf(top, o.top), minOf(right, o.right), minOf(bottom, o.bottom))

    fun touches(o: Area): Boolean = !cutTo(o).isEmpty

    /** As fractions of the display, the way the core counts. */
    fun box(display: Area) = Box(
        left.toDouble() / display.width, top.toDouble() / display.height,
        right.toDouble() / display.width, bottom.toDouble() / display.height,
    )

    /** The center first, then points around it, so that a half covered button can still be touched. */
    fun points(): List<Pair<Int, Int>> = SPOTS.map { (x, y) -> left + (width * x).toInt() to top + (height * y).toInt() }

    /** Less than half its own size away from [o], and about as big: still the same place for a finger. */
    fun staysAt(o: Area): Boolean =
        abs(centerX - o.centerX) <= o.width / 2 && abs(centerY - o.centerY) <= o.height / 2 &&
            abs(width - o.width) <= o.width / 2 && abs(height - o.height) <= o.height / 2

    /** The same but for a few pixels: "9:57" is not quite as wide as "10:00". */
    fun almost(o: Area): Boolean =
        maxOf(abs(left - o.left), abs(top - o.top), abs(right - o.right), abs(bottom - o.bottom)) <= 16

    private companion object {
        val SPOTS = listOf(
            0.5 to 0.5, 0.5 to 0.25, 0.5 to 0.75, 0.25 to 0.5, 0.75 to 0.5,
            0.25 to 0.25, 0.75 to 0.25, 0.25 to 0.75, 0.75 to 0.75, 0.5 to 0.1, 0.5 to 0.9, 0.1 to 0.5, 0.9 to 0.5,
        )
    }
}

/**
 * Where this window is in its own picture of [width] x [height]. The picture of a dialog has a border on all sides for
 * its shadow. A keyboard may have an invisible part above it. Null for anything else: better no picture than a shifted one.
 */
internal fun Area.inPicture(width: Int, height: Int, isKeyboard: Boolean): Area? {
    val dx = width - this.width
    val dy = height - this.height
    return when {
        dx < 0 || dy < 0 -> null
        dx == dy -> Area(dx / 2, dy / 2, dx / 2 + this.width, dy / 2 + this.height)
        isKeyboard && dx == 0 -> Area(0, dy, width, height)
        else -> null
    }
}

internal data class Stroke(val x1: Int, val y1: Int, val x2: Int, val y2: Int)

/**
 * Moves a swipe so that it doesn't start in [edges], the strips at the border of [display] where Android itself
 * listens for "back", "home" and the notification shade.
 */
internal fun Stroke.offEdges(display: Area, edges: Area): Stroke {
    val x = x1.coerceIn(edges.left, maxOf(edges.left, edges.right - 1))
    val y = y1.coerceIn(edges.top, maxOf(edges.top, edges.bottom - 1))
    return Stroke(
        x, y,
        (x2 + x - x1).coerceIn(display.left, display.right - 1),
        (y2 + y - y1).coerceIn(display.top, display.bottom - 1),
    )
}
