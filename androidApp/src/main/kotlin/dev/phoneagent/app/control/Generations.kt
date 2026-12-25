package dev.phoneagent.app.control

/** Decides whether a move may still reach the phone. Every stop makes everything approved before it worthless. */
internal class Generations {
    private var newest = Long.MIN_VALUE
    private var stopped = Long.MIN_VALUE

    /** False: too late, drop it. */
    @Synchronized fun enter(generation: Long): Boolean {
        if (generation <= stopped || generation < newest) return false
        newest = generation
        return true
    }

    @Synchronized fun alive(generation: Long): Boolean = generation > stopped && generation >= newest

    @Synchronized fun stop() {
        stopped = newest
    }
}
