package dev.phoneagent.core.features

import dev.phoneagent.core.contract.Detail
import dev.phoneagent.core.contract.DetailsStore
import dev.phoneagent.core.contract.TextFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** 我的资料: one small file, private to the app. Call [load] once at start; [save] and [delete] do it if needed. */
class MyDetails(private val files: TextFiles) : DetailsStore {
    private val state = MutableStateFlow<List<Detail>>(emptyList())
    override val all: StateFlow<List<Detail>> = state.asStateFlow()

    private val lock = Mutex()
    private var loaded = false

    suspend fun load() = lock.withLock { loadOnce() }

    private suspend fun loadOnce() {
        if (loaded) return
        val text = files.read(FILE)
        if (!text.isNullOrBlank()) {
            try {
                state.value = json.decodeFromString(LIST, text)
            } catch (_: SerializationException) {
                // Don't write over what the owner once typed in. A person can still read the copy.
                files.write("$FILE.broken", text)
            }
        }
        loaded = true
    }

    /** A detail with a known id is replaced and keeps its place in the list. An empty id gets a new one. */
    override suspend fun save(detail: Detail) = change { list ->
        val id = detail.id.ifBlank { generateSequence(1) { it + 1 }.map { "d$it" }.first { new -> list.none { it.id == new } } }
        val clean = detail.copy(id = id, label = detail.label.trim(), value = detail.value.trim(), group = detail.group.trim())
        if (list.any { it.id == id }) list.map { if (it.id == id) clean else it } else list + clean
    }

    override suspend fun delete(id: String) = change { list -> list.filterNot { it.id == id } }

    private suspend fun change(what: (List<Detail>) -> List<Detail>) = lock.withLock {
        loadOnce()
        val next = what(state.value)
        files.write(FILE, json.encodeToString(LIST, next))
        state.value = next
    }

    private companion object {
        const val FILE = "details.json"
        val LIST = ListSerializer(Detail.serializer())
        val json = Json { ignoreUnknownKeys = true }
    }
}
