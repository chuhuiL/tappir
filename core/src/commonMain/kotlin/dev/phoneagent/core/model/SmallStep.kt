package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Coordinates
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.MoveKind
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.StepAnswer
import dev.phoneagent.core.contract.StepInput
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * One step for a small model: the list only, one move, flat JSON. Shared by small models behind an address and by a
 * model that runs on the phone itself.
 */
object SmallStep {
    /** Names that differ from [MoveKind.wire]. The text that was measured with a small model used these. */
    internal val NAMES = mapOf("type" to MoveKind.Type, "scroll_down" to MoveKind.Scroll, "scroll_up" to MoveKind.Scroll)

    fun rules(lang: Lang): String = Prompts.smallStep(lang)

    fun message(input: StepInput, render: (Screen, Lang, Int) -> String): String = listOf(
        Briefing.about(input.apps, input.pages, input.task.lang), brief(input, null), screen(input, render),
    ).filter { it.isNotEmpty() }.joinToString("\n\n")

    internal fun brief(input: StepInput, fault: String?) = Briefing.step(input, strong = false, null, Coordinates.Thousandths, fault)

    internal fun screen(input: StepInput, render: (Screen, Lang, Int) -> String) =
        Briefing.screen(render(input.screen, input.task.lang, 40), input.task.lang, Briefing.listJustRead(input.task, 3_000))

    /**
     * The JSON schema of this one answer. Numbers that don't exist or did nothing, apps that aren't installed and
     * moves that aren't allowed are left out, so a server that keeps to the schema can't produce them.
     */
    fun schema(input: StepInput): JsonObject = buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        val names = listOf("saw", "note", "proven", "action", "id", "app", "text")
        putJsonArray("required") { names.forEach { add(it) } }
        putJsonObject("properties") {
            putJsonObject("saw") { put("type", "string") }
            putJsonObject("note") { put("type", "string") }
            putJsonObject("proven") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "integer")
                    putJsonArray("enum") { input.task.goals.map { it.number }.ifEmpty { listOf(1) }.forEach { add(it) } }
                }
            }
            putJsonObject("action") {
                put("type", "string")
                putJsonArray("enum") { actions(input).forEach { add(it) } }
            }
            putJsonObject("id") {
                put("type", "integer")
                putJsonArray("enum") { (listOf(0) + numbers(input)).forEach { add(it) } }
            }
            putJsonObject("app") {
                put("type", "string")
                if (input.apps.isNotEmpty()) putJsonArray("enum") {
                    (listOf("") + input.apps.map { Briefing.appName(it.name) } + pages(input)).distinct().forEach { add(it) }
                }
            }
            putJsonObject("text") { put("type", "string") }
        }
    }

    /** Throws a [BrainFailure] when the answer can't be used. */
    fun read(text: String, input: StepInput): StepAnswer = try {
        StepReader(input, strong = false).read(Reply(text))
    } catch (e: Unusable) {
        throw useless(e, input.task.lang)
    }

    internal fun numbers(input: StepInput) = input.screen.elements.map { it.number }.filter { it > 0 && it !in input.dead }

    private fun pages(input: StepInput) = if (MoveKind.OpenPage in input.allowed) input.pages.map { it.name } else emptyList()

    /** What can be done at all on this screen, by the names the small model knows. */
    internal fun actions(input: StepInput): List<String> {
        val some = numbers(input).isNotEmpty()
        val fields = input.screen.elements.any { it.canType && it.number !in input.dead }
        return MoveKind.entries.filter { it in input.allowed }.flatMap { kind ->
            when (kind) {
                MoveKind.Tap, MoveKind.Hold -> if (some) listOf(kind.wire) else emptyList()
                MoveKind.Type -> if (fields) listOf("type") else emptyList()
                MoveKind.Scroll -> listOf("scroll_down", "scroll_up")
                // Dragging needs a picture; pages are opened with open_app; back and open_app make home unnecessary.
                MoveKind.Drag, MoveKind.OpenPage, MoveKind.Home -> emptyList()
                else -> listOf(kind.wire)
            }
        }
    }
}

internal fun useless(e: Unusable, lang: Lang) = BrainFailure(
    BrainFailure.Kind.BadAnswer, lang.say("模型的回答用不了：${e.why}", "The model's answer can't be used: ${e.why}"),
)
