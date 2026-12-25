package dev.phoneagent.core.model

import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.BrainInfo
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.CheckAnswer
import dev.phoneagent.core.contract.CheckInput
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.OneShot
import dev.phoneagent.core.contract.OneShotAnswer
import dev.phoneagent.core.contract.Picture
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.StepAnswer
import dev.phoneagent.core.contract.StepInput
import dev.phoneagent.core.contract.Usage
import dev.phoneagent.core.contract.Wire
import dev.phoneagent.core.picture.downscaleToJpeg
import dev.phoneagent.core.picture.fitWithin
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * A model behind an address, with the owner's own key.
 *
 * Every step is a fresh question: the owner's words, what the phone really did, and the newest screen. No chat history
 * is sent, so nothing a page said ten steps ago is still talking to the model.
 *
 * [http] comes from [brainClient]. [lang] is the owner's language for [ask]; steps and checks use the task's own.
 */
class ApiBrain(
    private val setup: BrainSetup,
    key: String?,
    http: HttpClient,
    private val render: (Screen, Lang, Int) -> String,
    private val lang: () -> Lang = { Lang.Zh },
) : Brain {
    private val caller = Caller(setup, key, http)

    /** Paid for, but not yet reported, because the answer was thrown away. Goes on the next answer's bill. */
    private val unreported = MutableStateFlow(Usage())

    override val info = BrainInfo(setup.id, setup.name, setup.strong, setup.strong && setup.seesPictures, onDevice = false)

    override suspend fun step(input: StepInput): StepAnswer {
        val task = input.task
        val picture = input.screen.sent()
        val about = Briefing.about(input.apps, input.pages, task.lang)
        val reader = StepReader(input, setup.strong, picture, setup.coordinates)
        val (answer, usage) = twice(task.lang, if (setup.strong) 8_000 else 2_000, { fault, room ->
            if (setup.strong) ModelRequest(
                Prompts.step(task.lang, setup.seesPictures), about,
                Briefing.step(input, strong = true, picture, setup.coordinates, fault),
                Briefing.screen(render(input.screen, task.lang, 80), task.lang, Briefing.listJustRead(task, 12_000)), picture, tool = STEP, maxTokens = room,
            ) else ModelRequest(
                SmallStep.rules(task.lang), about, SmallStep.brief(input, fault), SmallStep.screen(input, render),
                schema = SmallStep.schema(input), maxTokens = room,
            )
        }, reader::read)
        return answer.copy(usage = usage)
    }

    override suspend fun check(input: CheckInput): CheckAnswer {
        val lang = input.task.lang
        val screens = input.lastScreens.takeLast(3)
        val seen = Briefing.screens(screens.map { render(it, lang, 60) }, lang).ifEmpty { null }
        val picture = screens.lastOrNull()?.sent()
        val (answer, usage) = twice(lang, 8_000, { fault, room ->
            ModelRequest(
                Prompts.check(lang), "", Briefing.check(input, fault), seen, picture, schema = CHECK, maxTokens = room,
            )
        }, { readCheck(it, input) })
        return answer.copy(usage = usage)
    }

    override suspend fun ask(shot: OneShot): OneShotAnswer {
        val lang = lang()
        val schema = shot.jsonSchema?.let { requireNotNull(parseObject(it)) { "jsonSchema is not a JSON object" } }
        val seen = shot.screen?.let { Briefing.screen(render(it, lang, 80), lang) }
        val picture = shot.screen?.sent()
        // Thinking counts as output, so the answer gets its room on top of that.
        val (text, usage) = twice(lang, shot.maxTokens + if (setup.strong) 4_000 else 0, { fault, room ->
            val again = fault?.let { "\n\n" + lang.say("你上一次的回答没法用：", "Your last answer could not be used: ") + it }.orEmpty()
            ModelRequest(Prompts.ask(lang), "", Briefing.question(shot.instruction) + again, seen, picture, schema = schema, maxTokens = room)
        }, { reply ->
            endedWell(reply, lang)
            if (schema != null) objectIn(reply.text, loose = true)?.toString() ?: throw Unusable(lang.say("回答不是 JSON。", "The answer was not JSON."))
            else reply.text.trim().ifEmpty { throw Unusable(lang.say("回答是空的。", "The answer was empty.")) }
        })
        return OneShotAnswer(text, usage)
    }

    /**
     * An answer that can't be used gets one second try, in which the model is told why. If only the space ran out,
     * it gets twice as much.
     */
    private suspend fun <T> twice(
        lang: Lang, room: Int, request: (fault: String?, room: Int) -> ModelRequest, read: (Reply) -> T,
    ): Pair<T, Usage> {
        val first = try {
            return paid(caller.call(request(null, room), lang), lang, read)
        } catch (e: Unusable) { e }
        try {
            return paid(caller.call(if (first.outOfRoom) request(null, room * 2) else request(first.why, room), lang), lang, read)
        } catch (e: Unusable) {
            throw useless(e, lang)
        }
    }

    private fun <T> paid(reply: Reply, lang: Lang, read: (Reply) -> T): Pair<T, Usage> {
        unreported.update { it + setup.usage(reply.tokens) }
        if (reply.end == End.Refused) throw declined(lang, reply.text, null)
        val answer = read(reply)
        return answer to unreported.getAndUpdate { Usage() }
    }

    /** Null for small models, for models without eyes and when the phone gave no picture. */
    private suspend fun Screen.sent(): SentPicture? = if (info.seesPictures) raw.picture?.let { scaled(it, setup) } else null

    override fun toString() = "ApiBrain(${setup.id})"
}

