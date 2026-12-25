package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.BrainFailure.Kind
import dev.phoneagent.core.contract.Wire
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Bodies as the vendors document them; the pages were read on 2026-12-25. */
class FailuresTest {
    private suspend fun failure(canned: Canned, wire: Wire = Wire.ChatCompletions, base: String = "https://model.example/v1", strong: Boolean = true): BrainFailure =
        assertFailsWith<BrainFailure>(canned.body) { FakeService(canned).brain(setup(wire, strong).copy(baseUrl = base)).step(input()) }

    private fun json(status: Int, body: String, vararg headers: Pair<String, String>) = Canned(body, status, "application/json", *headers)

    @Test
    fun everyVendorsErrorTellsTheOwnerWhatToFix() = runTest {
        val cases = listOf(
            // Anthropic
            Triple(Kind.Key, 401, """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"},"request_id":"r"}"""),
            Triple(Kind.Credit, 402, """{"type":"error","error":{"type":"billing_error","message":"There's an issue with your billing."}}"""),
            Triple(Kind.Credit, 429, """{"type":"error","error":{"type":"rate_limit_error","message":"You have reached your API usage limits: ...","details":{"error_code":"enforced_spend_limit_reached"}}}"""),
            Triple(Kind.ModelName, 404, """{"type":"error","error":{"type":"not_found_error","message":"model: claude-sonnet-9"}}"""),
            Triple(Kind.TooLong, 413, """{"type":"error","error":{"type":"request_too_large","message":"Request exceeds the maximum size"}}"""),
            Triple(Kind.TooLong, 400, """{"type":"error","error":{"type":"invalid_request_error","message":"prompt is too long: 1000001 tokens > 1000000 maximum"}}"""),
            Triple(Kind.Busy, 529, """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""),
            // The GPT models
            Triple(Kind.Key, 401, """{"error":{"message":"Incorrect API key provided: sk-abc***xyz.","type":"invalid_request_error","param":null,"code":"invalid_api_key"}}"""),
            Triple(Kind.Credit, 429, """{"error":{"message":"You exceeded your current quota","type":"insufficient_quota","param":null,"code":"credit_balance_exhausted"}}"""),
            Triple(Kind.Busy, 429, """{"error":{"message":"Rate limit reached for requests","type":"requests","param":null,"code":"rate_limit_exceeded"}}"""),
            Triple(Kind.ModelName, 404, """{"error":{"message":"The model `gpt-9` does not exist or you do not have access to it.","type":"invalid_request_error","param":null,"code":"model_not_found"}}"""),
            Triple(Kind.TooLong, 400, """{"error":{"message":"Your input exceeds the context window","type":"invalid_request_error","param":"input","code":"context_length_exceeded"}}"""),
            Triple(Kind.Other, 403, """{"error":{"message":"Country, region, or territory not supported","type":"request_forbidden","param":null,"code":"unsupported_country_region_territory"}}"""),
            Triple(Kind.Other, 400, """{"error":{"message":"Unsupported parameter: 'foo'","type":"invalid_request_error","param":"foo","code":"unsupported_parameter"}}"""),
            // OpenRouter
            Triple(Kind.Credit, 402, """{"error":{"code":402,"message":"Insufficient credits","metadata":{"error_type":"payment_required"}}}"""),
            Triple(Kind.Busy, 402, """{"error":{"code":402,"message":"Too much at once","metadata":{"limit_source":"openrouter_in_flight_budget"}}}"""),
            Triple(Kind.Credit, 403, """{"error":{"code":403,"message":"Key limit exceeded","metadata":{"limit_source":"openrouter_key_limit"}}}"""),
            Triple(Kind.NoPictures, 404, """{"error":{"code":404,"message":"No endpoints found that support image input"}}"""),
            Triple(Kind.ModelName, 400, """{"error":{"code":400,"message":"foo/bar is not a valid model ID"}}"""),
            Triple(Kind.Refused, 403, """{"error":{"code":403,"message":"Flagged","metadata":{"error_type":"content_policy_violation"}}}"""),
            Triple(Kind.Busy, 200, """{"error":{"code":502,"message":"Provider returned error"}}"""),
            Triple(Kind.Busy, 200, """{"choices":[{"finish_reason":"error","error":{"code":503,"message":"Provider disconnected"},"message":{"content":"half"}}]}"""),
            // DeepSeek
            Triple(Kind.Credit, 402, """{"error":{"message":"Insufficient Balance","type":"unknown_error","param":null,"code":"invalid_request_error"}}"""),
            Triple(Kind.ModelName, 400, """{"error":{"message":"Model Not Exist","type":"invalid_request_error","param":null,"code":"invalid_request_error"}}"""),
            // Google, wrapped in an array
            Triple(Kind.Key, 400, """[{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}]"""),
            Triple(Kind.Other, 400, """[{"error":{"code":400,"message":"User location is not supported for the API use.","status":"FAILED_PRECONDITION"}}]"""),
            // Alibaba Cloud
            Triple(Kind.Credit, 400, """{"error":{"message":"Access denied, please make sure your account is in good standing.","type":"Arrearage","param":null,"code":"Arrearage"}}"""),
            Triple(Kind.Refused, 400, """{"error":{"message":"Input data may contain inappropriate content.","type":"data_inspection_failed","param":null,"code":"data_inspection_failed"}}"""),
            // Ollama
            Triple(Kind.ModelName, 404, """{"error":{"message":"model 'qwen9' not found","type":"not_found_error","param":null,"code":null}}"""),
            Triple(Kind.ModelName, 404, """{"error":"model 'qwen9' not found, try pulling it first"}"""),
            Triple(Kind.Other, 400, """{"error":{"message":"registry.ollama.ai/library/tiny does not support tools","type":"invalid_request_error"}}"""),
        )
        for ((kind, status, body) in cases) assertEquals(kind, failure(json(status, body)).kind, "$status $body")
    }

    @Test
    fun theNameOfTheModelIsNotTakenForTheReason() = runTest {
        suspend fun kind(model: String, status: Int, message: String) = assertFailsWith<BrainFailure> {
            FakeService(json(status, """{"error":{"message":"$message","type":"invalid_request_error"}}""")).brain(setup(Wire.ChatCompletions).copy(model = model)).step(input())
        }.kind
        assertEquals(Kind.ModelName, kind("llama3.2-vision", 404, "model 'llama3.2-vision' not found, try pulling it first"))
        assertEquals(Kind.ModelName, kind("gpt-image-9", 400, "The model `gpt-image-9` does not exist"))
        assertEquals(Kind.ModelName, kind("groq-tool-use", 404, "model 'groq-tool-use' not found, try pulling it first"))
        assertEquals(Kind.Other, kind("m", 400, "This deployment has not been provisioned yet"))
        assertEquals(Kind.NoPictures, kind("llama3", 400, "this model does not support images"))
        assertEquals(Kind.NoPictures, kind("llama3", 400, "image_url is only supported by vision models"))
    }

    @Test
    fun theSameWordMeansSomethingElseAtAlibaba() = runTest {
        val quota = json(429, """{"error":{"message":"You exceeded your current quota, please check your plan and billing details.","type":"insufficient_quota","param":null,"code":"insufficient_quota"}}""")
        assertEquals(Kind.Credit, failure(quota).kind)
        assertEquals(Kind.Busy, failure(quota, base = "https://dashscope.aliyuncs.com/compatible-mode/v1").kind)
    }

    @Test
    fun theWaitThatTheServiceAsksForIsPassedOn() = runTest {
        val body = """{"error":{"message":"slow down","code":"rate_limit_exceeded"}}"""
        assertEquals(20_000, failure(json(429, body, "Retry-After" to "20")).retryAfterMs)
        assertEquals(1500, failure(json(429, body, "retry-after" to "1.5")).retryAfterMs)
        assertEquals(320, failure(json(429, body, "retry-after-ms" to "320", "retry-after" to "1")).retryAfterMs)
        assertEquals(0, failure(json(503, body, "Retry-After" to "Wed, 21 Oct 2015 07:28:00 GMT")).retryAfterMs)
        assertEquals(null, failure(json(429, body, "Retry-After" to "soon")).retryAfterMs)
        assertTrue(failure(json(429, body)).worthRetrying)
    }

    @Test
    fun webPagesAreRecognised() = runTest {
        fun page(status: Int) = Canned("<!DOCTYPE html><html><body><h1>Sign in to Hotel Wi-Fi</h1></body></html>", status, "text/html")
        assertEquals(Kind.Busy, failure(page(500)).kind)
        assertEquals(Kind.Busy, failure(page(502)).kind)
        val signIn = failure(page(200))
        assertEquals(Kind.Network, signIn.kind)
        assertContains(signIn.message!!, "登录")
        val wrongAddress = failure(page(404))
        assertEquals(Kind.Other, wrongAddress.kind)
        assertContains(wrongAddress.message!!, "地址")
        for (status in listOf(200, 404, 500)) assertFalse("<" in failure(page(status)).message!!)
        assertEquals(Kind.BadAnswer, failure(Canned("OK", 200, "text/plain")).kind)
    }

    @Test
    fun anErrorInTheMiddleOfAStreamIsRead() = runTest {
        val streams = mapOf(
            Wire.ChatCompletions to """data: {"id":"g","choices":[{"index":0,"delta":{"content":""},"finish_reason":"error"}],"error":{"code":429,"message":"Rate limit exceeded","metadata":{"error_type":"rate_limit_exceeded"}}}""",
            Wire.AnthropicMessages to "event: error\ndata: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}",
            Wire.OpenAiResponses to """data: {"type":"response.failed","response":{"status":"failed","error":{"code":"server_error","message":"The server had an error"},"output":[]}}""",
        )
        for ((wire, end) in streams) {
            val start = toolStream(wire, stepArguments(TAP_1)).lines().take(8).joinToString("\n")
            assertEquals(Kind.Busy, failure(Canned("$start\n\n$end\n\n"), wire).kind, "$wire")
        }
        assertEquals(Kind.Credit, failure(Canned("""data: {"type":"error","code":"insufficient_quota","message":"You exceeded your current quota","param":null}""" + "\n\n"), Wire.OpenAiResponses).kind)
    }

    @Test
    fun aRedirectIsNotFollowed() = runTest {
        val service = FakeService(Canned("", 307, "text/plain", "Location" to "https://elsewhere.example/v1/chat/completions"))
        assertEquals(Kind.Other, assertFailsWith<BrainFailure> { service.brain(setup(Wire.ChatCompletions)).step(input()) }.kind)
        assertEquals(1, service.urls.size)
    }

    @Test
    fun ordinaryWordsSurviveTheCleaning() {
        assertEquals("The model `gpt-9` does not exist", withoutKey("The model `gpt-9` does not exist", KEY))
        assertEquals("bad key *** here", withoutKey("bad key $KEY here", KEY))
        assertEquals("bad key *** here", withoutKey("bad key sk-abc***xyz here", null))
    }
}
