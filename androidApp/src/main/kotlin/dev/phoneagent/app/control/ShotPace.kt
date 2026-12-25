package dev.phoneagent.app.control

/**
 * Android refuses a second screenshot that comes too soon: within a second on Android 11, a third of a second since
 * Android 12. A refused call doesn't restart the clock, one that fails for another reason does.
 */
internal class ShotPace(sdk: Int) {
    val gapMs: Long = if (sdk <= 30) 1010 else 340
    private var last = Long.MIN_VALUE / 2

    fun waitMs(now: Long): Long = (last + gapMs - now).coerceAtLeast(0)

    fun taken(now: Long) {
        last = now
    }
}
