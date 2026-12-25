package app.tappir.voice

/** What to listen for right now. */
enum class Duty { Name, Stop, Nothing }

/** What the listening thread has to do. A new [number] voids everything that was begun under the old one, see [Talk]. */
data class Order(val number: Int, val duty: Duty, /** Write down what is said from now on, without a wake word. */ val write: Boolean = false)

/** What was noticed in the newest block of sound. */
sealed interface Caught {
    /** The wake word. What follows it is already being written down. */
    data object Name : Caught
    data class Words(val text: String, val level: Float) : Caught
    /** [sure] is false when the big model did not find the wake word: maybe nobody called us. */
    data class Said(val text: String, val sure: Boolean = true) : Caught
    /** Nobody spoke, or it was not meant for us. */
    data object Nobody : Caught
    /** The big model took too long to load. */
    data object NotReady : Caught
    data object Stop : Caught
}

/**
 * Turns running sound into what was meant for us. Counts blocks and never looks at a clock, so a file gives the same
 * result as the microphone. One thread only.
 */
class Listener(private val spotter: Spotter, /** Null while the big model is still being loaded. */ private val scribe: () -> Scribe?) {
    private val room = Room()
    private val gate = Gate(room)
    private val ring = Ring(BEFORE)
    private var awake = false
    private var sentence: Sentence? = null
    private var stop: StopCheck? = null

    private var number: Int? = null

    fun hear(sound: FloatArray, order: Order): Caught? {
        if (order.number != number) {
            number = order.number
            drop()
            if (order.write) sentence = Sentence(room, scribe, emptyList(), named = false)
        }
        return hear(sound, order.duty)
    }

    private fun drop() {
        sentence?.close()
        sentence = null
        stop = stop?.close()
        sleep()
    }

    private fun hear(sound: FloatArray, duty: Duty): Caught? {
        val db = loudness(sound)
        room.hear(db)
        val lets = gate.lets(db)
        ring.add(sound)

        sentence?.let { now ->
            val caught = now.hear(sound, db)
            if (caught !is Caught.Words) {
                now.close()
                sentence = null
                sleep()
            }
            return caught
        }
        if (duty != Duty.Stop) stop = stop?.close()
        stop?.let { check ->
            val answer = check.hear(sound, db) ?: return null
            stop = check.close()
            sleep()
            return if (answer) Caught.Stop else null
        }
        if (!lets || duty == Duty.Nothing) {
            sleep()
            return null
        }
        // The gate opens a little late. What it kept back belongs to the word.
        val news = if (awake) listOf(sound) else ring.last(LEAD)
        awake = true
        for (part in news) when (spotter.hear(part)) {
            Word.Name -> {
                if (duty == Duty.Stop) {
                    // "Hey Tappir, stop": the small model has lost the thread after the name. Wait for what follows.
                    stop = StopCheck(room, scribe, ring.last(BEFORE), named = true)
                    return null
                }
                sentence = Sentence(room, scribe, ring.last(BEFORE), named = true)
                sleep()
                return Caught.Name
            }
            Word.Stop -> if (duty == Duty.Stop) {
                stop = StopCheck(room, scribe, ring.last(StopCheck.LONGEST), named = false)
                return null
            }
            null -> Unit
        }
        return null
    }

    fun close() {
        drop()
        ring.clear()
    }

    private fun sleep() {
        if (awake) spotter.forget()
        awake = false
    }

    private companion object {
        /** In blocks. The wake word takes about a second, and the model notices it up to half a second later. */
        const val BEFORE = 22
        const val LEAD = 5
    }
}

/** One sentence, from the first word to the pause after the last. */
private class Sentence(room: Room, private val scribe: () -> Scribe?, before: List<FloatArray>, /** It began with the wake word. */ private val named: Boolean) {
    private val pause = Pause(room)
    /** Sound that nobody has written down yet. */
    private val waiting = ArrayDeque(before)
    private var writer: Scribe? = null
    private var text: Written? = null
    /** Where the wake word ended, in seconds from the first sound of [before]. */
    private val called = before.size * BLOCK / RATE.toFloat()
    /** Nothing that is said after this belongs to the sentence, also when nobody has written it down yet. */
    private var over = false
    private var blocks = 0
    private var late = 0

    fun hear(sound: FloatArray, db: Float): Caught {
        if (!over) waiting.addLast(sound)
        write()
        if (over && writer == null && ++late > LOADING) return Caught.NotReady
        if (!over) when (pause.hear(db, text?.let(::meant))) {
            Pause.Turn.Going -> if (++blocks > LONGEST) over = true
            Pause.Turn.Over -> over = true
            Pause.Turn.Nobody -> return Caught.Nobody
        }
        val now = writer
        if (!over || now == null) return Caught.Words(text?.let(::meant).orEmpty(), ((db - LOW) / (HIGH - LOW)).coerceIn(0f, 1f))
        val all = now.end()
        val said = meant(all)
        return if (said.isEmpty()) Caught.Nobody else Caught.Said(said, sure = !named || afterName(all.text)?.sure == true)
    }

    private fun write() {
        val writer = writer ?: scribe()?.also { writer = it } ?: return
        while (true) text = writer.hear(waiting.removeFirstOrNull() ?: return)
    }

    /** The wake word is cut off by what is written, or else by the time. */
    private fun meant(all: Written) = if (!named) tidy(all.text) else afterName(all.text)?.said ?: tidy(all.after(called))

    fun close() { writer?.close() }

    private companion object {
        /** Blocks: half a minute. */
        const val LONGEST = 300
        /** Blocks that the finished sentence waits for the big model. After ten seconds nobody expects an answer any more. */
        const val LOADING = 100
        /** Loudness of a whisper and of a loud voice near the phone, see [loudness]. */
        const val LOW = -65f
        const val HIGH = -30f
    }
}

/**
 * Was it really a "stop", said to us? Only when it stands alone: a quiet moment before and after it. "停车场在哪" and
 * "he stopped the car" go on. A stop that is missed costs little, because the red button is always there; one that was
 * never said would cut off a task.
 */
private class StopCheck(private val room: Room, private val scribe: () -> Scribe?, before: List<FloatArray>, private val named: Boolean) {
    private val sound = ArrayDeque(before)
    private var blocks = 0

    /** Null while more sound is needed. */
    fun hear(new: FloatArray, db: Float): Boolean? {
        sound.addLast(new)
        if (++blocks < if (named) AFTER_NAME else AFTER) return null
        val writer = scribe() ?: return !named && aloneByLoudness()
        return writer.use { w ->
            sound.forEach(w::hear)
            isStop(w.end().text)
        }
    }

    /** Without the big model only the loudness can tell. */
    private fun aloneByLoudness(): Boolean {
        val loud = sound.map { loudness(it) > room.level + 8 }
        val last = loud.lastIndexOf(true)
        if (last < 0 || loud.size - 1 - last < 3) return false
        var first = last
        while (first > 0 && (loud[first - 1] || (first > 1 && loud[first - 2]))) first--
        return first >= 2 && last - first < 10
    }

    fun close(): StopCheck? = null

    companion object {
        /** Blocks. */
        const val LONGEST = 16
        private const val AFTER = 5
        private const val AFTER_NAME = 14
    }
}
