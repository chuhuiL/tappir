package dev.phoneagent.core.real

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.WindowKind
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** Screens that the debug build wrote with ControlProbe on a real Android system. */
object Dumps {
    private val folder = File("src/commonTest/resources/screens")

    fun names(): List<String> = folder.list().orEmpty().filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.sorted()

    fun load(name: String): RawScreen = read(File(folder, "$name.json"))

    fun read(file: File): RawScreen {
        val o = Json.parseToJsonElement(file.readText()).jsonObject
        fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
        fun JsonObject.num(k: String, otherwise: Int) = this[k]?.jsonPrimitive?.int ?: otherwise
        fun JsonObject.yes(k: String, otherwise: Boolean = false) = this[k]?.jsonPrimitive?.booleanOrNull ?: otherwise
        return RawScreen(
            o["look"]?.jsonPrimitive?.long ?: 1, o["takenAtMs"]?.jsonPrimitive?.long ?: 0, o.str("app"), o.str("appName"), o.str("page"),
            windows = o["windows"]?.jsonArray.orEmpty().map { w -> w.jsonObject.let { RawWindow(it.num("id", 0), WindowKind.valueOf(it.str("kind")), it.str("app"), it.str("title")) } },
            nodes = o.getValue("nodes").jsonArray.map { it.jsonObject }.map { n ->
                val b = n.getValue("box").jsonArray.map { it.jsonPrimitive.double }
                RawNode(
                    n.num("ref", 0), n.num("parent", -1), n.num("window", 0), NodeKind.valueOf(n.str("kind").ifEmpty { "Other" }),
                    n.str("text"), n.str("description"), n.str("hint"), n.str("state"), n.str("viewId"), Box(b[0], b[1], b[2], b[3]),
                    n.yes("tappable"), n.yes("holdable"), n.yes("editable"), n.yes("scrollable"), n["checked"]?.jsonPrimitive?.booleanOrNull,
                    n.yes("selected"), n.yes("focused"), n.yes("enabled", true), n.yes("secret"), n.yes("visible", true),
                )
            },
            locked = o["locked"]?.jsonPrimitive?.boolean ?: false,
        )
    }
}
