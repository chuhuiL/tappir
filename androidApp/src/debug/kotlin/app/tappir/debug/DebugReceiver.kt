package app.tappir.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.util.Base64
import android.util.Log
import app.tappir.ui.GlassCare
import app.tappir.shell
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.BrainFailure
import app.tappir.core.contract.BrainSetup
import app.tappir.core.contract.Coordinates
import app.tappir.core.contract.Detail
import app.tappir.core.contract.Ending
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.ImportCheck
import app.tappir.core.contract.Lang
import app.tappir.core.contract.LogLine
import app.tappir.core.contract.Question
import app.tappir.core.contract.Reply
import app.tappir.core.contract.SetupStepId
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.Usage
import app.tappir.core.contract.Wake
import app.tappir.core.contract.Wire
import app.tappir.voice.WavSound
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
 *     adb shell am broadcast -a app.tappir.DEBUG -p app.tappir --es cmd <command> …
 *
 * | cmd     | extras |
 * |---------|--------|
 * | brain   | known (an id from KnownBrains) and key, or url, model, wire (ChatCompletions, AnthropicMessages, OpenAiResponses), key; optional: pictures, strong, side, coordinates (Pixels, Thousandths) |
 * | say     | text |
 * | run     | id or name; optional: values, a JSON object |
 * | reply   | yes: true or false, to a question or a hand-over; or text, to an open question |
 * | save    | none: saves the finished task as a shortcut and answers {"saved": …} |
 * | put     | json: saves a shortcut as it is |
 * | pin, share | id: the same as the buttons in the app; the app must be in front |
 * | import  | none: opens the file picker and logs what came out |
 * | setup   | optional: open (Control, Notifications, Background); logs what is done and whether each key can be read |
 * | detail  | id, label, value: stores one of the owner's details and answers {"saved": {"id": …}} |
 * | lang    | value: Zh, En, or anything else for the language of the phone |
 * | glow    | value (true, false) |
 * | glass   | glass on the app's pages also where it is slow, for screenshots |
 * | clip    | text for the clipboard: adb types no Chinese, but it can press "paste" (input keyevent 279) |
 * | look    | none: what "do it with this screen" finds in the app in front; optional: open, the number of one to open |
 * | hear    | path: a WAV file (16 kHz, mono, 16 bit) that takes the place of the microphone; optional: button, true as if the microphone button had been pressed before; /data/local/tmp can be read. Its text is logged as {"hearing": …}, in debug builds only |
 * | wake    | value: Off, ScreenOn or Always |
 * | listen  | none: the microphone button |
 * | stop, dismiss, state, shortcuts | none |
 *
 * Every extra is a string. Any text can be given as base64 of UTF-8 instead, with "64" after the name: --es text64 5L2g5aW9.
 * After each command and every change the state is written to logcat with the tag PADEBUG as one JSON object. Logcat cuts
 * long lines, so a long object comes in several lines that only have to be joined.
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
                    val state = agent.state.value
                    val question = state.question
                    val yes = flag("yes")
                    val said = text("text")
                    when {
                        yes != null && question != null -> null.also { agent.reply(Reply.Approve(question.id, yes)) }
                        yes != null && state.handOver != null -> null.also { agent.reply(Reply.HandedBack(yes)) }
                        yes != null -> "nothing to say yes or no to"
                        said != null -> null.also { agent.reply(Reply.Say(said)) }
                        else -> "reply needs yes or text"
                    }
                }
                "save" -> {
                    val draft = shell.ports.draft()?.shortcut
                    if (draft == null) "nothing to save" else null.also {
                        shell.shortcuts.save(draft)
                        log(buildJsonObject { put("saved", full.encodeToJsonElement(Shortcut.serializer(), draft)) })
                    }
                }
                "detail" -> null.also {
                    val detail = Detail(text("id").orEmpty(), text("label").orEmpty(), text("value").orEmpty())
                    shell.ports.details.save(detail)
                    log(buildJsonObject { put("saved", buildJsonObject { put("id", detail.id) }) })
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
                "glow" -> null.also { shell.settings.update { it.copy(glow = text("value") != "false") } }
                "glass" -> null.also { GlassCare.always = true }
                "clip" -> null.also {
                    val clip = ClipData.newPlainText("", text("text").orEmpty())
                    // An emulator then leaves out its preview of the clipboard.
                    clip.description.extras = PersistableBundle().apply { putBoolean("com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY", true) }
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                }
                "look" -> try {
                    val found = shell.lookAndDo.here {}
                    log(buildJsonObject { putJsonArray("look") { found.pages.forEach { p -> add("${p.kind} | ${p.title} | ${p.detail} | ${p.open.name} ${p.open.values}") } } })
                    text("open")?.toIntOrNull()?.let(found.pages::getOrNull)?.let { shell.lookAndDo.open(found, it) }
                } catch (e: BrainFailure) {
                    "${e.kind}: ${e.message}"
                }
                "hear" -> {
                    val voice = shell.voice
                    val path = text("path")
                    if (voice == null) "this build has no voice, see tappir.voice in gradle.properties"
                    else if (path == null) "hear needs path"
                    else try {
                        val sound = withContext(Dispatchers.IO) { WavSound(File(path)) }
                        null.also { watchVoice(context); voice.hearFrom(sound, asButton = flag("button") == true) }
                    } catch (e: Exception) {
                        "can't play $path: ${e.message}"
                    }
                }
                "wake" -> null.also { watchVoice(context); shell.settings.update { s -> s.copy(wake = Wake.valueOf(text("value").orEmpty())) } }
                "listen" -> null.also { watchVoice(context); shell.voice?.listen() }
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
            agent.state.collect { log(json(it)) }
        }
    }

    /** Also without loudness, or there would be ten lines a second. */
    private fun watchVoice(context: Context) {
        val voice = context.shell.voice ?: return
        if (watchingVoice == null) watchingVoice = context.shell.scope.launch {
            voice.hearing.map { if (it is Hearing.Listening) it.copy(level = 0f) else it }.distinctUntilChanged().collect { log(buildJsonObject { put("hearing", it.toString()) }) }
        }
    }

    companion object {
        private var watchingVoice: Job? = null
        private const val TAG = "PADEBUG"
        /** Logcat cuts a line at about 4000 bytes, and one Chinese letter takes three. */
        private const val PART = 1_000
        /** With every field, also those that have their usual value. */
        private val full = Json { encodeDefaults = true }
        private var watching: Job? = null

        fun log(value: JsonElement) {
            var rest = value.toString()
            while (rest.isNotEmpty()) {
                // An emoji is two characters; cut in the middle it would arrive broken.
                val cut = minOf(PART, rest.length).let { if (rest[it - 1].isHighSurrogate()) it - 1 else it }
                Log.i(TAG, rest.substring(0, cut))
                rest = rest.substring(cut)
            }
        }

        fun json(state: AgentState): JsonObject = buildJsonObject {
            put("phase", state.phase.name)
            put("taskId", state.taskId)
            put("said", state.said)
            put("now", state.now)
            put("steps", full.encodeToJsonElement(ListSerializer(LogLine.serializer()), state.steps))
            put("question", state.question?.let { full.encodeToJsonElement(Question.serializer(), it) } ?: JsonNull)
            put("openQuestion", state.openQuestion?.let { q ->
                buildJsonObject {
                    put("text", q.text)
                    putJsonArray("choices") { q.choices.forEach { add(it) } }
                }
            } ?: JsonNull)
            put("handOver", state.handOver)
            put("ending", state.ending?.let { full.encodeToJsonElement(Ending.serializer(), it) } ?: JsonNull)
            put("usage", full.encodeToJsonElement(Usage.serializer(), state.usage))
            put("replaying", state.replaying)
            put("canSave", state.canSave)
        }
    }
}
