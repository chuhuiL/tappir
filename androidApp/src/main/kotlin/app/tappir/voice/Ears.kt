package app.tappir.voice

import android.os.Process
import android.util.Log
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/** Runs a [Listener] on a thread of its own, one source of sound at a time. The small model stays loaded in between. */
class Ears(private val engine: Engine, private val scribe: () -> Scribe?) {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "ear").apply { isDaemon = true } }
    private val orders = ConcurrentLinkedQueue<(Listener) -> Unit>()
    /** On [thread] only. */
    private var spotter: Spotter? = null

    @Volatile var duty = Duty.Nothing

    /** Done before the next block of sound. */
    fun order(what: (Listener) -> Unit) { orders += what }

    class Ear {
        @Volatile internal var on = true
        @Volatile internal var sound: Sound? = null

        fun stop() {
            on = false
            (sound as? Microphone)?.hush()
        }
    }

    /** All three are called on the listening thread. [ended] says whether the source failed at once. */
    fun open(sound: () -> Sound, caught: (Caught) -> Unit, ended: (Boolean) -> Unit): Ear {
        val ear = Ear()
        thread.execute {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            var any = false
            try {
                val listener = Listener(spotter ?: engine.spotter().also { spotter = it }, scribe)
                sound().use { from ->
                    ear.sound = from
                    while (ear.on) {
                        val block = from.next() ?: break
                        any = true
                        while (true) (orders.poll() ?: break)(listener)
                        listener.hear(block, duty)?.let(caught)
                    }
                }
                listener.close()
            } catch (e: RuntimeException) {
                // No microphone, or not for us. The message of an AudioRecord says nothing about what was heard.
                Log.w("Ears", "Can't listen: ${e.javaClass.simpleName}")
            }
            ear.sound = null
            if (ear.on) ended(!any)
        }
        return ear
    }
}
