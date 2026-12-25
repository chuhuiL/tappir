package dev.phoneagent.core.model

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.BrainFailure.Kind
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Picture
import dev.phoneagent.core.contract.Wire
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The same step as in the other tests, but over a real connection and with the HTTP engine that Android uses. */
@OptIn(ExperimentalCoroutinesApi::class)
class RealServerTest {
    private val http = brainClient()
    private val servers = mutableListOf<HttpServer>()
    private val pool = Executors.newCachedThreadPool()

    private fun server(answer: (HttpExchange, String) -> Unit): String {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.executor = pool
        server.createContext("/") { exchange -> exchange.use { answer(it, it.requestBody.readBytes().decodeToString()) } }
        server.start()
        servers += server
        return "http://127.0.0.1:${server.address.port}/v1"
    }

    private fun HttpExchange.stream(text: String) {
        responseHeaders.add("Content-Type", "text/event-stream")
        sendResponseHeaders(200, 0)
        // One line at a time, as a model writes.
        for (line in text.split("\n")) { responseBody.write((line + "\n").toByteArray()); responseBody.flush() }
    }

    @AfterTest
    fun close() {
        http.close()
        servers.forEach { it.stop(0) }
        pool.shutdownNow()
    }

    private fun brain(wire: Wire, base: String) = ApiBrain(setup(wire).copy(baseUrl = base), KEY, http, ::render)

