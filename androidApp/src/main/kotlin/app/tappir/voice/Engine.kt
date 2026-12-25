package app.tappir.voice

/** Everything here works on one channel with 16,000 samples a second, in blocks of a tenth of a second. */
const val RATE = 16_000
const val BLOCK = RATE / 10

/** Where the sound comes from: the microphone, or a file in debug builds. */
interface Sound : AutoCloseable {
    /** Waits for the next [BLOCK] samples, each from -1 to 1. Null when there won't be any more. */
    fun next(): FloatArray?
}

/** Finds a few fixed words in running sound. So cheap that it can run all day. */
interface Spotter : AutoCloseable {
    /** The word that just ended, or null. */
    fun hear(sound: FloatArray): Word?

    /** What was heard so far does not belong to what comes next. */
    fun forget()
}

enum class Word { Name, Stop }

/** Writes one sentence down. */
interface Scribe : AutoCloseable {
    /** Everything understood so far. */
    fun hear(sound: FloatArray): Written

    /** No more sound will come. The whole sentence, with its last words. */
    fun end(): Written
}

/** [pieces] are parts of words. [times] says when each was spoken, in seconds from the first sound. */
class Written(val text: String, private val pieces: List<String> = listOf(text), private val times: List<Float> = listOf(0f)) {
    fun after(second: Float): String = pieces.zip(times).filter { it.second > second }.joinToString("") { it.first }
}

/** Loaded once and used for many sentences. */
interface Scribes : AutoCloseable {
    fun start(): Scribe
}

/** The two models. An interface, so that the rules around them can be tested without them. */
interface Engine {
    fun spotter(): Spotter

    /** Takes seconds and about 300 MB of memory. */
    fun scribes(): Scribes
}
