package app.tappir.voice

import android.os.Process
import android.util.Log
import java.util.concurrent.Executors

/** Runs a [Listener] on a thread of its own, one source of sound at a time. The small model stays loaded in between. */
class Ears(private val engine: Engine, private val scribe: () -> Scribe?) {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "ear").apply { isDaemon = true } }
    /** On [thread] only. */
    private var spotter: Spotter? = null

    /** Followed from the next block of sound on. */
    @Volatile var order = Order(0, Duty.Nothing)

    class Ear {
        @Volatile internal var on = true
        @Volatile internal var sound: Sound? = null

        fun stop() {
            on = false
            (sound as? Microphone)?.hush()
        }
    }

    /**
     * All three are called on the listening thread. [caught] gets the number of the order under which it was heard. [ended]
     * is called when the sound stops although nobody asked for that, and says whether it never began.
     */
    fun open(sound: () -> Sound, caught: (Int, Caught) -> Unit, ended: (Boolean) -> Unit): Ear {
        val ear = Ear()
        thread.execute {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            var any = false
            var listener: Listener? = null
            try {
                listener = Listener(spotter ?: engine.spotter().also { spotter = it }, scribe)
                sound().use { from ->
                    ear.sound = from
                    while (ear.on) {
                        val block = from.next() ?: break
                        any = true
                        val now = order
                        listener.hear(block, now)?.let { caught(now.number, it) }
                    }
                }
            } catch (e: RuntimeException) {
                // No microphone, or not for us. The message of an AudioRecord says nothing about what was heard.
                Log.w("Ears", "Can't listen: ${e.javaClass.simpleName}")
            } finally {
                listener?.close() // Gives the big model back.
                ear.sound = null
            }
            if (ear.on) ended(!any)
        }
        return ear
    }
}