/** Claude shrinks bigger pictures without a word, and then every coordinate is off. A square of this size still fits. */
private const val CLAUDE_SIDE = 1900

internal suspend fun scaled(picture: Picture, setup: BrainSetup): SentPicture? {
    val side = if (setup.wire == Wire.AnthropicMessages) minOf(setup.pictureSide, CLAUDE_SIDE) else setup.pictureSide
    if (maxOf(picture.width, picture.height) <= side) return SentPicture(picture.jpeg, picture.width, picture.height)
    val (width, height) = fitWithin(picture.width, picture.height, side)
    return withContext(Dispatchers.Default) {
        // A broken picture is no reason to stop: the list is still there.
        try { SentPicture(downscaleToJpeg(picture.jpeg, side, quality = 80), width, height) } catch (_: Exception) { null }
    }
}

private val CHECK = parseObject(
    """
    {"type":"object","additionalProperties":false,"required":["checks","extra","missing"],"properties":{
      "checks":{"type":"array","items":{"type":"object","additionalProperties":false,"required":["goal","evidence","met"],"properties":{
        "goal":{"type":"integer"},"evidence":{"type":"string"},"met":{"type":"boolean"}}}},
      "extra":{"type":"string"},"missing":{"type":"string"}}}
    """,
)!!

private val NOTHING = setOf("无", "没有", "none", "nothing", "n/a", "null", "-")

/** Code decides, not the model's summary: every goal needs its own yes, and nothing may be missing or too much. */
internal fun readCheck(reply: Reply, input: CheckInput): CheckAnswer {
    val lang = input.task.lang
    endedWell(reply, lang)
    val answer = objectIn(reply.text)?.takeIf { "checks" in it }
        ?: throw Unusable(lang.say("回答不是要求的 JSON。", "The answer was not the JSON that was asked for."))
    val checks = answer.list("checks")
    val goals = input.task.goals.map { it.number to it.text }.ifEmpty { listOf(1 to input.task.said) }
    val open = goals.filter { (number, _) -> checks.filter { it.int("goal") == number }.let { it.isEmpty() || it.any { c -> c.text("met") != "true" } } }
    // Asked to leave a field empty, some models write that there is nothing.
    fun said(field: String) = answer.text(field)?.trim().orEmpty().let { if (it.trimEnd('.', '。').lowercase() in NOTHING) "" else it }
    val missing = said("missing")
    val extra = said("extra")
    return CheckAnswer(
        allMet = open.isEmpty() && missing.isEmpty() && extra.isEmpty(),
        missing = missing.ifEmpty { extra }.ifEmpty { open.joinToString(lang.say("；", "; ")) { it.second } },
    )
}
