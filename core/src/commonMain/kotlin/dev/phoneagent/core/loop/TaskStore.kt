package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.TextFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Keeps the running task on disk, so that a crash, a dead battery or a killed app doesn't lose it.
 * Records contain what was typed, so they are deleted when the task ends.
 */
class TaskStore(private val files: TextFiles, private val clock: Clock) {
    @Serializable
    data class Saved(val savedAtMs: Long, val task: TaskRecord)

    private val json = Json { classDiscriminator = "do"; ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val closed = mutableSetOf<String>()

    /** A late save of a task that has ended is ignored. */
    suspend fun save(task: TaskRecord) = lock.withLock {
        if (task.id !in closed) quietly { files.write(path(task.id), json.encodeToString(Saved(clock.nowMs(), task))) }
    }

    suspend fun delete(id: String) = lock.withLock {
        closed += id
        quietly { files.delete(path(id)) }
        Unit
    }

    /** The newest task that did not end, at most a day old. Everything else is cleared away. */
    suspend fun unfinished(): Saved? = lock.withLock {
        val found = quietly { files.names(FOLDER) }.orEmpty().filter { it.endsWith(".json") }.map { name ->
            name to quietly { files.read("$FOLDER/$name")?.let { json.decodeFromString<Saved>(it) } }
        }
        val best = found.mapNotNull { it.second }.filter { it.task.id !in closed && clock.nowMs() - it.savedAtMs < DAY_MS }.maxByOrNull { it.savedAtMs }
        for ((name, saved) in found) if (saved == null || saved != best) quietly { files.delete("$FOLDER/$name") }
        best
    }

    private fun path(id: String) = "$FOLDER/$id.json"

    private companion object {
        const val FOLDER = "tasks"
        const val DAY_MS = 24 * 60 * 60_000L
    }
}

/** For bookkeeping. A full disk or a broken file must not end the owner's task. */
internal suspend fun <T> quietly(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
