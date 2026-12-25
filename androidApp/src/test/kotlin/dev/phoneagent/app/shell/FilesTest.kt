package dev.phoneagent.app.shell

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking

class FilesTest {
    private val root: File = Files.createTempDirectory("shell").toFile()
    private val files = FolderFiles(root)

    @AfterTest fun clean() { root.deleteRecursively() }

    @Test fun keepsTextInFolders() = runBlocking {
        files.write("shortcuts/a.json", "睡前 🌙")
        files.write("shortcuts/a.json", "起床")
        files.write("shortcuts/b.json", "2")
        files.write("settings.json", "{}")
        assertEquals("起床", files.read("shortcuts/a.json"))
        assertEquals(listOf("a.json", "b.json"), files.names("shortcuts"))
        files.delete("shortcuts/a.json")
        assertNull(files.read("shortcuts/a.json"))
        assertEquals(emptyList(), files.names("nothing"))
    }

    @Test fun aNameCannotLeaveTheFolder() = runBlocking {
        for (name in listOf("../keys", "a/../../keys", "/etc/passwd", "a//b", "..\\keys", "", ".")) {
            assertFailsWith<IllegalArgumentException>(name) { files.write(name, "x") }
            assertFailsWith<IllegalArgumentException>(name) { files.read(name) }
        }
    }

    @Test fun aWriteThatWasCutOffLeavesTheOldText() = runBlocking {
        files.write("task.json", "old")
        File(root, "task.json.half").writeText("ne")
        assertEquals("old", files.read("task.json"))
        files.write("shortcuts/a.json", "1")
        File(root, "shortcuts/b.json.half").writeText("{")
        assertEquals(listOf("a.json"), files.names("shortcuts"))
        files.write("task.json", "new")
        assertEquals("new", files.read("task.json"))
        assertFalse(File(root, "task.json.half").exists())
    }

    @Test fun manyWritersNeverMixTheirText() = runBlocking {
        val texts = (1..40).map { "$it".repeat(5_000) }
        texts.map { async { files.write("task.json", it) } }.awaitAll()
        assertEquals(true, files.read("task.json") in texts)
    }

    @Test fun importedFilesAreSmallAndReallyText() {
        assertEquals("{\"a\":\"好\"}", readSmallText("\uFEFF{\"a\":\"好\"}".byteInputStream()))
        assertNull(readSmallText(ByteArray(256 * 1024 + 1) { 'a'.code.toByte() }.inputStream()))
        assertNull(readSmallText(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0xFF.toByte()).inputStream()))
    }

    @Test fun fileNamesKeepLettersAndDropTheRest() {
        assertEquals("看明天天气.json", fileName("看明天天气"))
        assertEquals("etcpasswd.json", fileName("../etc/passwd"))
        assertEquals("shortcut.json", fileName("🌙/"))
    }
}
