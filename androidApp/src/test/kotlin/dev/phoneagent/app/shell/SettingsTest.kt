package dev.phoneagent.app.shell

import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Settings
import dev.phoneagent.core.contract.TextFiles
import dev.phoneagent.core.contract.Wire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class SettingsTest {
    private class Memory(val files: MutableMap<String, String> = mutableMapOf()) : TextFiles {
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun delete(name: String) { files.remove(name) }
        override suspend fun names(folder: String) = emptyList<String>()
    }

    private class Box(val keys: MutableMap<String, String> = mutableMapOf()) : KeyBox {
        override fun has(brainId: String) = brainId in keys
        override fun write(brainId: String, key: String?) { if (key == null) keys.remove(brainId) else keys[brainId] = key }
        override fun read(brainId: String) = keys[brainId]
    }

    private fun brain(id: String, url: String = "https://api.example.com/v1") = BrainSetup(id, id, Wire.ChatCompletions, url, "m")

    @Test fun survivesARestartAndNeverWritesTheKeyToTheFile() = runBlocking {
        val files = Memory()
        val keys = Box()
        val first = PhoneSettings(files, keys)
        first.update { it.copy(brainId = "a", brains = listOf(brain("a")), setupDone = true) }
        first.setKey("a", "sk-secret")
        assertFalse(files.files.values.any { "sk-secret" in it })

        val second = PhoneSettings(files, keys)
        assertEquals(first.settings.value, second.settings.value)
        assertTrue(second.hasKey("a"))
        assertEquals("sk-secret", second.keyFor(brain("a")))
    }

    @Test fun aBrokenOrNewerFileDoesNotStopTheApp() {
        assertEquals(Settings(), PhoneSettings(Memory(mutableMapOf("settings.json" to "{\"brains\": [")), Box()).settings.value)
        val newer = Memory(mutableMapOf("settings.json" to """{"setupDone":true,"lang":"Fr","later":{"x":1}}"""))
        assertEquals(Settings(setupDone = true), PhoneSettings(newer, Box()).settings.value)
    }

    @Test fun aRemovedModelTakesItsKeyWithIt() = runBlocking {
        val keys = Box(mutableMapOf("a" to "1", "b" to "2"))
        val settings = PhoneSettings(Memory(), keys)
        settings.update { it.copy(brains = listOf(brain("a"), brain("b"))) }
        settings.update { it.copy(brains = listOf(brain("b"))) }
        assertEquals(setOf("b"), keys.keys.keys)
    }

    @Test fun aKeyNeverCrossesTheInternetInTheClear() {
        val settings = PhoneSettings(Memory(), Box(mutableMapOf("a" to "sk")))
        assertNull(settings.keyFor(brain("a", "http://api.example.com/v1")))
        assertEquals("sk", settings.keyFor(brain("a", "http://192.168.1.20:11434/v1")))

        for (ok in listOf("https://a.b", "http://localhost:1", "http://127.0.0.1", "http://10.0.2.2:11434", "http://172.31.0.1", "http://100.100.1.1", "http://nas.local", "http://[::1]:80", "http://[fd12::1]", " https://a.b "))
            assertTrue(safeToSendKey(ok), ok)
        for (bad in listOf("http://8.8.8.8", "http://172.32.0.1", "http://192.169.0.1", "http://10.example.com", "http://192.168.1.1.evil.com", "http://localhost.evil.com", "http://192.168.1.1@evil.com", "ftp://10.0.0.1", "api.example.com", "", "http://"))
            assertFalse(safeToSendKey(bad), bad)
    }
}
