package app.tappir.shell

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.w3c.dom.Element

/** Another app must not be able to start a task or answer a question. What it can reach is decided in the manifest. */
class ManifestTest {
    private val text = File("src/main/AndroidManifest.xml").readText()
    private val parts: List<Element> = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(text.byteInputStream()).documentElement.let { root ->
            listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { tag ->
                root.getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }
            }
        }

    private fun Element.name() = getAttribute("android:name").substringAfterLast('.')

    @Test fun onlyTheseCanBeReachedFromOutside() {
        // Everything else that is exported needs a permission that only the system holds.
        val open = parts.filter { it.getAttribute("android:exported") == "true" && it.getAttribute("android:permission").isEmpty() }.map { it.name() }
        assertEquals(setOf("MainActivity", "ShareActivity"), open.toSet())
        val held = parts.map { it.getAttribute("android:permission") }.filter { it.isNotEmpty() }
        assertTrue(held.all { it.startsWith("android.permission.BIND_") }, "$held")
    }

    @Test fun nothingLeavesTheAnswerToAndroidsDefault() {
        assertTrue(parts.all { it.hasAttribute("android:exported") })
    }

    @Test fun theMicrophoneBelongsToBuildsWithVoiceOnly() {
        assertFalse("RECORD_AUDIO" in text)
        val voice = File("src/voice/AndroidManifest.xml").readText()
        assertTrue("RECORD_AUDIO" in voice)
        assertFalse("android:exported=\"true\"" in voice, "nobody else may start or stop the listening")
    }

    @Test fun theDebugDoorIsNotInHere() {
        assertFalse("app.tappir.DEBUG" in text)
        assertFalse("StandIn" in text)
    }
}
