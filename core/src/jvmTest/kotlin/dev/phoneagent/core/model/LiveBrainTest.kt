package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Picture
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.StepInput
import dev.phoneagent.core.contract.TaskRecord
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Talks to a real vendor and costs a few cents, so it runs only when PHONE_AGENT_KEY_FILE names a file with a key.
 * PHONE_AGENT_BRAIN picks the brain, PHONE_AGENT_SCREENS a folder with recorded screens (name.png and name.json).
 */
class LiveBrainTest {
    private val key = System.getenv("PHONE_AGENT_KEY_FILE")?.let { File(it).readText().trim() }
    private val brains = (System.getenv("PHONE_AGENT_BRAIN") ?: "gpt-terra").split(',').map { id -> KnownBrains.list(Lang.Zh).first { it.id == id } }

    @Test
    fun theTesterTellsAGoodKeyFromABadOne() = runBlocking {
        val key = key ?: return@runBlocking
        val tester = BrainTester(brainClient()) { Lang.Zh }
        for (setup in brains) {
            assertNull(tester.test(setup, key)?.let { "${it.kind} ${it.message}" }, setup.id)
            assertEquals(BrainFailure.Kind.Key, tester.test(setup, "sk-not-a-key")?.kind)
            assertEquals(BrainFailure.Kind.ModelName, tester.test(setup.copy(model = "no-such-model"), key)?.kind)
        }
    }

    @Test
    fun aRealModelTakesASensibleStepOnARealScreen() = runBlocking {
        val key = key ?: return@runBlocking
        val folder = File(System.getenv("PHONE_AGENT_SCREENS") ?: return@runBlocking)
        val json = Json.parseToJsonElement(File(folder, "alarms_zh.json").readText()).jsonObject
        val (w, h) = json.getValue("size").jsonArray.map { it.jsonPrimitive.int.toDouble() }
        val elements = json.getValue("elements").jsonArray.mapIndexed { i, e ->
            val o = e.jsonObject
            val b = o.getValue("box").jsonArray.map { it.jsonPrimitive.int }
            val role = when (o.getValue("role").jsonPrimitive.content) { "button" -> Role.Button; "item" -> Role.Item; "switch" -> Role.Toggle; "tab" -> Role.Tab; else -> Role.Text }
            Element(o["id"]?.jsonPrimitive?.int ?: 0, i, role, o.getValue("label").jsonPrimitive.content, canTap = "id" in o,
                on = if (role == Role.Toggle) o.getValue("state").jsonPrimitive.content == "on" else null, box = Box(b[0] / w, b[1] / h, b[2] / w, b[3] / h))
        }
        val png = File(folder, "alarms_zh.png").readBytes()
        val size = ImageIO.read(png.inputStream())
        val screen = screen(elements = elements, picture = Picture(png, size.width, size.height))
        for (setup in brains) {
            val brain = ApiBrain(setup, key, brainClient(), ::render)
            repeat(3) {
                val start = System.nanoTime()
                val a = brain.step(StepInput(TaskRecord("t", "明天早上七点半叫我起床", Lang.Zh, 0), screen, now = "2026年12月25日 星期五 20:15"))
                println("LIVE ${setup.id} ${(System.nanoTime() - start) / 1_000_000} ms ${a.moves} saw=${a.saw} goals=${a.goals} ${a.usage}")
                val first = a.moves.first()
                assertTrue(first is Move.Tap || first is Move.OpenPage || first is Move.Scroll, "$first")
            }
        }
    }
}
