package app.tappir.voice

import kotlin.math.log10
import kotlin.math.max

/**
 * Loudness of a block in dB below the loudest possible. Rumble from a pocket or a car hardly counts, because only the
 * change from sample to sample is measured.
 */
fun loudness(sound: FloatArray): Float {
    var sum = 0.0
    var last = sound.firstOrNull() ?: return QUIETEST
    for (x in sound) {
        val d = x - 0.95f * last
        sum += d * d
        last = x
    }
    return max(QUIETEST, (10 * log10(sum / sound.size + 1e-12)).toFloat())
}

const val QUIETEST = -90f

/** Follows how loud the room is without anybody speaking: down at once, up slowly. */
class Room {
    var level = -50f
        private set

    fun hear(db: Float) {
        level = if (db < level) db else minOf(db, level + RISE)
    }

    private companion object {
        /** dB per block. After ten seconds of steady music the music is the room. */
        const val RISE = 0.1f
    }
}

/**
 * Keeps silence away from the keyword model: a quiet room costs a few multiplications a second. It opens at the first
 * louder block and stays open for a while, because the model answers late.
 */
class Gate(private val room: Room) {
    private var left = 0

    fun lets(db: Float): Boolean {
        if (db > room.level + STEP) left = HOLD else if (left > 0) left--
        return left > 0
    }

    private companion object {
        const val STEP = 4f
        /** Blocks. */
        const val HOLD = 12
    }
}

/** The newest sound, so that nothing is lost that was said before we knew it was meant for us. Lives in memory only. */
class Ring(private val blocks: Int) {
    private val kept = ArrayDeque<FloatArray>()

    fun add(sound: FloatArray) {
        kept.addLast(sound)
        if (kept.size > blocks) kept.removeFirst()
    }

    fun last(blocks: Int): List<FloatArray> = kept.takeLast(blocks)

    fun clear() = kept.clear()
}
