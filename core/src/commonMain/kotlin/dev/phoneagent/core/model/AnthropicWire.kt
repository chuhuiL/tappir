package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainSetup
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Claude directly. Fields checked on 2026-12-25 against platform.claude.com/docs/en/api/messages/create. */
internal object AnthropicWire : WireFormat {
    override fun url(base: String) = joined(base.trim().trimEnd('/').removeSuffix("/v1"), "/v1/messages")

    override fun headers(key: String?) = buildMap {
        put("anthropic-version", "2026-10-21")
        key?.let { put("x-api-key", it) }
    }

    override fun body(setup: BrainSetup, request: ModelRequest) = buildJsonObject {
        val looked = request.seen != null
        put("model", setup.model)
        put("max_tokens", request.maxTokens)
        put("stream", true)
        // Tools and system come first in Claude's cache, so these two marks cover everything that repeats.
        putJsonArray("system") {
            for (part in listOf(request.rules, request.about)) if (part.isNotEmpty()) addText(part, mark = "cache_control" to EPHEMERAL)
        }
        val tools = listOfNotNull(LOOK.takeIf { looked }, request.tool)
        if (tools.isNotEmpty()) {
            putJsonArray("tools") {
                for (tool in tools) addJsonObject {
                    put("name", tool.name)
                    put("description", tool.description)
                    put("input_schema", tool.parameters)
                }
            }
            // The current models answer 400 when a certain tool is demanded, so the rules ask for it instead.
            putJsonObject("tool_choice") {
                put("type", if (request.tool == null) "none" else "auto")
                if (request.tool != null) put("disable_parallel_tool_use", true)
            }
        }
        request.schema?.let {
            putJsonObject("output_config") {
                putJsonObject("format") {
                    put("type", "json_schema")
                    put("schema", it)
                }
            }
        }
        putJsonArray("messages") {
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    addText(request.brief)
                    if (!looked) request.picture?.let { addPicture(it) }
                }
            }
            if (looked) {
                addJsonObject {
                    put("role", "assistant")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "tool_use")
                            put("id", "look_1")
                            put("name", LOOK.name)
                            putJsonObject("input") {}
                        }
                    }
                }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "tool_result")
                            put("tool_use_id", "look_1")
                            putJsonArray("content") {
                                addText(request.seen)
                                request.picture?.let { addPicture(it) }
                            }
                        }
                    }
                }
            }
        }
    }.mergedWith(setup.extra)

    private fun JsonArrayBuilder.addPicture(picture: SentPicture) = addJsonObject {
        put("type", "image")
        putJsonObject("source") {
            put("type", "base64")
            put("media_type", "image/jpeg")
            put("data", Base64.encode(picture.jpeg))
        }
    }

    override fun read(answer: JsonObject): Reply {
        val blocks = answer.list("content")
        val usage = answer.obj("usage")
        val cached = usage.int("cache_read_input_tokens") ?: 0
        val written = usage.int("cache_creation_input_tokens") ?: 0
        return Reply(
            text = answer.obj("stop_details").text("explanation")
                ?: blocks.filter { it.text("type") == "text" }.joinToString("") { it.text("text").orEmpty() },
            calls = blocks.filter { it.text("type") == "tool_use" }.map {
                Call(it.text("name").orEmpty(), it.text("input") ?: it.obj("input").toString())
            },
            end = when (answer.text("stop_reason")) {
                "refusal" -> End.Refused
                "max_tokens", "model_context_window_exceeded" -> End.OutOfRoom
                // The docs say to throw such an answer away, with every tool call in it.
                "schema_enforcement_failed" -> End.Broken
                else -> End.Finished
            },
            // Claude counts what was cached separately from the rest of the input.
            tokens = usage.int("input_tokens")?.let { Tokens(it + cached + written, cached, written, usage.int("output_tokens") ?: 0) },
        )
    }

    override fun collector() = object : Collector {
        private var message: JsonObject? = null
        private val blocks = mutableMapOf<Int, Block>()
        private var stop = JsonObject(emptyMap())
        private var usage = JsonObject(emptyMap())
        private var stopped = false
        override val finished get() = stopped

        override fun add(event: JsonObject) {
            when (event.text("type")) {
                "message_start" -> {
                    message = event.obj("message")
                    message.obj("usage")?.let { usage = it }
                }
                "content_block_start" -> blocks[event.int("index") ?: blocks.size] = event.obj("content_block").let { block ->
                    Block(block.text("type").orEmpty(), block.text("name").orEmpty(), StringBuilder(block.text("text").orEmpty()))
                }
                "content_block_delta" -> {
                    val delta = event.obj("delta")
                    val piece = delta.text("text") ?: delta.text("partial_json") ?: return
                    blocks[event.int("index") ?: blocks.size - 1]?.written?.append(piece)
                }
                "message_delta" -> {
                    event.obj("delta")?.let { stop = it }
                    event.obj("usage")?.let { news -> usage = JsonObject(usage + news.filterValues { it !is JsonNull }) }
                }
                "message_stop" -> stopped = true
            }
        }

        override fun answer(marked: Boolean): JsonObject? {
            if (!stopped) return null
            return buildJsonObject {
                putJsonArray("content") {
                    for (block in blocks.entries.sortedBy { it.key }.map { it.value }) addJsonObject {
                        put("type", block.type)
                        put("name", block.name)
                        if (block.type == "tool_use") put("input", block.written.toString().ifEmpty { "{}" }) else put("text", block.written.toString())
                    }
                }
                stop.forEach { (key, value) -> put(key, value) }
                put("usage", usage)
            }
        }
    }

    private class Block(val type: String, val name: String, val written: StringBuilder)
}
