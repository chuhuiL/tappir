package dev.phoneagent.ui

import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.TextFiles
import dev.phoneagent.core.contract.Usage
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PastTasksTest {
    private var now = 1_000L
    private val clock = object : Clock { override fun nowMs() = now }
    private val ports = FakePorts()
    private val state = ports.agent.state as MutableStateFlow
    private val files = MemoryFiles()
    private fun watch() = PastTasks(ports.agent, CoroutineScope(Dispatchers.Unconfined), files, clock)

    private fun finish(id: String?, text: String) { state.value = AgentState(Phase.Finished, id, "说的话", ending = Ending.Done(text), usage = Usage(calls = 2, microDollars = 5000)) }

    @Test
    fun aTaskIsKeptOnceWithItsTimeAndIsThereAfterARestart() {
        val past = watch()
        state.value = AgentState(Phase.Thinking, "a", "说的话")
        now += 12_500
        state.value = state.value.copy(phase = Phase.Asking)
        now += 1_000
        finish("a", "好了")
        state.value = state.value.copy(canSave = true)
        assertEquals(listOf(PastTask("说的话", "好了", Outcome.Done, 14_500, 13, 0, 5000, true)), past.all.value)
        assertEquals(past.all.value, watch().all.value)
    }

    @Test
    fun theClockStartsAgainWithEveryTaskEvenWithoutAnId() {
        val past = watch()
        state.value = AgentState(Phase.Acting, null, "一")
        now += 5_000
        finish(null, "1")
        state.value = AgentState(Phase.Acting, null, "二")
        now += 2_000
        finish(null, "2")
        assertEquals(listOf(2, 5), past.all.value.map { it.seconds })
    }

    @Test
    fun aTaskWhoseStartWasMissedHasNoTime() {
        val past = watch()
        finish("x", "好了")
        assertNull(past.all.value.single().seconds)
    }

    @Test
    fun aDamagedFileCostsOnlyTheList() {
        files.files[PastTasks.FILE] = """[{"said":"a"""
        assertEquals(emptyList(), watch().all.value)
    }

    @Test
    fun clearingRemovesTheFile() {
        val past = watch()
        finish("a", "好了")
        past.clear()
        assertEquals(emptyList(), past.all.value)
        assertEquals(emptyMap(), files.files)
    }

    /** The watcher shares its scope with the whole app. A full phone may cost the list, never the rest. */
    @Test
    fun filesThatFailDoNotEndTheWatch() {
        val broken = object : TextFiles {
            override suspend fun read(name: String): String? = error("unreadable")
            override suspend fun write(name: String, text: String): Unit = error("no space left on device")
            override suspend fun delete(name: String): Unit = error("read-only")
            override suspend fun names(folder: String): List<String> = emptyList()
        }
        val trouble = mutableListOf<Throwable>()
        val scope = CoroutineScope(Dispatchers.Unconfined + CoroutineExceptionHandler { _, e -> trouble += e })
        val past = PastTasks(ports.agent, scope, broken, clock)
        finish("a", "1")
        finish("b", "2")
        assertEquals(listOf("2", "1"), past.all.value.map { it.result })
        past.clear()
        assertEquals(emptyList(), trouble)
    }
}
