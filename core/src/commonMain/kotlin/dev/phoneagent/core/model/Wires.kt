package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Wire
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Stands first in this file, because the values below it are read with it. */
@OptIn(ExperimentalSerializationApi::class)
internal val lenient = Json { isLenient = true; allowTrailingComma = true }

/** One question to a model, before it is put into a vendor's format. */
internal class ModelRequest(
    /** The same in every step. It goes first, so that the vendor can cache it. */
    val rules: String,
    /** The same in most steps: installed apps and direct pages. Cached behind [rules]. */
    val about: String = "",
    /** The owner's words and the app's own record. */
    val brief: String,
    /** Copied from the phone and not to be trusted. Kept apart from [brief] wherever the format allows it. */
    val seen: String? = null,
    val picture: SentPicture? = null,
    val tool: Tool? = null,
    /** The answer must be JSON of this shape. */
    val schema: JsonObject? = null,
    val maxTokens: Int,
)

internal class Tool(val name: String, val description: String, val parameters: JsonObject)

/** The size is needed to read coordinates in pixels. */
internal class SentPicture(val jpeg: ByteArray, val width: Int, val height: Int)

internal class Call(val name: String, val arguments: String)

internal enum class End { Finished, OutOfRoom, Refused, Broken }

internal class Reply(
    /** With [End.Refused] the reason, if there is one. */
    val text: String = "",
    val calls: List<Call> = emptyList(),
    val end: End = End.Finished,
    /** Null when the service did not say. */
    val tokens: Tokens? = null,
)

/** [input] includes [cached] and [written]. */
internal class Tokens(
    val input: Int,
    val cached: Int = 0,
    /** Newly put into the vendor's cache, which costs a quarter more than ordinary input. */
    val written: Int = 0,
    val output: Int,
    /** What the service says it charged, in millionths of a US dollar. */
    val charged: Long? = null,
)

/** One vendor format. Pure: it neither sends nor waits. */
internal interface WireFormat {
    fun url(base: String): String

    fun headers(key: String?): Map<String, String>

    fun body(setup: BrainSetup, request: ModelRequest): JsonObject

    fun read(answer: JsonObject): Reply

    fun collector(): Collector
}

/** Puts a streamed answer together again, in the shape that [WireFormat.read] takes. */
internal interface Collector {
    fun add(event: JsonObject)

    /** The service has said its last word. Whatever happens to the connection now doesn't matter. */
    val finished: Boolean get() = false

    /** Null when the stream stopped before the model had finished. [marked]: the closing [DONE] was seen. */
    fun answer(marked: Boolean): JsonObject?
}

internal val Wire.format: WireFormat
    get() = when (this) {
        Wire.ChatCompletions -> ChatCompletionsWire
        Wire.AnthropicMessages -> AnthropicWire
        Wire.OpenAiResponses -> ResponsesWire
    }

/**
 * Two of the three formats have a place for text that nobody vouches for: the result of a tool. There the screen
 * goes in as the result of this tool, and never next to the owner's words.
 */
internal val LOOK = Tool(
    "look", "The app calls this before every answer to show you the phone. Never call it yourself.",
    parseObject("""{"type":"object","properties":{}}""")!!,
)

internal fun parseObject(text: String): JsonObject? = parse(text) as? JsonObject

internal fun parse(text: String): JsonElement? =
    try { lenient.parseToJsonElement(text) } catch (_: SerializationException) { null }

internal fun JsonElement?.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject

internal fun JsonElement?.list(key: String): List<JsonElement> = ((this as? JsonObject)?.get(key) as? JsonArray).orEmpty()

internal fun JsonElement?.text(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull

/** Also reads "5" and 5.0, because models write both. */
internal fun JsonElement?.number(key: String): Double? = text(key)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }

internal fun JsonElement?.int(key: String): Int? = number(key)?.takeIf { it % 1.0 == 0.0 }?.toInt()

/** [other] wins. Objects are merged, and null takes a field out. */
internal fun JsonObject.mergedWith(other: JsonObject): JsonObject {
    val out = LinkedHashMap<String, JsonElement>(this)
    for ((key, value) in other) {
        val mine = out[key]
        when {
            value is JsonNull -> out.remove(key)
            value is JsonObject && mine is JsonObject -> out[key] = mine.mergedWith(value)
            else -> out[key] = value
        }
    }
    return JsonObject(out)
}

/** Owners paste addresses with a slash at the end, or the whole endpoint. */
internal fun joined(base: String, path: String): String = base.trim().trimEnd('/').let { if (it.endsWith(path)) it else it + path }
