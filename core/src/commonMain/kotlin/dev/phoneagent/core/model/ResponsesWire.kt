package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainSetup
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The GPT models directly. Fields checked on 2026-12-25 against developers.openai.com/api/reference (responses). */
internal object ResponsesWire : WireFormat {
    override fun url(base: String) = joined(base, "/responses")

    override fun headers(key: String?) = ChatCompletionsWire.headers(key)

    override fun body(setup: BrainSetup, request: ModelRequest) = buildJsonObject {
        val looked = request.seen != null
        put("model", setup.model)
        put("max_output_tokens", request.maxTokens)
        put("stream", true)
        put("store", false)
        val tools = listOfNotNull(LOOK.takeIf { looked }, request.tool)
        if (tools.isNotEmpty()) {
            putJsonArray("tools") {
                for (tool in tools) addJsonObject {
                    put("type", "function")
                    put("name", tool.name)
                    put("description", tool.description)
                    put("parameters", tool.parameters)
                    // Left out, the service rewrites the schema into its strict form, which has no optional fields.
                    put("strict", false)
                }
            }
            put("parallel_tool_calls", false)
            if (request.tool == null) put("tool_choice", "none") else putJsonObject("tool_choice") {
                put("type", "function")
                put("name", request.tool.name)
            }
        }
        request.schema?.let {
            putJsonObject("text") {
                putJsonObject("format") {
                    put("type", "json_schema")
                    put("name", "answer")
                    put("strict", true)
                    put("schema", it)
                }
            }
        }
        // With this setting only marked text is cached. Without it, new models charge extra to cache every picture.
        val mark = if (setup.extra.obj("prompt_cache_options").text("mode") != "explicit") null else
            "prompt_cache_breakpoint" to buildJsonObject { put("mode", "explicit") }
        putJsonArray("input") {
            addJsonObject {
                put("role", "developer")
                putJsonArray("content") {
                    for (part in listOf(request.rules, request.about)) if (part.isNotEmpty()) addText(part, "input_text", mark)
                }
            }
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    addText(request.brief, "input_text")
                    if (!looked) request.picture?.let { addPicture(it) }
                }
            }
            if (looked) {
                addJsonObject {
                    put("type", "function_call")
                    put("call_id", "look_1")
                    put("name", LOOK.name)
                    put("arguments", "{}")
                }
                addJsonObject {
                    put("type", "function_call_output")
                    put("call_id", "look_1")
                    putJsonArray("output") {
                        addText(request.seen, "input_text")
                        request.picture?.let { addPicture(it) }
                    }
                }
            }
        }
    }.mergedWith(setup.extra)

    /** "original" keeps the size, so that coordinates in the answer fit the picture that was sent. */
    private fun JsonArrayBuilder.addPicture(picture: SentPicture) = addJsonObject {
        put("type", "input_image")
        put("image_url", picture.dataUrl())
        put("detail", "original")
    }

    override fun read(answer: JsonObject): Reply {
        val items = answer.list("output")
        val parts = items.filter { it.text("type") == "message" }.flatMap { it.list("content") }
        val usage = answer.obj("usage")
        val details = usage.obj("input_tokens_details")
        return Reply(
            text = parts.joinToString("") { it.text("text") ?: it.text("refusal").orEmpty() },
            calls = items.filter { it.text("type") == "function_call" }.map { Call(it.text("name").orEmpty(), it.text("arguments").orEmpty()) },
            end = when {
                parts.any { it.text("type") == "refusal" } -> End.Refused
                answer.text("status") == "completed" -> End.Finished
                else -> when (answer.obj("incomplete_details").text("reason")) {
                    "content_filter" -> End.Refused
                    "max_output_tokens" -> End.OutOfRoom
                    else -> End.Broken
                }
            },
            tokens = usage.int("input_tokens")?.let {
                Tokens(it, details.int("cached_tokens") ?: 0, details.int("cache_write_tokens") ?: 0, usage.int("output_tokens") ?: 0)
            },
        )
    }

    /** The last event carries the whole answer. Some compatible services leave its output empty, so the items are kept. */
    override fun collector() = object : Collector {
        private val items = mutableListOf<JsonObject>()
        private var last: JsonObject? = null
        override val finished get() = last != null

        override fun add(event: JsonObject) {
            when (event.text("type")) {
                "response.output_item.done" -> event.obj("item")?.let(items::add)
                "response.completed", "response.incomplete", "response.failed" -> last = event.obj("response")
            }
        }

        override fun answer(marked: Boolean): JsonObject? {
            val whole = last ?: return null
            return if (whole.list("output").isEmpty()) JsonObject(whole + ("output" to JsonArray(items))) else whole
        }
    }
}
