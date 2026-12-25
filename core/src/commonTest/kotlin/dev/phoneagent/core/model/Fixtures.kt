package dev.phoneagent.core.model

import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Coordinates
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Goal
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.Picture
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.StepInput
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Wire
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val KEY = "sk-test-Zq81mfK2vXw90"

/** The answer of a service: status, body, headers. */
internal class Canned(val body: String, val status: Int = 200, val type: String = "text/event-stream", vararg val headers: Pair<String, String>)

/** Answers with [answers] one after the other and keeps what was sent. The last answer repeats. */
internal class FakeService(private vararg val answers: Canned) {
    val bodies = mutableListOf<JsonObject>()
    val urls = mutableListOf<String>()
    val headers = mutableListOf<Headers>()

    val http: HttpClient = brainClient(MockEngine { request ->
        val answer = answers[minOf(bodies.size, answers.lastIndex)]
        bodies += parseObject((request.body as TextContent).text)!!
        urls += request.url.toString()
        headers += request.headers
        respond(answer.body, HttpStatusCode.fromValue(answer.status), headersOf(*(listOf("Content-Type" to answer.type) + answer.headers).map { it.first to listOf(it.second) }.toTypedArray()))
    })

    fun brain(setup: BrainSetup, key: String? = KEY) = ApiBrain(setup, key, http, ::render, { Lang.Zh })
}

internal fun render(screen: Screen, lang: Lang, limit: Int) = screen.title + "\n" + screen.elements.take(limit).joinToString("\n") {
    "${if (it.number > 0) it.number else "-"} [${lang.say(it.role.zh, it.role.en)}] ${it.text}"
}

internal fun setup(wire: Wire, strong: Boolean = true, pictures: Boolean = true) = BrainSetup(
    "test", "Test", wire, "https://model.example/v1", "some-model", strong = strong, seesPictures = pictures,
    coordinates = Coordinates.Pixels, inputPrice = 2_000_000, cachedPrice = 100_000, outputPrice = 10_000_000,
)

internal fun element(number: Int, text: String, role: Role = Role.Item, focused: Boolean = false) = Element(
    number, number, role, text, focused = focused, box = Box(0.1, 0.1 * number, 0.9, 0.1 * number + 0.05),
    canTap = role != Role.Input, canType = role == Role.Input,
)

/** 472 by 1024 is a phone screen at the usual size, so nothing is scaled and any bytes will do. */
internal val PHONE_PICTURE = Picture(byteArrayOf(1, 2, 3), 472, 1024)

internal fun screen(
    elements: List<Element> = listOf(element(1, "周会安排"), element(2, "搜索", Role.Input), element(3, "保存", Role.Button)),
    picture: Picture? = PHONE_PICTURE, title: String = "备忘录",
) = Screen(RawScreen(1, 0, "notes", "备忘录", picture = picture), title, elements, fingerprint = "f")

internal fun input(
    screen: Screen = screen(),
    task: TaskRecord = TaskRecord("t", "把备忘录里周会的时间加到日历", Lang.Zh, 0, goals = listOf(Goal(1, "日历里有周会"))),
) = StepInput(
    task, screen, now = "2026年12月25日 星期五 20:15",
    apps = listOf(AppInfo("cal", "日历", listOf("Calendar")), AppInfo("notes", "备忘录")),
    pages = listOf(PageInfo("设置/蓝牙"), PageInfo("时钟/新建闹钟", listOf("时", "分"))),
)

internal fun stepArguments(vararg moves: String) =
    """{"saw":"看到备忘录","note":"周会 12月28日 14:00","proven":[1,7],"moves":[${moves.joinToString(",")}]}"""

private fun q(text: String) = JsonPrimitive(text).toString()

private fun String.pieces() = listOf(take(length / 3), substring(length / 3, 2 * length / 3), drop(2 * length / 3))

