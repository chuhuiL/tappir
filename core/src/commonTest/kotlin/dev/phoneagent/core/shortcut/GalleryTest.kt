package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.ImportCheck
import dev.phoneagent.core.contract.Lang
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every file in shortcuts/ goes through the same check as a file from a stranger, and holds nothing personal. */
class GalleryTest {
    @Test
    fun everySharedFileCanBeImported() {
        // Tests run in core/. On the iPhone simulator the folder doesn't exist.
        val root = Path("../shortcuts")
        if (!SystemFileSystem.exists(root)) return println("GalleryTest skipped: no shortcuts folder here")
        val files = SharedShortcutFiles()
        for ((folder, lang) in listOf("zh" to Lang.Zh, "en" to Lang.En)) {
            val found = SystemFileSystem.list(Path(root, folder)).filter { it.name.endsWith(".json") }
            assertTrue(found.isNotEmpty(), folder)
            for (file in found) {
                val text = SystemFileSystem.source(file).buffered().use { it.readString() }
                val check = files.check(text, lang)
                assertIs<ImportCheck.Ok>(check, "$folder/${file.name}: ${(check as? ImportCheck.Bad)?.why}")
                assertEquals(lang, check.shortcut.lang, file.name)
                assertTrue("\"id\": \"${file.name.removeSuffix(".json")}\"" in text, "${file.name}: the id must be the file name")
                for (words in listOf(check.shortcut.sentence, check.shortcut.name, check.shortcut.about) + check.shortcut.goals) {
                    assertNull(Personal.find(words), "${file.name}: looks personal")
                }
            }
        }
    }
}
