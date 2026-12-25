package app.tappir.voice

import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Debug builds only: a WAV file (16 kHz, one channel, 16 bit) as if somebody spoke it, at the speed of speech, then silence. */
class WavSound(file: File) : Sound {
    private val samples: ShortArray
    private var at = 0
    private var due = SystemClock.elapsedRealtime()

    init {
        val all = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        // Chunks of four letters and a length: "fmt " says what the sound is, "data" is the sound.
        var place = 12
        var found: ShortArray? = null
        while (found == null) {
            val name = String(all.array(), place, 4, Charsets.US_ASCII)
            val size = all.getInt(place + 4)
            if (name == "fmt ") require(all.getShort(place + 10).toInt() == 1 && all.getInt(place + 12) == RATE && all.getShort(place + 22).toInt() == 16) { "Not 16 kHz, mono, 16 bit" }
            if (name == "data") found = ShortArray(minOf(size, all.limit() - place - 8) / 2) { all.getShort(place + 8 + 2 * it) }
            place += 8 + size + size % 2
        }
        samples = found
    }

    override fun next(): FloatArray? {
        if (at > samples.size + SILENCE) return null
        due += 1_000L * BLOCK / RATE
        SystemClock.sleep((due - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        // Never quite zero, like a real room.
        return FloatArray(BLOCK) { i -> (samples.getOrElse(at + i) { 0 } + (i * 7919 % 5 - 2)) / 32768f }.also { at += BLOCK }
    }

    override fun close() = Unit

    private companion object {
        const val SILENCE = 10 * RATE
    }
}
