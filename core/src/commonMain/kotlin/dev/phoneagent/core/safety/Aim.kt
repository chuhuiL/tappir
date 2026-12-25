// The checks (same row, ticking digits, mostly the same page) follow OpenPhoneUse, app/src/main/java/com/phoneuse/agent/ToolExecutor.kt, revision c178889af0, MIT. Changed: written anew for our types.
package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import kotlin.math.abs

/** A move and what it points at on the newest screen. */
internal class Aim(val move: Move, val screen: Screen, val element: Element? = null, val point: Point? = null)

/** True for moves that mean the same on every screen. */
internal val Move.anywhere: Boolean
    get() = this is Move.OpenApp || this is Move.OpenPage || this == Move.Home || this is Move.Wait

/**
 * Finds on [now] what [move] pointed at when it was chosen on [then]. Null when the page is another one, or when the
 * target is gone, has become something else, or can't be told apart from a neighbour.
 */
internal fun aim(move: Move, then: Screen, now: Screen): Aim? {
    if (move.anywhere) return Aim(move, now)
    if (then.app != now.app || then.dialogOpen != now.dialogOpen || noDigits(then.title) != noDigits(now.title)) return null
    return when (move) {
        is Move.Tap -> touch(move.element, move.at, then, now) { n -> move.copy(element = n) }
        is Move.Hold -> touch(move.element, move.at, then, now) { n -> move.copy(element = n) }
        is Move.Type -> if (move.element > 0) touch(move.element, null, then, now) { n -> move.copy(element = n) } else focusKept(then, now) { Aim(move, now, it) }
        is Move.Scroll -> if (move.element > 0) touch(move.element, null, then, now) { n -> move.copy(element = n) } else Aim(move, now)
        is Move.Drag -> if (sameSpot(move.from, then, now) && sameSpot(move.to, then, now)) Aim(move, now, null, move.from) else null
        Move.Enter -> focusKept(then, now) { Aim(move, now, it) }
        else -> Aim(move, now)
    }
}

private fun touch(number: Int, at: Point?, then: Screen, now: Screen, renumbered: (Int) -> Move): Aim? {
    if (number <= 0) return at?.takeIf { sameSpot(it, then, now) }?.let { Aim(renumbered(0), now, null, it) }
    val twin = then.element(number)?.let { twin(it, then, now) } ?: return null
    return Aim(renumbered(twin.number), now, twin)
}

/** The cursor may have arrived since, but it must not have moved to another field. */
private fun focusKept(then: Screen, now: Screen, made: (Element?) -> Aim): Aim? {
    val before = then.elements.firstOrNull { it.focused }
    val after = now.elements.firstOrNull { it.focused }
    return if (before == null || after != null && alike(before, after)) made(after) else null
}

/** The same thing apart from its place. Typed content may differ: the policy reads it again. */
private fun alike(a: Element, b: Element) =
    a.role == b.role && a.text == b.text && a.viewId == b.viewId && a.on == b.on && a.secret == b.secret

/** 跳过 5 and 跳过 4 are the same button. The keys 5 and 4 are not. */
private fun sameWords(a: Element, b: Element) =
    a.text == b.text || noDigits(a.text) == noDigits(b.text) && a.text.any { it.isLetter() }

private fun samePlace(a: Element, b: Element) =
    abs(a.box.center.x - b.box.center.x) < 0.03 && abs(a.box.center.y - b.box.center.y) < 0.02

private fun twin(e: Element, then: Screen, now: Screen): Element? {
    val same = now.elements.filter { it.number > 0 && alike(it, e) }
    val named = Label(e.text).let { if (it.blank) e.viewId.isNotEmpty() else !neutral(it) }
    val clear = named && same.size == 1 && then.elements.count { alike(it, e) } == 1
    if (clear) return same.first()
    // A 删除 in every row, an icon without a name, a countdown such as 跳过 5: the place and the row must agree as well.
    return now.elements.filter {
        it.number > 0 && it.role == e.role && it.viewId == e.viewId && it.on == e.on && it.secret == e.secret &&
            sameWords(it, e) && samePlace(it, e) && beside(it, now) == beside(e, then)
    }.singleOrNull()?.takeIf { mostlySame(then, now) }
}

private fun beside(e: Element, screen: Screen): List<String> =
    screen.elements.filter { it !== e && it.role != Role.Input && it.box.height < 0.2 && sameRow(it.box, e.box) }.map { noDigits(it.text) }

private fun sameSpot(p: Point, then: Screen, now: Screen): Boolean {
    val a = then.at(p)
    val b = now.at(p)
    if (a == null || b == null) return a == null && b == null && mostlySame(then, now)
    return a.role == b.role && a.viewId == b.viewId && sameWords(a, b) && beside(a, then) == beside(b, now) && mostlySame(then, now)
}

/** At least half of the texts are still there. A dialog that asks something else is another page. */
private fun mostlySame(then: Screen, now: Screen): Boolean {
    if (then.fingerprint == now.fingerprint) return true
    val before = words(then)
    val after = words(now)
    if (then.dialogOpen) return before == after
    return before.count { it in after } * 2 >= before.size && after.count { it in before } * 2 >= after.size
}

private fun words(screen: Screen) = screen.elements.map { noDigits(it.text) }.filter { it.isNotBlank() }.toSet()

private fun noDigits(text: String) = text.filterNot { it.isDigit() }.trim()
