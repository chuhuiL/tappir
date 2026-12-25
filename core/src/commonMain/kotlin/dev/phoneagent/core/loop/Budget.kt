package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.TextFiles
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Steps and time of one run. A task that is moving goes on by itself, one that isn't has to ask. */
class Budget(private val limits: Limits, strong: Boolean, private val clock: Clock) {
    enum class Verdict { Go, Ask, Stuck, TooLong }

    private val soft = if (strong) limits.steps else limits.smallSteps
    private val hard = if (strong) limits.hardSteps else limits.smallHardSteps
    private var spokenAt = clock.nowMs()
    private var lastProgress = 0
    private var failed = 0
    private var told = 0

    var steps = 0
        private set

    val sinceProgress: Int get() = steps - lastProgress

    fun step(worked: Boolean, progress: Boolean) {
        steps++
        if (progress) lastProgress = steps
        if (!worked) failed++
    }

    /** An answer or a go-ahead starts the clock again. */
    fun ownerSpoke(goOn: Boolean = false) {
        spokenAt = clock.nowMs()
        if (goOn) lastProgress = steps
    }

    fun verdict(): Verdict = when {
        steps >= hard -> Verdict.TooLong
        failed >= limits.failures || sinceProgress >= limits.stallEnd -> Verdict.Stuck
        (steps >= soft || clock.nowMs() - spokenAt >= limits.workMs) && sinceProgress >= limits.stallWarning -> Verdict.Ask
        else -> Verdict.Go
    }

    /** Steps left at 60 and at 90 percent, each told once. */
    fun warning(): Int? {
        val share = if (steps >= soft * 9 / 10) 2 else if (steps >= soft * 6 / 10) 1 else 0
        if (share <= told || steps >= soft) return null
        told = share
        return soft - steps
    }
}

/** What all tasks of one day have cost, in millionths of a US dollar. */
class Spending(private val files: TextFiles, private val clock: Clock) {
    /** What the owner has allowed for one task beyond the limits. Outlives a pause, not a restart. */
    internal class Allowed(val taskId: String, var taskUpTo: Long = 0, var day: Boolean = false)

    private val lock = Mutex()
    private var allowed = Allowed("")

    internal fun allowed(taskId: String): Allowed = allowed.takeIf { it.taskId == taskId } ?: Allowed(taskId).also { allowed = it }

    suspend fun today(): Long = lock.withLock { read() }

    suspend fun add(microDollars: Long) = lock.withLock {
        if (microDollars > 0) files.write(FILE, "${day()} ${read() + microDollars}")
    }

    private suspend fun read(): Long {
        val (day, sum) = files.read(FILE)?.trim()?.split(" ")?.takeIf { it.size == 2 } ?: return 0
        return if (day == day()) sum.toLongOrNull() ?: 0 else 0
    }

    private fun day() = clock.local().date.toString()

    private companion object { const val FILE = "spending.txt" }
}
