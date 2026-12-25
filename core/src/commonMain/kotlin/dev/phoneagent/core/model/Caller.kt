package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.BrainFailure.Kind
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.SystemClock
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.isSuccess
import io.ktor.utils.io.readLine
import kotlin.concurrent.Volatile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** The one HTTP client for all brains. Create it once. Without [engine], Ktor takes the one of the platform. */
fun brainClient(engine: HttpClientEngine? = null): HttpClient {
    val setUp: HttpClientConfig<*>.() -> Unit = {
        expectSuccess = false
        // A redirect would carry the key and the screen to a place the owner didn't choose.
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            // Between two pieces of an answer. A small computer needs a while before the first word.
            socketTimeoutMillis = 120_000
            requestTimeoutMillis = 300_000
        }
    }
    val chosen = engine ?: lively()
    return if (chosen == null) HttpClient(setUp) else HttpClient(chosen, setUp)
}

/**
 * An engine that notices a dead connection within seconds. When a phone moves from Wi-Fi to mobile data, the old
 * connection says nothing and never ends; without this the next step waits for it for two minutes. Null: the
 * platform's own engine does it by itself.
 */
internal expect fun lively(): HttpClientEngine?

/**
 * Sends one request and reads the answer. Everything that goes wrong becomes a [BrainFailure] with our own words:
 * messages of exceptions are never passed on, because they can contain the address or a header.
 */
internal class Caller(private val setup: BrainSetup, key: String?, private val http: HttpClient) {
    private val key = key?.trim()?.removePrefix("Bearer ")?.trim()?.ifEmpty { null }
    private val wire = setup.wire.format

    /** Learned from a 400: this service or model can't be held to a JSON schema. */
    @Volatile
    private var noSchema = false

    suspend fun call(request: ModelRequest, lang: Lang): Reply {
        check(lang)
        if (request.schema != null && !noSchema) {
            try {
                return send(request, lang)
            } catch (_: SchemaRefused) {
                // Only when words work was it really the schema. Any other cause fails again and is told to the owner.
                return send(request.inWords(lang), lang).also { noSchema = true }
            }
        }
        return send(if (request.schema == null) request else request.inWords(lang), lang)
    }

    private fun ModelRequest.inWords(lang: Lang) = ModelRequest(
        rules, about, brief + "\n\n" + lang.say("只回答一个符合这个格式的 JSON：", "Answer only with JSON of this shape:") + "\n" + schema,
        seen, picture, tool, null, maxTokens,
    )

    private fun check(lang: Lang) {
        fun wrong(kind: Kind, zh: String, en: String): Nothing = throw BrainFailure(kind, lang.say(zh, en))
        // Checked here, because the HTTP library would repeat the whole key in its error message.
        if (key != null && !key.isHeaderText()) wrong(
            Kind.Key, "密钥里有空格或者不该有的字符，重新复制一次。", "The key contains a space or a character that doesn't belong. Copy it again.",
        )
        if (setup.headers.any { (name, value) -> !name.isHeaderText() || value.any { it.code !in 0x20..0x7E } }) wrong(
            Kind.Other, "附加的请求头里有不该有的字符。", "One of the extra headers contains a character that doesn't belong.",
        )
        val base = setup.baseUrl.trim()
        val host = if (Regex("https?://[^/\\s]+\\S*", RegexOption.IGNORE_CASE).matches(base)) hostOf(base) else null
        if (host.isNullOrEmpty()) wrong(
            Kind.Other, "地址不对，应该以 https:// 开头。", "The address is not right. It should start with https://.",
        )
        val atHome = isAtHome(host)
        if (base.startsWith("http://", ignoreCase = true) && !atHome) wrong(
            Kind.Other, "这个地址没有加密，密钥和屏幕会被路上的人看到。换成 https:// 开头的地址。",
            "This address isn't encrypted, so others could read your key and your screen. Use one that starts with https://.",
        )
        // A model on the owner's own computer usually has no key. If it wants one, it will say so.
        if (key == null && setup.needsKey && !atHome) wrong(Kind.Key, "还没有填密钥。", "There is no key yet.")
        if (setup.model.isBlank()) wrong(Kind.ModelName, "还没有填模型名。", "There is no model name yet.")
    }

    private fun String.isHeaderText() = isNotEmpty() && all { it.code in 0x21..0x7E }

