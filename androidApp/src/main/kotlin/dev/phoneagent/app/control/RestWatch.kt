// From OpenPhoneUse, app/src/main/java/com/phoneuse/service/IdleWaiter.kt, revision c178889af0, MIT. Changed.
package dev.phoneagent.app.control

/**
 * Knows how long the screen has been still, from the events Android sends about it.
 *
 * Not every event counts: not those of our own windows, the status bar or the keyboard, and not those of something
 * that has been moving without a break for a while, such as a player's clock or a banner. Waiting for that to stop
 * would mean waiting forever.
 */
internal class RestWatch(private val now: () -> Long) {
    private class Streak(val start: Long, var last: Long)

    private val streaks = HashMap<Triple<Int, String, Int>, Streak>()

    /** Status bar, keyboard and our own windows. */
    @Volatile var ignored: Set<Int> = emptySet()

    /** Grows with every change that counts. */
    @Volatile var changes = 0L
        private set

    @Volatile private var last = Long.MIN_VALUE / 2

    /** Zero or less: nothing has changed for [quietMs]. Otherwise how long to wait before asking again. */
    fun untilQuiet(quietMs: Long): Long = last + quietMs - now()

    /** The agent itself has just touched the phone. What follows takes a moment to show. */
    @Synchronized fun moved() {
        last = now()
        streaks.clear()
    }

    @Synchronized fun event(type: Int, window: Int, className: String) {
        if (type and CHANGES == 0 || window in ignored) return
        val at = now()
        if (type == CONTENT_CHANGED && neverStops(Triple(window, className, type), at)) return
        last = at
        changes++
    }

    private fun neverStops(source: Triple<Int, String, Int>, at: Long): Boolean {
        if (SURFACES.any { source.second.endsWith(it) }) return true
        val streak = streaks[source]
        if (streak == null || at - streak.last > STREAK_GAP_MS) {
            if (streaks.size >= 64) streaks.values.removeAll { at - it.last > STREAK_GAP_MS }
            streaks[source] = Streak(at, at)
            return false
        }
        streak.last = at
        return at - streak.start >= STREAK_MS
    }

    companion object {
        // Values of AccessibilityEvent.TYPE_*, written out so that this class runs in a plain JVM test.
        const val STATE_CHANGED = 0x20
        const val CONTENT_CHANGED = 0x800
        const val SCROLLED = 0x1000
        const val WINDOWS_CHANGED = 0x400000
        private const val CHANGES = STATE_CHANGED or CONTENT_CHANGED or SCROLLED or WINDOWS_CHANGED
        private const val STREAK_GAP_MS = 250L
        private const val STREAK_MS = 800L

        /** Maps, videos and cameras. */
        private val SURFACES = listOf("SurfaceView", "TextureView", "VideoView", "PlayerView", "MapView")
    }
}
