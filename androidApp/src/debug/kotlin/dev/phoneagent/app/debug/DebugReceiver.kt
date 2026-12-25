package dev.phoneagent.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import dev.phoneagent.app.shell
import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Coordinates
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.ImportCheck
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.Question
import dev.phoneagent.core.contract.Reply
import dev.phoneagent.core.contract.SetupStepId
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.Usage
import dev.phoneagent.core.contract.Wire
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Debug builds only: lets the test bench drive the app over adb.
 *
 *     adb shell am broadcast -a dev.phoneagent.DEBUG -p dev.phoneagent.app --es cmd <command> …
 *
 * | cmd     | extras |
 * |---------|--------|
 * | brain   | known (an id from KnownBrains) and key, or url, model, wire (ChatCompletions, AnthropicMessages, OpenAiResponses), key; optional: pictures, strong, side, coordinates (Pixels, Thousandths) |
 * | say     | text |
 * | run     | id or name; optional: values, a JSON object |
 * | reply   | yes (true or false, to a question), text (to an open question) or finished (true or false, to a hand-over) |
 * | save    | none: saves the finished task as a shortcut and answers {"saved": …} |
 * | put     | json: saves a shortcut as it is |
 * | pin, share | id: the same as the buttons in the app; the app must be in front |
 * | import  | none: opens the file picker and logs what came out |
 * | setup   | optional: open (Control, Notifications, Background); logs what is done and whether each key can be read |
 * | lang    | value: Zh, En, or anything else for the language of the phone |
 * | stop, dismiss, state, shortcuts | none |
 *
 * Every extra is a string. Any text can be given as base64 of UTF-8 instead, with "64" after the name: --es text64 5L2g5aW9.
 * After each command, and whenever the task waits for the owner or ends, the state is written to logcat with the tag PADEBUG
 * as one JSON object. Logcat cuts long lines, so a long object comes in several lines that only have to be joined.
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val shell = context.shell
        val agent = shell.agent
        watch(context)
        fun text(name: String): String? = intent.getStringExtra(name)
            ?: intent.getStringExtra("${name}64")?.let { String(Base64.decode(it, Base64.DEFAULT)) }
        fun flag(name: String): Boolean? = text(name)?.toBooleanStrictOrNull()

        shell.scope.launch {
            val problem: String? = when (val cmd = text("cmd")) {
                "brain" -> if (text("known") != null) {
                    val setup = shell.ports.knownBrains().firstOrNull { it.id == text("known") }
                    if (setup == null) "no such brain" else null.also {
                        shell.settings.setKey(setup.id, text("key")?.ifEmpty { null })
                        shell.settings.update { s -> s.copy(brainId = setup.id, brains = s.brains.filter { it.id != setup.id } + setup) }
                    }
                } else {
                    val url = text("url")
                    val model = text("model")
                    if (url == null || model == null) "brain needs url and model"
                    else {
                        val key = text("key")?.ifEmpty { null }
                        val setup = BrainSetup(
                            id = "debug", name = "Debug", baseUrl = url, model = model,
                            wire = text("wire")?.ifEmpty { null }?.let(Wire::valueOf) ?: Wire.ChatCompletions,
                            seesPictures = flag("pictures") ?: true,
                            strong = flag("strong") ?: true,
                            pictureSide = text("side")?.toInt() ?: 1024,
                            coordinates = text("coordinates")?.let(Coordinates::valueOf) ?: Coordinates.Thousandths,
                            needsKey = key != null,
                        )
                        shell.settings.update { s -> s.copy(brainId = setup.id, brains = s.brains.filter { it.id != setup.id } + setup) }
                        shell.settings.setKey(setup.id, key)
                        null
                    }
                }
                "say" -> {
                    val said = text("text")
                    if (said == null) "say needs text" else null.also { agent.start(said) }
                }
                "run" -> {
                    val wanted = text("id") ?: text("name")
                    val shortcut = shell.shortcuts.all.value.firstOrNull { it.id == wanted || it.name == wanted }
                    val values = text("values")?.ifEmpty { null }?.let { Json.parseToJsonElement(it) as? JsonObject }.orEmpty().mapValues { it.value.jsonPrimitive.content }
                    if (shortcut == null) "no such shortcut" else null.also { agent.runShortcut(shortcut.id, values) }
                }
                "reply" -> {
                    val question = agent.state.value.question
                    val yes = flag("yes")
                    val said = text("text")
                    val finished = flag("finished")
                    when {
                        yes != null && question != null -> null.also { agent.reply(Reply.Approve(question.id, yes)) }
                        yes != null -> "no question is open"
                        said != null -> null.also { agent.reply(Reply.Say(said)) }
                        finished != null -> null.also { agent.reply(Reply.HandedBack(finished)) }
                        else -> "reply needs yes, text or finished"
                    }
                }
                "save" -> {
                    val draft = shell.ports.draft()?.shortcut
                    if (draft == null) "nothing to save" else null.also {
                        shell.shortcuts.save(draft)
                        log(buildJsonObject { put("saved", Json.encodeToJsonElement(Shortcut.serializer(), draft)) })
                    }
                }
                "put" -> null.also { shell.shortcuts.save(Json.decodeFromString(Shortcut.serializer(), text("json").orEmpty())) }
                "pin", "share" -> {
                    val shortcut = shell.shortcuts.get(text("id").orEmpty())
                    when {
                        shortcut == null -> "no such shortcut"
                        cmd == "share" -> null.also { shell.ports.share(shortcut) }
                        shell.ports.pin(shortcut) -> null
                        else -> "the home screen takes no icons"
                    }
                }
                "import" -> null.also {
                    val found = shell.ports.pickImport()
                    log(buildJsonObject {
                        put("import", when (found) {
                            null -> "nothing chosen"
                            is ImportCheck.Bad -> "bad: ${found.why}"
                            is ImportCheck.Ok -> "ok: ${found.shortcut.name}"
                        })
                    })
                }
                "setup" -> null.also {
                    text("open")?.let { shell.ports.openSetup(SetupStepId.valueOf(it)) }
                    val brains = shell.settings.settings.value.brains
                    val readable = withContext(Dispatchers.IO) { brains.associate { it.id to (shell.settings.keyFor(it) != null) } }
                    log(buildJsonObject {
                        putJsonArray("setup") { shell.ports.setup.value.forEach { add("${it.id}=${it.done}") } }
                        putJsonArray("keys") { readable.forEach { (id, ok) -> add("$id=$ok") } }
                    })
                }
                "lang" -> null.also { shell.settings.update { s -> s.copy(lang = Lang.entries.firstOrNull { it.name == text("value") }) } }
                "stop" -> null.also { agent.stop() }
                "dismiss" -> null.also { agent.dismiss() }
                "state" -> null
                "shortcuts" -> null.also {
                    log(buildJsonObject { putJsonArray("shortcuts") { shell.shortcuts.all.value.forEach { s -> add(buildJsonObject { put("id", s.id); put("name", s.name) }) } } })
                }
                else -> "unknown cmd: $cmd"
            }
            if (problem != null) log(buildJsonObject { put("error", problem) }) else log(json(agent.state.value))
        }
    }

    private fun watch(context: Context) {
        if (watching != null) return
        val agent = context.shell.agent
        watching = context.shell.scope.launch {
            agent.state.distinctUntilChangedBy { Triple(it.phase, it.taskId, it.question?.id) }.collect {
                // The bench has to answer questions and wants the result; everything else it can ask for.
                if (it.phase == Phase.Finished || it.phase == Phase.Asking || it.phase == Phase.HandedOver || it.phase == Phase.Paused) log(json(it))
            }
        }
    }

    companion object {
        private const val TAG = "PADEBUG"
        /** Logcat cuts a line at about 4000 bytes, and one Chinese letter takes three. */
        private const val PART = 1_200
        private var watching: Job? = null

        fun log(value: JsonElement) {
            value.toString().chunked(PART).forEach { Log.i(TAG, it) }
        }

        fun json(state: AgentState): JsonObject = buildJsonObject {
            put("phase", state.phase.name)
            put("taskId", state.taskId)
            put("said", state.said)
            put("now", state.now)
            put("steps", Json.encodeToJsonElement(ListSerializer(LogLine.serializer()), state.steps))
            put("question", state.question?.let { Json.encodeToJsonElement(Question.serializer(), it) } ?: JsonNull)
            put("openQuestion", state.openQuestion?.let { q ->
                buildJsonObject {
                    put("text", q.text)
                    putJsonArray("choices") { q.choices.forEach { add(it) } }
                }
            } ?: JsonNull)
            put("handOver", state.handOver)
            put("ending", state.ending?.let { Json.encodeToJsonElement(Ending.serializer(), it) } ?: JsonNull)
            put("usage", Json.encodeToJsonElement(Usage.serializer(), state.usage))
            put("replaying", state.replaying)
            put("canSave", state.canSave)
        }
    }
}
