package dev.phoneagent.app.shell

import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Settings
import dev.phoneagent.core.contract.SettingsStore
import dev.phoneagent.core.contract.TextFiles
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class PhoneSettings(private val files: TextFiles, private val keys: KeyBox) : SettingsStore {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    // Read at once: the first screen depends on it, and the file is tiny.
    private val current = MutableStateFlow(runBlocking { load() })
    override val settings = current.asStateFlow()

    override suspend fun update(change: (Settings) -> Settings) = lock.withLock {
        val old = current.value
        val new = change(old)
        files.write(FILE, json.encodeToString(Settings.serializer(), new))
        current.value = new
        // A removed model takes its key with it.
        val gone = old.brains.map { it.id } - new.brains.map { it.id }.toSet()
        withContext(Dispatchers.IO) { gone.forEach { keys.write(it, null) } }
    }

    /** Counts up with every change of a key. The settings themselves don't show it. */
    val keyChanges = MutableStateFlow(0)

    override suspend fun setKey(brainId: String, key: String?) {
        withContext(Dispatchers.IO) { keys.write(brainId, key) }
        keyChanges.update { it + 1 }
    }

    override fun hasKey(brainId: String): Boolean = keys.has(brainId)

    /** For the model part only. Null too when the key would cross the internet unencrypted. */
    fun keyFor(setup: BrainSetup): String? {
        if (!safeToSendKey(setup.baseUrl)) return null
        val had = keys.has(setup.id)
        return keys.read(setup.id) ?: null.also { if (had) keyChanges.update { it + 1 } }
    }

    private suspend fun load(): Settings {
        val text = files.read(FILE) ?: return Settings()
        return try {
            json.decodeFromString(Settings.serializer(), text)
        } catch (_: SerializationException) {
            Settings()
        }
    }

    private companion object {
        const val FILE = "settings.json"
    }
}

/** What [PhoneSettings] needs from the key store. */
interface KeyBox {
    fun has(brainId: String): Boolean

    /** Null removes it. */
    fun write(brainId: String, key: String?)

    fun read(brainId: String): String?
}

/** https anywhere; plain http only on this phone, at home or in a private network, where people run their own models. */
fun safeToSendKey(baseUrl: String): Boolean {
    val uri = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return false
    val host = uri.host?.lowercase()?.trim('[', ']') ?: return false
    return when (uri.scheme?.lowercase()) {
        "https" -> true
        "http" -> host == "localhost" || host == "::1" || host.endsWith(".local") || host.endsWith(".lan") ||
            isPrivateV4(host) || (':' in host && (host.startsWith("fd") || host.startsWith("fe80")))
        else -> false
    }
}

private fun isPrivateV4(host: String): Boolean {
    val parts = host.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
    if (parts.size != 4) return false
    val (a, b) = parts
    // 100.64.0.0/10 is what Tailscale hands out.
    return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254) || (a == 100 && b in 64..127)
}
