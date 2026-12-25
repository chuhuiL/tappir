package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainSetup
import kotlin.io.encoding.Base64
import kotlin.math.ceil
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** OpenRouter, Alibaba Cloud, DeepSeek, Gemini's compatible endpoint, Ollama and most others. */
internal object ChatCompletionsWire : WireFormat {
    override fun url(base: String) = joined(base, "/chat/completions")

    override fun headers(key: String?) = if (key == null) emptyMap() else mapOf("Authorization" to "Bearer $key")

    override fun body(setup: BrainSetup, request: ModelRequest) = buildJsonObject {
        put("model", setup.model)
        put("max_tokens", request.maxTokens)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        request.tool?.let { tool ->
            putJsonArray("tools") {
                addJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", tool.parameters)
                    }
                }
            }
            put("tool_choice", "auto")
        }
        request.schema?.let {
            putJsonObject("response_format") {
                put("type", "json_schema")
                putJsonObject("json_schema") {
                    put("name", "answer")
                    put("strict", true)
                    put("schema", it)
                }
            }
        }
        putJsonArray("messages") {
            addJsonObject {
                put("role", "system")
                put("content", system(setup, request))
            }
            addJsonObject {
                put("role", "user")
                // Pictures in tool results are not shown to the model everywhere, so the screen stays in this message.
                // The mark at the start of each line keeps it apart from the owner's words.
                val text = listOfNotNull(request.brief, request.seen).joinToString("\n\n")
                if (request.picture == null) put("content", text) else putJsonArray("content") {
                    addText(text)
                    addJsonObject {
                        put("type", "image_url")
                        putJsonObject("image_url") { put("url", request.picture.dataUrl()) }
                    }
                }
            }
        }
    }.mergedWith(setup.extra)

    /** Only OpenRouter is known to take cache marks here; it drops or translates them for each vendor. */
    private fun system(setup: BrainSetup, request: ModelRequest): JsonElement {
        val parts = listOf(request.rules, request.about).filter { it.isNotEmpty() }
        if ("openrouter.ai" !in setup.baseUrl) return JsonPrimitive(parts.joinToString("\n\n"))
        return buildJsonArray { parts.forEach { addText(it, mark = "cache_control" to EPHEMERAL) } }
    }

    override fun read(answer: JsonObject): Reply {
        val usage = tokens(answer.obj("usage"))
        val choice = answer.list("choices").firstOrNull() ?: return Reply(tokens = usage)
        val message = choice.obj("message")
        val refusal = message.text("refusal")?.ifBlank { null }
        return Reply(
            text = refusal ?: message.text("content") ?: message.list("content").mapNotNull { it.text("text") }.joinToString(""),
            calls = message.list("tool_calls").mapNotNull { call ->
                call.obj("function")?.let { Call(it.text("name").orEmpty(), it.text("arguments") ?: it.obj("arguments").toString()) }
            },
            end = when {
                refusal != null -> End.Refused
                else -> when (choice.text("finish_reason")) {
                    "content_filter" -> End.Refused
                    "length" -> End.OutOfRoom
                    "error" -> End.Broken
                    else -> End.Finished
                }
            },
            tokens = usage,
        )
    }

    private fun tokens(usage: JsonObject?): Tokens? {
        val input = usage.int("prompt_tokens") ?: return null
        val output = usage.int("completion_tokens") ?: 0
        val details = usage.obj("prompt_tokens_details")
        return Tokens(
            input = input,
            cached = details.int("cached_tokens") ?: usage.int("prompt_cache_hit_tokens") ?: 0,
            written = details.int("cache_write_tokens") ?: 0,
            // Some services count thinking only in the total, and charge for it.
            output = maxOf(output, (usage.int("total_tokens") ?: 0) - input),
            // OpenRouter reports the price in US dollars. With the owner's own vendor key it is only their fee.
            charged = usage.number("cost")?.takeIf { it > 0 && usage.text("is_byok") != "true" }?.let { ceil(it * 1_000_000).toLong() },
        )
    }

    override fun collector() = object : Collector {
        private val text = StringBuilder()
        private val refusal = StringBuilder()
        private val calls = mutableListOf<Pair<StringBuilder, StringBuilder>>()
        private var finish: String? = null
        private var usage: JsonObject? = null
        private var started = false

        override fun add(event: JsonObject) {
            event.obj("usage")?.let { usage = it }
            val choice = event.list("choices").firstOrNull() ?: return
            started = true
            choice.text("finish_reason")?.let { finish = it }
            val delta = choice.obj("delta") ?: return
            delta.text("content")?.let(text::append)
            delta.text("refusal")?.let(refusal::append)
            for (piece in delta.list("tool_calls")) {
                val name = piece.obj("function").text("name")?.ifEmpty { null }
                // Not every service sends the index. Then a name starts a new call.
                val index = piece.int("index") ?: if (name != null) calls.size else calls.lastIndex
                while (calls.size <= index) calls += StringBuilder() to StringBuilder()
                val call = calls.getOrNull(index) ?: continue
                // The name comes once, but some services repeat it with every piece.
                if (name != null && call.first.toString() != name) call.first.append(name)
                piece.obj("function").text("arguments")?.let(call.second::append)
            }
        }

        override fun answer(marked: Boolean): JsonObject? {
            if (finish == null && !marked) return null
            return buildJsonObject {
                putJsonArray("choices") {
                    if (started) addJsonObject {
                        put("finish_reason", finish)
                        putJsonObject("message") {
                            put("content", text.toString())
                            put("refusal", refusal.toString())
                            putJsonArray("tool_calls") {
                                for ((name, arguments) in calls) addJsonObject {
                                    putJsonObject("function") {
                                        put("name", name.toString())
                                        put("arguments", arguments.toString())
                                    }
                                }
                            }
                        }
                    }
                }
                usage?.let { put("usage", it) }
            }
        }
    }
}

internal val EPHEMERAL = buildJsonObject { put("type", "ephemeral") }

internal fun SentPicture.dataUrl() = "data:image/jpeg;base64," + Base64.encode(jpeg)

internal fun JsonArrayBuilder.addText(text: String, type: String = "text", mark: Pair<String, JsonElement>? = null) {
    addJsonObject {
        put("type", type)
        put("text", text)
        mark?.let { put(it.first, it.second) }
    }
}
