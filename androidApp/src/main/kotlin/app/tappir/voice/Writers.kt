package app.tappir.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Holds the big model while it may be needed soon, and gives its 300 MB back when it isn't. */
class Writers(private val engine: Engine, private val scope: CoroutineScope) {
    @Volatile private var loaded: Scribes? = null
    private val lock = Any()
    private var loading: Job? = null
    private var leaving: Job? = null

    /** Null until it is loaded. From the listening thread. */
    fun start(): Scribe? = synchronized(lock) { loaded?.start()?.let(::Lent) }

    /** Main thread. */
    fun want(soon: Boolean) {
        if (soon) {
            leaving?.cancel()
            leaving = null
            if (loaded == null && loading?.isActive != true) loading = scope.launch(Dispatchers.Default) {
                val new = engine.scribes()
                synchronized(lock) { loaded = new }
            }
        } else if (leaving == null) leaving = scope.launch(Dispatchers.Default) {
            delay(STAY_MS)
            drop()
        }
    }

    private suspend fun drop() {
        loading?.join()
        // Not while a sentence is being written.
        while (true) {
            synchronized(lock) {
                if (lent == 0) {
                    loaded?.close()
                    loaded = null
                    return
                }
            }
            delay(1_000)
        }
    }

    private var lent = 0

    private inner class Lent(private val scribe: Scribe) : Scribe by scribe {
        init { lent++ }
        override fun close() {
            synchronized(lock) {
                scribe.close()
                lent--
            }
        }
    }

    private companion object {
        /** Loading again costs more than keeping it for a while. */
        const val STAY_MS = 60_000L
    }
}
