package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainFailure.Kind
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Wire
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class BrainsAndPricesTest {
    @Test
    fun aBillIsAddedUpFromItsParts() {
        val sonnet = KnownBrains.list(Lang.En).first { it.id == "anthropic-sonnet" }
        // 500 fresh at $2, 1000 read at $0.10, 2000 written at $2.50, 300 out at $10, each for a million tokens.
        assertEquals(1000 + 100 + 5000 + 3000, sonnet.price(Tokens(input = 3500, cached = 1000, written = 2000, output = 300)))
        assertEquals(1, sonnet.price(Tokens(input = 0, output = 0, cached = 1)), "never rounded down to nothing")
        assertEquals(8_000_000, setup(Wire.ChatCompletions).copy(inputPrice = 8_000_000).price(Tokens(input = 1_000_000, output = 0)))
        assertNull(setup(Wire.ChatCompletions).copy(outputPrice = null).price(Tokens(5, output = 5)), "unknown is not free")
        assertEquals(20, setup(Wire.ChatCompletions).copy(cachedPrice = null).price(Tokens(10, cached = 10, output = 0)))
        assertNull(setup(Wire.ChatCompletions).usage(null).microDollars)
    }

    @Test
    fun whatTheServiceSaysItChargedCounts() {
        fun charged(usage: String) = setup(Wire.ChatCompletions).usage(ChatCompletionsWire.read(parseObject("""{"choices":[],"usage":$usage}""")!!).tokens).microDollars
        assertEquals(4200, charged("""{"prompt_tokens":10,"completion_tokens":5,"cost":0.0042}"""))
        assertEquals(70, charged("""{"prompt_tokens":10,"completion_tokens":5,"cost":0.0042,"is_byok":true}"""))
        assertEquals(20 + 900, charged("""{"prompt_tokens":10,"completion_tokens":5,"total_tokens":100}"""), "thinking that only shows in the total")
        assertEquals(1, charged("""{"prompt_tokens":10,"completion_tokens":0,"prompt_cache_hit_tokens":10}"""))
    }

    @Test
    fun theKnownBrainsAreReadyToUse() = runTest {
        for (lang in Lang.entries) {
            val brains = KnownBrains.list(lang)
            assertEquals(brains.size, brains.map { it.id }.toSet().size)
            for (brain in brains) {
                assertFalse(Regex("openai|skydive", RegexOption.IGNORE_CASE).containsMatchIn(brain.name), brain.name)
                assertFalse(Regex("sk-|key", RegexOption.IGNORE_CASE).containsMatchIn(brain.extra.toString() + brain.headers))
                if (brain.id == "custom") continue
                assertNotNull(brain.price(Tokens(1000, output = 100)), brain.id)
                val answer = if (brain.strong) toolAnswer(brain.wire, """{"do":"back"}""") else
                    textAnswer(brain.wire, """{"saw":"","note":"","proven":[],"action":"back","id":0,"app":"","text":""}""")
                val service = FakeService(answer)
                assertEquals(Move.Back, service.brain(brain).step(input()).moves.single(), brain.id)
                val body = service.bodies.single()
                assertEquals(brain.model, body.text("model"))
                assertTrue(brain.extra.keys.all { it in body })
            }
        }
        assertEquals(KnownBrains.list(Lang.Zh).map { it.id }, KnownBrains.list(Lang.En).map { it.id })
    }

    @Test
    fun onlyTheRepeatingPartIsMarkedForTheCache() = runTest {
        for (id in listOf("gpt-terra", "openrouter-terra", "openrouter-sonnet", "anthropic-sonnet")) {
            val brain = KnownBrains.list(Lang.En).first { it.id == id }
            val service = FakeService(toolAnswer(brain.wire, """{"do":"back"}"""))
            service.brain(brain).step(input())
            val body = service.bodies.single().toString()
            val mark = if (id == "gpt-terra") "prompt_cache_breakpoint" else "cache_control"
            assertEquals(2, Regex(mark).findAll(body).count(), id)
            assertTrue(body.lastIndexOf(mark) < body.indexOf("主人的话：\\n>"), id)
        }
    }

    @Test
    fun ownSettingsWinAndNullTakesAFieldOut() = runTest {
        val extra = parseObject("""{"max_tokens":null,"max_completion_tokens":500,"stream_options":{"include_usage":false}}""")!!
        val service = FakeService(toolAnswer(Wire.ChatCompletions, TAP_1))
        service.brain(setup(Wire.ChatCompletions).copy(extra = extra, headers = mapOf("authorization" to "Basic abc", "X-Team" to "a b"))).step(input())
        val body = service.bodies.single()
        assertFalse("max_tokens" in body)
        assertEquals(500, body.int("max_completion_tokens"))
        assertEquals("false", body.obj("stream_options").text("include_usage"))
        assertEquals(listOf("Basic abc"), service.headers.single().getAll("Authorization"))
        assertEquals("a b", service.headers.single()["X-Team"])
    }

    private suspend fun test(setup: BrainSetup, answer: Canned, key: String? = KEY) = FakeService(answer).let { service ->
        BrainTester(service.http) { Lang.Zh }.test(setup, key).also { assertTrue(service.bodies.size <= 1, "one request only") }
    }

    @Test
    fun theTestSaysWhichPartDoesNotWork() = runTest {
        for (wire in Wire.entries) {
            val setup = setup(wire)
            fun called(number: String) = Canned(toolStream(wire, """{"number":"$number"}""", name = "answer"))
            assertNull(test(setup, called("5827")))
            assertNull(test(setup, called("5 827")))
            assertNull(test(setup, called("5,827")))
            val blind = test(setup, called("1234"))!!
            assertEquals(Kind.NoPictures, blind.kind)
            assertContains(test(setup, textAnswer(wire, "5827"))!!.message!!, "工具")
            assertNull(test(setup.copy(strong = false), textAnswer(wire, "5827")))
            assertEquals(Kind.BadAnswer, test(setup.copy(strong = false), textAnswer(wire, "Hi!"))!!.kind)
            assertEquals(Kind.Key, test(setup, called("5827"), key = " ")!!.kind)
            assertEquals(Kind.Key, test(setup, Canned("""{"error":{"message":"no"}}""", 401, "application/json"))!!.kind)
            assertEquals(Kind.Credit, test(setup, Canned("""{"error":{"message":"no"}}""", 402, "application/json"))!!.kind)
            assertEquals(Kind.ModelName, test(setup, Canned("""{"error":{"message":"no such model"}}""", 404, "application/json"))!!.kind)
        }
    }

    @Test
    fun theTestSendsNothingFromThePhone() = runTest {
        val service = FakeService(Canned(toolStream(Wire.AnthropicMessages, """{"number":"5827"}""", name = "answer")))
        BrainTester(service.http) { Lang.Zh }.test(setup(Wire.AnthropicMessages), KEY)
        val body = service.bodies.single()
        assertEquals(1, body.list("messages").size)
        assertTrue(body.toString().length < 5000)
    }
}
