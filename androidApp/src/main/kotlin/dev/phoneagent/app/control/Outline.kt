package dev.phoneagent.app.control

import kotlin.math.abs

/**
 * A tiny grey copy of the screen. Before a touch by coordinates it answers one question: does the place still look the
 * way it did when the model chose it?
 */
internal class Outline(val width: Int, val height: Int, private val grey: ByteArray) {
    /** What Android gives for a page that must not be photographed. A dark design is rarely this black. */
    val black: Boolean get() = grey.count { it in 0..BLACK } * 10 >= grey.size * 8

    /** [x] and [y] are fractions of the display. False also when there is nothing but black: that proves nothing. */
    fun sameAround(other: Outline, x: Double, y: Double): Boolean {
        if (width != other.width || height != other.height) return false
        val cx = (x * width).toInt().coerceIn(0, width - 1)
        val cy = (y * height).toInt().coerceIn(0, height - 1)
        var cells = 0
        var changed = 0
        var lit = 0
        for (row in maxOf(0, cy - REACH)..minOf(height - 1, cy + REACH)) {
            for (col in maxOf(0, cx - REACH)..minOf(width - 1, cx + REACH)) {
                val i = row * width + col
                cells++
                if (grey[i] !in 0..BLACK) lit++
                if (abs((grey[i].toInt() and 255) - (other.grey[i].toInt() and 255)) > STEP) changed++
            }
        }
        // A blinking cursor or a badge may change, a moved row may not.
        return lit > 0 && changed * 8 <= cells
    }

    companion object {
        /** Cells across the display. One cell is about 5 dp. */
        const val WIDTH = 90
        private const val REACH = 4
        private const val STEP = 20
        private const val BLACK = 2
    }
}
