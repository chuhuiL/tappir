package app.tappir.control

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.view.WindowManager
import app.tappir.core.contract.Approved
import app.tappir.core.contract.Direction
import app.tappir.core.contract.Element
import app.tappir.core.contract.Move
import app.tappir.core.contract.OnlyTheGate
import app.tappir.core.contract.PhoneListener
import app.tappir.core.contract.Point
import app.tappir.core.contract.RawNode
import app.tappir.core.contract.RawScreen
import app.tappir.core.contract.Role
import app.tappir.core.contract.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import kotlin.math.roundToInt

/**
 * Tries out the driver from a computer, without a model. Debug builds only, and only adb may call it:
 *
 *     adb shell am broadcast -n app.tappir/.control.ControlProbe --es do tap --es text 蓝牙
 *
 * Every move is made with a fresh look, like in a task. The answer is one line of JSON with the times in milliseconds.
 */
class ControlProbe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            val answer = try {
                buildJsonObject { run(context, intent) }
            } catch (e: Exception) {
                buildJsonObject { put("error", e.toString()) }
            }
            pending.resultData = answer.toString()
            pending.finish()
        }
    }

    /** Text can come as base64, because quotes and Chinese don't survive every shell. */
    private fun Intent.words(key: String): String? =
        getStringExtra("${key}64")?.let { String(Base64.decode(it, Base64.DEFAULT)) } ?: getStringExtra(key)

    private suspend fun JsonObjectBuilder.run(context: Context, i: Intent) {
        val phone = PhoneControl.instance ?: return put("error", "The service is off").let {}
        when (val what = i.words("do")) {
            "look" -> {
                val screen = timed("lookMs") { phone.look(i.getBooleanExtra("picture", true)) }
                put("app", screen.app); put("name", screen.appName); put("page", screen.page); put("locked", screen.locked)
                put("nodes", screen.nodes.size); put("visible", screen.nodes.count { it.visible })
                put("picture", screen.picture?.let { "${it.width}x${it.height}, ${it.jpeg.size} bytes" })
                // What a model would see, to be fetched with: adb root; adb pull /data/data/app.tappir/cache/NAME
                i.words("keep")?.let { name -> screen.picture?.let { File(context.cacheDir, name).writeBytes(it.jpeg) } }
                put("windows", screen.windows.joinToString { "${it.kind} ${it.app} \"${it.title}\"" })
            }
            "dump" -> {
                val screen = timed("lookMs") { phone.look(true) }
                val folder = checkNotNull(context.getExternalFilesDir("screens"))
                val name = checkNotNull(i.words("name"))
                folder.resolve("$name.json").writeText(json(screen))
                screen.picture?.let { folder.resolve("$name.jpg").writeBytes(it.jpeg) }
                put("app", screen.app); put("nodes", screen.nodes.size); put("picture", screen.picture != null)
            }
            "windows" -> putJsonArray("windows") {
                TreeReader(phone).display().panes.forEach { add(JsonPrimitive("${it.raw} ${it.area} takes ${it.touched}")) }
            }
            "rest" -> put("rested", timed("restMs") { phone.awaitRest(i.getIntExtra("quiet", 250).toLong(), i.getIntExtra("limit", 1500).toLong()) })
            "apps" -> timed("appsMs") { phone.apps() }.let { all ->
                putJsonArray("apps") { all.forEach { add(JsonPrimitive("${it.id}: ${it.name} / ${it.otherNames.joinToString(" / ")}")) } }
            }
            "pages" -> putJsonArray("pages") { phone.pages().forEach { add(JsonPrimitive("${it.name} ${it.values} ${it.risk}")) } }
            "stop" -> phone.stop()
            "pill" -> pill(phone, i.getBooleanExtra("on", true), i.getBooleanExtra("helps", false))
            "listen" -> {
                events.clear()
                phone.listen(object : PhoneListener {
                    override fun ownerTouched() { events += "ownerTouched" }
                    override fun phoneLocked() { events += "phoneLocked" }
                    override fun controlLost(reason: String) { events += "controlLost: $reason" }
                })
            }
            "events" -> put("events", events.joinToString("; ")).also { events.clear() }
            else -> move(phone, i, checkNotNull(what))
        }
    }

    @OptIn(OnlyTheGate::class)
    private suspend fun JsonObjectBuilder.move(phone: PhoneControlService, i: Intent, what: String) {
        val raw = timed("lookMs") { phone.look(i.getBooleanExtra("picture", true)) }
        val text = i.words("text")
        val node = if (i.hasExtra("ref")) raw.nodes[i.getIntExtra("ref", 0)] else text?.let { t ->
            raw.nodes.firstOrNull { it.visible && (it.text == t || it.description == t || it.hint == t || it.viewId.endsWith("/$t")) }
                ?: return put("error", "No \"$t\" on this screen").let {}
        }
        fun at(x: String, y: String) = if (i.hasExtra(x)) Point(i.getFloatExtra(x, 0f).toDouble(), i.getFloatExtra(y, 0f).toDouble()) else null
        val move = when (what) {
            "tap" -> Move.Tap()
            "hold" -> Move.Hold()
            "type" -> Move.Type(text = i.words("say").orEmpty())
            "scroll" -> Move.Scroll(Direction.valueOf(i.words("way") ?: "Down"))
            "drag" -> Move.Drag(checkNotNull(at("x", "y")), checkNotNull(at("x2", "y2")))
            "app" -> Move.OpenApp(checkNotNull(i.words("name")))
            "page" -> Move.OpenPage(
                checkNotNull(i.words("name")),
                VALUES.mapNotNull { key -> i.words("v_$key")?.let { key to it } }.toMap(),
            )
            "back" -> Move.Back
            "home" -> Move.Home
            "enter" -> Move.Enter
            else -> error("Unknown: $what")
        }
        val generation = i.getIntExtra("generation", 0).toLong().takeIf { it > 0 } ?: ++newest
        val approved = Approved(move, screen(raw), node?.let(::element), at("x", "y"), generation)
        // Time for the page to change behind the agent's back.
        delay(i.getIntExtra("wait", 0).toLong())
        val stopAfter = i.getIntExtra("stopAfter", 0).toLong()
        if (stopAfter > 0) Thread { SystemClock.sleep(stopAfter); phone.stop() }.start()
        put("touch", timed("actMs") { phone.act(approved) }.name)
        put("rested", timed("restMs") { phone.awaitRest(250, 5000) })
    }

    /** A red bar over the middle of the page, as a stand-in for the windows of the app. */
    private suspend fun pill(phone: PhoneControlService, on: Boolean, helps: Boolean) = withContext(Dispatchers.Main) {
        val windows = phone.getSystemService(WindowManager::class.java)
        pill?.let(windows::removeViewImmediate)
        pill = null
        PhoneControl.ownWindows = null
        if (!on) return@withContext
        val view = View(phone).apply { setBackgroundColor(Color.RED) }
        val size = phone.resources.displayMetrics
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val params = WindowManager.LayoutParams(size.widthPixels / 2, size.heightPixels / 2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT)
        windows.addView(view, params)
        pill = view
        if (helps) PhoneControl.ownWindows = object : OwnWindows {
            override fun areas(): List<Rect> {
                val at = IntArray(2).also(view::getLocationOnScreen)
                return listOf(Rect(at[0], at[1], at[0] + view.width, at[1] + view.height))
            }

            override suspend fun <T> outOfTheWay(block: suspend () -> T): T {
                show(false)
                try {
                    return block()
                } finally {
                    show(true)
                }
            }

            private suspend fun show(yes: Boolean) {
                withContext(Dispatchers.Main) {
                    params.alpha = if (yes) 1f else 0f
                    params.flags = if (yes) flags else flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    windows.updateViewLayout(view, params)
                }
                delay(50)
            }
        }
    }

    private fun screen(raw: RawScreen) = Screen(raw, raw.page, emptyList(), fingerprint = "")

    private fun element(n: RawNode) = Element(1, n.ref, Role.Item, n.text.ifEmpty { n.description }, box = n.box)

    private suspend fun <T> JsonObjectBuilder.timed(name: String, block: suspend () -> T): T {
        val start = SystemClock.elapsedRealtimeNanos()
        return block().also { put(name, ((SystemClock.elapsedRealtimeNanos() - start) / 1e6).roundToInt()) }
    }

    private companion object {
        val VALUES = listOf(
            "title", "start", "end", "place", "note", "hour", "minute", "label", "days", "seconds",
            "name", "phone", "email", "number", "query", "text", "url",
        )
        val events: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        var newest = System.currentTimeMillis()
        @SuppressLint("StaticFieldLeak") // Debug builds only, and taken away by hand.
        var pill: View? = null
    }
}