    private suspend fun send(request: ModelRequest, lang: Lang): Reply {
        val asked = Asked(hostOf(setup.baseUrl).orEmpty(), setup.model, key, request.picture != null, request.tool != null, lang)
        val body = wire.body(setup, request).toString()
        val answer = try {
            http.preparePost(wire.url(setup.baseUrl)) {
                val extra = setup.headers.mapKeys { it.key.lowercase() }
                for ((name, value) in wire.headers(key)) if (name.lowercase() !in extra) header(name, value)
                for ((name, value) in setup.headers) header(name, value)
                setBody(TextContent(body, ContentType.Application.Json))
            }.execute { read(it, request, asked) }
        } catch (e: BrainFailure) {
            throw e
        } catch (e: SchemaRefused) {
            throw e
        } catch (_: Exception) {
            // The owner pressed stop: that is not a failure of the network.
            currentCoroutineContext().ensureActive()
            throw BrainFailure(Kind.Network, lang.say("连不上服务，或者中途断了。检查网络和地址。", "Couldn't reach the service, or the connection broke. Check the network and the address."))
        }
        return wire.read(answer)
    }

    private suspend fun read(response: HttpResponse, request: ModelRequest, asked: Asked): JsonObject {
        if (!response.status.isSuccess()) {
            val status = response.status.value
            val text = response.bodyAsText()
            val failure = explain(status, text, retryAfterMs(response.headers), asked)
            val unclear = failure.kind == Kind.Other || failure.kind == Kind.ModelName && "requested parameters" in text
            if (request.schema != null && unclear && status in setOf(400, 404, 422)) throw SchemaRefused()
            throw failure
        }
        if (response.contentType()?.match(ContentType.Text.EventStream) == true) return collect(response, asked)
        // Some services ignore the wish for a stream and send the answer in one piece.
        val text = response.bodyAsText()
        val whole = parseObject(text) ?: throw notAnAnswer(text, asked.lang)
        if (errorIn(whole) != null) throw explain(200, text, retryAfterMs(response.headers), asked)
        return whole
    }

    private suspend fun collect(response: HttpResponse, asked: Asked): JsonObject {
        val collector = wire.collector()
        val lines = response.bodyAsChannel()
        var marked = false
        while (!collector.finished) {
            // When the connection breaks after the last word, the answer is still whole. The collector knows.
            val line = try { lines.readLine() } catch (_: Exception) { currentCoroutineContext().ensureActive(); null } ?: break
            if (!line.startsWith("data:")) continue
            val data = line.removePrefix("data:").trim()
            if (data == "[DONE]") { marked = true; break }
            // Half a line means that the connection broke here.
            val event = parseObject(data) ?: break
            if (errorIn(event) != null) throw explain(200, data, null, asked)
            collector.add(event)
        }
        return collector.answer(marked) ?: throw BrainFailure(
            Kind.Network, asked.lang.say("回答收到一半就断了。", "The connection broke in the middle of the answer."),
        )
    }

    private fun notAnAnswer(text: String, lang: Lang) = if (text.trimStart().startsWith("<")) BrainFailure(
        Kind.Network, lang.say(
            "收到的是网页，不是回答。检查地址；如果用的是公共 Wi-Fi，可能要先登录。",
            "A web page came back instead of an answer. Check the address. On public Wi-Fi you may have to sign in first.",
        ),
    ) else BrainFailure(Kind.BadAnswer, lang.say("服务的回答看不懂。", "The service sent something that isn't an answer."))

    private class SchemaRefused : Exception()
}

private fun hostOf(address: String): String? =
    try { Url(address.trim()).host.lowercase().removeSurrounding("[", "]") } catch (_: Exception) { null }

/** This phone, or a computer in the owner's own network. */
internal fun isAtHome(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".local") || host == "::1" || host.startsWith("fe80:") || Regex("f[cd][0-9a-f]{2}:.*").matches(host)) return true
    val parts = host.split(".")
    // A bare name such as "my-pc" can only be a neighbour.
    if (parts.size == 1) return ":" !in host && host.any { it.isLetter() }
    val (a, b) = parts.map { it.toIntOrNull() ?: return false }.takeIf { it.size == 4 && it.all { n -> n in 0..255 } } ?: return false
    return a == 127 || a == 10 || a == 192 && b == 168 || a == 172 && b in 16..31 || a == 169 && b == 254 ||
        // Private networks such as Tailscale, which are encrypted by themselves.
        a == 100 && b in 64..127
}

internal fun retryAfterMs(headers: Headers): Long? {
    headers["retry-after-ms"]?.toDoubleOrNull()?.let { return it.toLong().coerceAtLeast(0) }
    val value = headers[HttpHeaders.RetryAfter]?.trim() ?: return null
    value.toDoubleOrNull()?.let { return (it * 1000).toLong().coerceAtLeast(0) }
    return try { (value.fromHttpToGmtDate().timestamp - SystemClock.nowMs()).coerceAtLeast(0) } catch (_: Exception) { null }
}