/** Streams as the vendors document them, with the call cut into pieces in the middle of its JSON. */
internal fun toolStream(wire: Wire, arguments: String, name: String = "step"): String = when (wire) {
    Wire.ChatCompletions -> buildString {
        append(": OPENROUTER PROCESSING\n\n")
        append("""data: {"id":"gen-1","choices":[{"index":0,"delta":{"role":"assistant","content":null,"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"$name","arguments":""}}]},"finish_reason":null}]}""" + "\n\n")
        for (piece in arguments.pieces()) append("""data: {"id":"gen-1","choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":${q(piece)}}}]},"finish_reason":null}]}""" + "\n\n")
        append("""data: {"id":"gen-1","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""" + "\n\n")
        append("""data: {"id":"gen-1","choices":[],"usage":{"prompt_tokens":4000,"completion_tokens":100,"total_tokens":4100,"prompt_tokens_details":{"cached_tokens":3000}}}""" + "\n\n")
        append("data: [DONE]\n\n")
    }
    Wire.AnthropicMessages -> buildString {
        fun event(type: String, rest: String) = append("event: $type\ndata: {\"type\":\"$type\"$rest}\n\n")
        event("message_start", ""","message":{"id":"msg_1","type":"message","role":"assistant","content":[],"stop_reason":null,"usage":{"input_tokens":1000,"cache_read_input_tokens":3000,"cache_creation_input_tokens":0,"output_tokens":1}}""")
        event("content_block_start", ""","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}""")
        event("content_block_delta", ""","index":0,"delta":{"type":"signature_delta","signature":"abc"}""")
        event("content_block_stop", ""","index":0""")
        event("ping", "")
        event("content_block_start", ""","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"$name","input":{}}""")
        for (piece in arguments.pieces()) event("content_block_delta", ""","index":1,"delta":{"type":"input_json_delta","partial_json":${q(piece)}}""")
        event("content_block_stop", ""","index":1""")
        event("message_delta", ""","delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":100,"cache_read_input_tokens":null}""")
        event("message_stop", "")
    }
    Wire.OpenAiResponses -> buildString {
        fun event(type: String, rest: String) = append("event: $type\ndata: {\"type\":\"$type\",$rest}\n\n")
        val item = """{"id":"fc_1","type":"function_call","status":"completed","arguments":${q(arguments)},"call_id":"call_1","name":"$name"}"""
        event("response.created", """"response":{"id":"resp_1","status":"in_progress","error":null,"output":[]}""")
        event("response.output_item.added", """"output_index":0,"item":{"id":"fc_1","type":"function_call","status":"in_progress","arguments":"","call_id":"call_1","name":"$name"}""")
        for (piece in arguments.pieces()) event("response.function_call_arguments.delta", """"item_id":"fc_1","output_index":0,"delta":${q(piece)}""")
        event("response.output_item.done", """"output_index":0,"item":$item""")
        event("response.completed", """"response":{"id":"resp_1","status":"completed","error":null,"incomplete_details":null,"output":[$item],"usage":{"input_tokens":4000,"input_tokens_details":{"cached_tokens":3000,"cache_write_tokens":0},"output_tokens":100,"output_tokens_details":{"reasoning_tokens":0},"total_tokens":4100}}""")
    }
}

/** A whole answer that is only text, as each vendor sends it without streaming. */
internal fun textAnswer(wire: Wire, text: String): Canned = Canned(
    when (wire) {
        Wire.ChatCompletions -> """{"id":"1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":${q(text)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":1000,"completion_tokens":10,"total_tokens":1010}}"""
        Wire.AnthropicMessages -> """{"id":"msg_1","type":"message","role":"assistant","content":[{"type":"text","text":${q(text)}}],"stop_reason":"end_turn","usage":{"input_tokens":1000,"output_tokens":10}}"""
        Wire.OpenAiResponses -> """{"id":"resp_1","object":"response","status":"completed","error":null,"incomplete_details":null,"output":[{"type":"message","id":"msg_1","status":"completed","role":"assistant","content":[{"type":"output_text","text":${q(text)},"annotations":[]}]}],"usage":{"input_tokens":1000,"input_tokens_details":{"cached_tokens":0},"output_tokens":10,"total_tokens":1010}}"""
    },
    type = "application/json; charset=utf-8",
)

internal fun toolAnswer(wire: Wire, vararg moves: String) = Canned(toolStream(wire, stepArguments(*moves)))

internal const val TAP_1 = """{"do":"tap","id":1,"target":"周会安排"}"""