/** The raw screen with the names of the contract. Fields that have their default value are left out. */
internal fun json(s: RawScreen): String {
    val head = buildJsonObject {
        put("look", s.look); put("takenAtMs", s.takenAtMs); put("app", s.app); put("appName", s.appName)
        put("page", s.page); put("locked", s.locked)
        putJsonArray("windows") {
            s.windows.forEach { w -> addJsonObject { put("id", w.id); put("kind", w.kind.name); put("app", w.app); put("title", w.title) } }
        }
    }
    val nodes = s.nodes.map(::json)
    // One node per line, so that a difference between two dumps can be read.
    return head.toString().dropLast(1) + ",\"nodes\":[\n" + nodes.joinToString(",\n") + "\n]}\n"
}

private fun json(n: RawNode): JsonObject = buildJsonObject {
    put("ref", n.ref)
    if (n.parent != -1) put("parent", n.parent)
    put("window", n.window)
    put("kind", n.kind.name)
    for ((name, words) in listOf("text" to n.text, "description" to n.description, "hint" to n.hint, "state" to n.state, "viewId" to n.viewId)) {
        if (words.isNotEmpty()) put(name, words)
    }
    put("box", buildJsonArray { listOf(n.box.left, n.box.top, n.box.right, n.box.bottom).forEach { add(JsonPrimitive((it * 1e4).roundToInt() / 1e4)) } })
    val flags = listOf(
        "tappable" to n.tappable, "holdable" to n.holdable, "editable" to n.editable, "scrollable" to n.scrollable,
        "selected" to n.selected, "focused" to n.focused, "secret" to n.secret,
    )
    for ((name, yes) in flags) if (yes) put(name, true)
    n.checked?.let { put("checked", it) }
    if (!n.enabled) put("enabled", false)
    if (!n.visible) put("visible", false)
}
