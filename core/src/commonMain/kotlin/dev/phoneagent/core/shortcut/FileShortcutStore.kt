package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutStore
import dev.phoneagent.core.contract.TextFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * One small file per shortcut, so that a damaged one can't take the others with it. Built-in shortcuts have no file
 * until the owner changes one; a deleted one leaves a mark, or it would be back after the next start.
 *
 * Call [load] once at the start, and again when the language of [builtIns] changes.
 */
class FileShortcutStore(
    private val files: TextFiles,
    private val builtIns: () -> List<Shortcut> = { emptyList() },
    private val folder: String = "shortcuts",
) : ShortcutStore {
    private val list = MutableStateFlow(builtIns())
    private val writing = Mutex()

    /** The owner's own, the newest first, then the built-in ones. */
    override val all: StateFlow<List<Shortcut>> = list.asStateFlow()

    /** Files that could not be read. They stay where they are; a newer version may understand them. */
    var damaged: List<String> = emptyList()
        private set

    suspend fun load() = writing.withLock {
        val names = files.names(folder)
        val broken = mutableListOf<String>()
        val saved = names.filter { it.endsWith(FILE) }.mapNotNull { name ->
            val read = files.read("$folder/$name")?.let { text ->
                try { json.decodeFromString(Saved.serializer(), text) } catch (_: IllegalArgumentException) { null }
            }
            read?.takeIf { it.shortcut.id + FILE == name } ?: null.also { broken += name }
        }
        damaged = broken
        list.value = ordered(saved, names.filter { it.endsWith(GONE) }.map { it.removeSuffix(GONE) }.toSet())
    }

    override fun get(id: String): Shortcut? = list.value.firstOrNull { it.id == id }

    override suspend fun save(shortcut: Shortcut) = writing.withLock {
        require(isSafe(shortcut.id)) { "Not a shortcut id" }
        val saved = Saved(places[shortcut.id] ?: ((places.values.maxOrNull() ?: 0) + 1), shortcut)
        files.write("$folder/${shortcut.id}$FILE", json.encodeToString(Saved.serializer(), saved))
        files.delete("$folder/${shortcut.id}$GONE")
        list.value = ordered(kept.values.filter { it.shortcut.id != shortcut.id } + saved, gone - shortcut.id)
    }

    override suspend fun delete(id: String) = writing.withLock {
        if (!isSafe(id)) return@withLock
        // The mark first: a crash in between must not bring a deleted built-in back.
        val isBuiltIn = builtIns().any { it.id == id }
        if (isBuiltIn) files.write("$folder/$id$GONE", "")
        files.delete("$folder/$id$FILE")
        list.value = ordered(kept.values.filter { it.shortcut.id != id }, if (isBuiltIn) gone + id else gone)
    }

    /** Brings back the built-in shortcuts that were deleted. */
    suspend fun restoreBuiltIns() = writing.withLock {
        for (id in gone) files.delete("$folder/$id$GONE")
        list.value = ordered(kept.values.toList(), emptySet())
    }

    private var kept: Map<String, Saved> = emptyMap()
    private var gone: Set<String> = emptySet()
    private val places: Map<String, Long> get() = kept.mapValues { it.value.place }

    private fun ordered(saved: List<Saved>, removed: Set<String>): List<Shortcut> {
        kept = saved.associateBy { it.shortcut.id }
        gone = removed
        val built = builtIns()
        val ids = built.map { it.id }.toSet()
        val own = saved.filter { it.shortcut.id !in ids }.sortedByDescending { it.place }.map { it.shortcut }
        return own + built.filter { it.id !in removed }.map { fresh -> kept[fresh.id]?.shortcut?.let { inThisLanguage(it, fresh) } ?: fresh }
    }

    /**
     * Every run writes a file, so a built-in that was only used, not changed, has to follow the language of the phone.
     * Its schedule and the owner's values stay. The way through the menus is learned again: their words changed too.
     */
    private fun inThisLanguage(saved: Shortcut, fresh: Shortcut): Shortcut {
        val before = BuiltInShortcuts.all(saved.lang).firstOrNull { it.id == saved.id }
        if (saved.lang == fresh.lang || before == null || saved.name != before.name || saved.sentence != before.sentence || saved.blanks.size != fresh.blanks.size) return saved.copy(origin = Origin.BuiltIn)
        return fresh.copy(triggers = saved.triggers, blanks = fresh.blanks.mapIndexed { i, b -> if (saved.blanks[i].usual == before.blanks[i].usual) b else b.copy(usual = saved.blanks[i].usual) })
    }

    /** [place] grows with every new shortcut and keeps the order. */
    @kotlinx.serialization.Serializable
    private class Saved(val place: Long, val shortcut: Shortcut)

    private companion object {
        const val FILE = ".json"
        const val GONE = ".gone"
        val json = Json { classDiscriminator = "do"; ignoreUnknownKeys = true }

        /** The id becomes a file name, so it must not be able to leave the folder. */
        fun isSafe(id: String) = id.length in 1..64 && id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
    }
}
