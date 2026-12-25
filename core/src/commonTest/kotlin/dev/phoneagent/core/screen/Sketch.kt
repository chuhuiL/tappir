package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.Screen
import kotlinx.datetime.TimeZone

/** Draws a raw screen from top to bottom. Heights are in thousandths of the display. */
class Sketch(private val window: Int = 0) {
    val nodes = mutableListOf<RawNode>()
    private var parent = -1
    private var y = 0.05

    fun at(top: Double) { y = top }

    fun node(
        kind: NodeKind, text: String = "", height: Int = 50, left: Double = 0.05, right: Double = 0.95, top: Double = y, inParent: Boolean = parent >= 0,
        edit: RawNode.() -> RawNode = { this }, inside: Sketch.() -> Unit = {},
    ): RawNode {
        val outer = parent
        val node = RawNode(window * 1000 + nodes.size + 1, if (inParent) outer else -1, window, kind, text, box = Box(left, top, right, top + height / 1000.0)).edit()
        nodes += node
        parent = node.ref
        val after = top + height / 1000.0
        y = top
        inside()
        parent = outer
        y = after
        return node
    }

    fun text(s: String, height: Int = 20, left: Double = 0.05, right: Double = 0.7, top: Double = y, edit: RawNode.() -> RawNode = { this }) =
        node(NodeKind.Text, s, height, left, right, top, edit = edit)

    fun title(s: String) = node(NodeKind.Title, s, 40, top = 0.05)

    fun button(s: String, left: Double = 0.05, right: Double = 0.95, top: Double = y, id: String = "") =
        node(NodeKind.Button, s, 50, left, right, top, edit = { copy(tappable = true, viewId = id) })

    /** A row the way Android builds it: the texts are nodes of their own. */
    fun row(vararg texts: String, id: String = "", height: Int = 50, more: Sketch.() -> Unit = {}) =
        node(NodeKind.Item, height = height, edit = { copy(tappable = true, viewId = id) }) {
            val top = y
            for (t in texts) text(t, height / (texts.size + 1))
            at(top)
            more()
        }

    fun switch(on: Boolean?, tappable: Boolean = true, text: String = "", id: String = "") =
        node(NodeKind.Toggle, text, 40, 0.8, 0.93, edit = { copy(checked = on, tappable = tappable, viewId = id) })

    fun field(content: String = "", hint: String = "", description: String = "", left: Double = 0.05, right: Double = 0.95, top: Double = y, id: String = "", focused: Boolean = false, secret: Boolean = false) =
        node(NodeKind.Input, content, 50, left, right, top, edit = {
            copy(hint = hint, description = description, tappable = true, editable = true, viewId = id, focused = focused, secret = secret)
        })

    fun list(height: Int = 800, inside: Sketch.() -> Unit) = node(NodeKind.List, height = height, left = 0.0, right = 1.0, edit = { copy(scrollable = true) }, inside = inside)
}

val reader = DefaultScreenReader { TimeZone.UTC }

fun raw(app: String = "app", name: String = "应用", page: String = "", at: Long = 0, windows: List<RawWindow> = emptyList(), vararg sketches: Sketch) =
    RawScreen(1, at, app, name, page, windows, sketches.flatMap { it.nodes })

fun screen(app: String = "app", name: String = "应用", page: String = "", at: Long = 0, lang: Lang = Lang.Zh, draw: Sketch.() -> Unit): Screen =
    reader.read(raw(app, name, page, at, sketches = arrayOf(Sketch().apply(draw))), lang)

val Screen.texts: List<String> get() = elements.map { it.text }

fun Screen.named(text: String): Element = elements.single { it.text == text }

fun rendered(screen: Screen, lang: Lang = Lang.Zh) = render(screen, lang).lines().drop(1)
