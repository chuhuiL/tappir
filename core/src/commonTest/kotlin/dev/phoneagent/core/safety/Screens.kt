package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.WindowKind

private val nowhere = Box(0.0, 0.0, 0.0, 0.0)

private fun e(role: Role, text: String, tap: Boolean, hint: String = "", content: String = "", on: Boolean? = null, selected: Boolean = false, focused: Boolean = false, secret: Boolean = false, id: String = "") =
    Element(0, 0, role, text, hint, content, on, selected, focused, secret, id, nowhere, canTap = tap, canType = role == Role.Input)

internal fun button(text: String, id: String = "") = e(Role.Button, text, true, id = id)
internal fun icon(text: String = "", id: String = "") = e(Role.Icon, text, true, id = id)
internal fun item(text: String) = e(Role.Item, text, true)
internal fun tab(text: String, selected: Boolean = false) = e(Role.Tab, text, true, selected = selected)
internal fun toggle(text: String, on: Boolean = false) = e(Role.Toggle, text, true, on = on)
internal fun radio(text: String, on: Boolean = false) = e(Role.Radio, text, true, on = on)
internal fun title(text: String) = e(Role.Title, text, false)
internal fun text(text: String) = e(Role.Text, text, false)
internal fun input(label: String, content: String = "", hint: String = "", focused: Boolean = false, secret: Boolean = false, id: String = "") =
    e(Role.Input, label, true, hint, content, focused = focused, secret = secret, id = id)

internal fun row(vararg cells: Element) = cells.toList()
internal fun keys(vararg rows: String) = rows.map { r -> r.split(' ').map { button(it) } }

/** Rows from top to bottom, cells of a row side by side. Numbers go to everything that can be used, as in the app. */
internal fun page(
    app: String, appName: String, vararg rows: List<Element>,
    dialog: Boolean = false, blind: Boolean = false, locked: Boolean = false, window: WindowKind = WindowKind.App, look: Long = 1, at: Long = 0,
): Screen {
    var number = 0
    var ref = 0
    val elements = rows.flatMapIndexed { r, cells ->
        cells.mapIndexed { c, cell ->
            val w = 0.96 / cells.size
            cell.copy(number = if (cell.canTap || cell.canType) ++number else 0, ref = ++ref, box = Box(0.02 + c * w, 0.03 + r * 0.06, 0.02 + (c + 1) * w, 0.085 + r * 0.06))
        }
    }
    val nodes = elements.map { RawNode(it.ref, window = 1, text = it.text, box = it.box) }
    val raw = RawScreen(look, at, app, appName, windows = listOf(RawWindow(1, window, app)), nodes = nodes, locked = locked)
    return Screen(raw, appName, elements, dialogOpen = dialog, fingerprint = elements.joinToString { it.text + it.content + it.on }, blind = blind)
}

internal fun Screen.number(text: String) = elements.first { it.number > 0 && it.text == text }.number
internal fun Screen.tap(text: String, target: String = "") = Move.Tap(number(text), target = target)

internal fun task(typed: Map<String, String> = emptyMap(), said: String = "", notes: List<String> = emptyList()) =
    TaskRecord("t", said, Lang.Zh, 0, typed = typed, notes = notes)
