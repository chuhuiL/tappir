package dev.phoneagent.core.features

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The JSON object in an answer. Some models think aloud first, or put words or a code fence around it. */
internal fun jsonIn(text: String): JsonObject? {
    val answer = text.substringAfterLast("</think>")
    val from = answer.indexOf('{')
    val to = answer.lastIndexOf('}')
    if (from < 0 || to <= from) return null
    return try {
        Json.parseToJsonElement(answer.substring(from, to + 1)) as? JsonObject
    } catch (_: SerializationException) {
        null
    }
}