    private fun phoneShot(): Picture {
        val out = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(1206, 2622, BufferedImage.TYPE_INT_RGB), "jpeg", out)
        return Picture(out.toByteArray(), 1206, 2622)
    }

    @Test
    fun aStepWorksOverARealConnection() = runBlocking {
        for (wire in Wire.entries) {
            var path = ""
            var sent = ""
            val base = server { exchange, body ->
                path = exchange.requestURI.path
                sent = body
                exchange.stream(toolStream(wire, stepArguments("""{"do":"tap","x":235,"y":512,"target":"加号"}""")))
            }
            val answer = brain(wire, base).step(input(screen(picture = phoneShot())))
            val tap = answer.moves.single() as Move.Tap
            assertEquals(0.5, tap.at!!.x, 0.001)
            assertEquals(0.5, tap.at!!.y, 0.001)
            assertEquals(3300, answer.usage.microDollars)
            assertEquals(mapOf(Wire.ChatCompletions to "/v1/chat/completions", Wire.AnthropicMessages to "/v1/messages", Wire.OpenAiResponses to "/v1/responses")[wire], path)
            assertNotNull(parseObject(sent))
            // The picture arrived whole, at the size that the text next to it names.
            val encoded = Regex("/9j/[A-Za-z0-9+/=]+").find(sent)!!.value
            val seen = ImageIO.read(Base64.decode(encoded).inputStream())
            assertEquals(470 to 1024, seen.width to seen.height)
            assertContains(sent, "宽 470、高 1024 像素")
        }
    }

    @Test
    fun aConnectionThatBreaksInTheMiddleIsAFailureOfTheNetwork() = runBlocking {
        for (wire in Wire.entries) {
            val whole = toolStream(wire, stepArguments(TAP_1))
            // Promises more than it sends, then hangs up without the end of the last chunk.
            val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
            val listener = thread {
                socket.accept().use { client ->
                    val reader = client.getInputStream().bufferedReader()
                    var length = 0
                    while (true) {
                        val line = reader.readLine()
                        if (line.isNullOrEmpty()) break
                        if (line.startsWith("Content-Length:", true)) length = line.substringAfter(":").trim().toInt()
                    }
                    var seen = 0
                    while (seen < length) seen += Character.toString(reader.read()).toByteArray().size
                    val half = whole.take(whole.length / 2).toByteArray()
                    client.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n${half.size.toString(16)}\r\n".toByteArray())
                        write(half)
                        flush()
                    }
                }
            }
            val failure = assertFailsWith<BrainFailure> { brain(wire, "http://127.0.0.1:${socket.localPort}/v1").step(input()) }
            assertEquals(Kind.Network, failure.kind)
            listener.join()
            socket.close()
        }
    }

    /** Sends [text] as a stream and then keeps still or hangs up. Returns what [use] made of it. */
    private fun <T> withLine(text: String, hangUp: Boolean, use: suspend (String) -> T): T {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { socket ->
            val over = CountDownLatch(1)
            val listener = thread {
                socket.accept().use { client ->
                    val input = client.getInputStream().buffered()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                    repeat(Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()) { input.read() }
                    val bytes = text.toByteArray()
                    client.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n${bytes.size.toString(16)}\r\n".toByteArray())
                        write(bytes)
                        write("\r\n".toByteArray())
                        flush()
                    }
                    // What was sent a moment before the break has time to arrive.
                    if (hangUp) Thread.sleep(300) else over.await()
                }
            }
            try { return runBlocking { withTimeout(10_000) { use("http://127.0.0.1:${socket.localPort}/v1") } } } finally { over.countDown(); listener.join() }
        }
    }

    @Test
    fun aWholeAnswerCountsHoweverTheConnectionEnds() {
        for (wire in Wire.entries) for (hangUp in listOf(true, false)) {
            val whole = toolStream(wire, stepArguments(TAP_1)).let { if (hangUp) it.replace("data: [DONE]\n\n", "") else it }
            val answer = withLine(whole, hangUp) { brain(wire, it).step(input()) }
            assertEquals(Move.Tap(1, target = "周会安排"), answer.moves.single(), "$wire")
            assertEquals(3300, answer.usage.microDollars)
        }
    }

    @Test
    fun stoppingInTheMiddleOfAnAnswerIsImmediateAndNoFailure() {
        for (wire in Wire.entries) withLine(toolStream(wire, stepArguments(TAP_1)).take(600), hangUp = false) { base ->
            coroutineScope {
                val step = async { brain(wire, base).step(input()) }
                delay(500)
                assertTrue(step.isActive)
                withTimeout(2_000) { step.cancelAndJoin() }
                assertTrue(step.getCompletionExceptionOrNull() is CancellationException, "$wire")
            }
        }
    }

    @Test
    fun nobodyListensThere() {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val failure = assertFailsWith<BrainFailure> { runBlocking { brain(Wire.ChatCompletions, "http://127.0.0.1:$port/v1").step(input()) } }
        assertEquals(Kind.Network, failure.kind)
        assertNull(failure.cause, "the text of the HTTP library is not for the owner")
    }

    @Test
    fun aRedirectDoesNotTakeTheKeyElsewhere() {
        var visits = 0
        val elsewhere = server { exchange, _ -> visits++; exchange.sendResponseHeaders(200, -1) }
        for (status in listOf(301, 302, 303, 307, 308)) {
            val base = server { exchange, _ ->
                exchange.responseHeaders.add("Location", "$elsewhere/chat/completions")
                exchange.sendResponseHeaders(status, -1)
            }
            assertFailsWith<BrainFailure> { runBlocking { brain(Wire.ChatCompletions, base).step(input()) } }
        }
        assertEquals(0, visits)
    }

    @Test
    fun aBrokenPictureLeavesTheList() = runBlocking {
        var sent = ""
        val base = server { exchange, body -> sent = body; exchange.stream(toolStream(Wire.ChatCompletions, stepArguments(TAP_1))) }
        brain(Wire.ChatCompletions, base).step(input(screen(picture = Picture(byteArrayOf(1, 2, 3), 1206, 2622))))
        assertTrue("image_url" !in sent)
        assertContains(sent, "没有截图")
        // Begins like a picture and then breaks off.
        brain(Wire.ChatCompletions, base).step(input(screen(picture = Picture(phoneShot().jpeg.copyOf(400), 1206, 2622))))
        assertTrue("image_url" !in sent)
    }

    @Test
    fun theTestPictureIsARealPicture() = runBlocking {
        var sent = ""
        val base = server { exchange, body -> sent = body; exchange.stream(toolStream(Wire.OpenAiResponses, """{"number":"5827"}""", "answer")) }
        assertNull(BrainTester(http) { Lang.En }.test(setup(Wire.OpenAiResponses).copy(baseUrl = base), KEY))
        val seen = ImageIO.read(Base64.decode(Regex("/9j/[A-Za-z0-9+/=]+").find(sent)!!.value).inputStream())
        assertEquals(256 to 128, seen.width to seen.height)
    }
}
