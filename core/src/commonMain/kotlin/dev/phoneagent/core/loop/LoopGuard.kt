package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveKind
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.kind

/**
 * Breaks loops in three stages: say so, take the dead thing away for a few steps, end the task.
 * Telling is not enough for a small model: ours pressed a button it was told is dead, every time.
 */
internal class LoopGuard(private val words: Words, private val strong: Boolean, private val limits: Limits) {
    private val strikes = mutableMapOf<String, Int>()
    /** Key to the last step in which it is away. */
    private val bans = mutableMapOf<String, Int>()
    private val recent = ArrayDeque<String>()
    private val visits = mutableMapOf<String, Int>()
    private var here = ""
    private var pingPong = 0
    private var idle = 0
    private var stalled = false

    /** Warned again and again and the screen never changed. Long enough for a ban to end and be tried once more. */
    val stuck: Boolean get() = idle > limits.banSteps + if (strong) 3 else 2

    fun arrived(screen: Screen) {
        here = screen.fingerprint
        recent += here
        visits[here] = 1
    }

    fun banned(move: Move, element: Element?, screen: Screen, step: Int): Boolean =
        step <= (bans[key(move, element, screen)] ?: 0) || step <= (bans[move.kind.name] ?: 0)

    fun dead(screen: Screen, step: Int): Set<Int> = screen.elements.filter { e ->
        e.number > 0 && banned(if (e.canType) Move.Type(e.number, "") else Move.Tap(e.number), e, screen, step)
    }.map { it.number }.toSet()

    /** Kinds that make no sense right now. */
    fun bannedKinds(screen: Screen, step: Int): Set<MoveKind> = buildSet {
        for (m in listOf(Move.Back, Move.Home, Move.Enter, Move.Wait(), Move.ReadList)) if (banned(m, null, screen, step)) add(m.kind)
        val noScroll = Direction.entries.count { banned(Move.Scroll(it), null, screen, step) }
        // A small brain can't be offered half a scroll, so it loses all of it for these few steps.
        if (noScroll >= if (strong) 2 else 1) add(MoveKind.Scroll)
    }

    /**
     * After a refusal. [deadEnd]: the same move will be refused again, so a small brain, which would try it again,
     * isn't offered it for a while.
     */
    fun refused(move: Move, element: Element?, screen: Screen, step: Int, deadEnd: Boolean) {
        idle++
        if (deadEnd && !strong) bans[key(move, element, screen)] = step + limits.banSteps
    }

    /** After every move that reached the phone. Returns a warning for the model, or null. */
    fun moved(move: Move, did: String, element: Element?, before: Screen, after: Screen, worked: Boolean, progress: Boolean, step: Int): String? {
        val key = key(move, element, before)
        var notice: String? = null
        if (worked) {
            strikes.remove(key)
            idle = 0
        } else {
            val n = (strikes[key] ?: 0) + 1
            val most = if (move is Move.Wait) 3 else 2
            strikes[key] = n
            idle++
            if (n >= most) {
                notice = words.noEffect(did, n)
                if (!strong || n > most) {
                    bans[key] = step + limits.banSteps
                    strikes[key] = n - 1 // one more chance afterwards
                }
            }
        }
        return notice ?: if (progress) { fresh(after); null } else wandering(after, step)
    }

    /** True once for every stretch without progress. */
    fun stalled(sinceProgress: Int): Boolean {
        val before = stalled
        stalled = sinceProgress >= limits.stallWarning
        return stalled && !before
    }

    private fun fresh(after: Screen) {
        recent.clear()
        visits.clear()
        pingPong = 0
        arrived(after)
    }

    private fun wandering(after: Screen, step: Int): String? {
        val now = after.fingerprint
        val entered = now != here
        here = now
        recent += now
        if (recent.size > 8) recent.removeFirst()
        if (recent.size == 8 && recent.toSet().size == 2 && recent.zipWithNext().count { (a, b) -> a != b } >= 4) {
            recent.clear()
            if (++pingPong > 1) bans[MoveKind.Back.name] = step + 3
            return words.backAndForth()
        }
        if (!entered) return null
        val n = (visits[now] ?: 0) + 1
        visits[now] = n
        return if (n == 4) words.seenOften(after.title, after.elements.map { it.text }.filter { it.isNotBlank() }.take(6)) else null
    }

    private fun key(move: Move, e: Element?, screen: Screen): String {
        val what = when {
            e != null -> {
                val same = screen.elements.filter { it.role == e.role && it.text == e.text && it.viewId == e.viewId }
                "${e.role}|${e.text}|${e.viewId}|${same.indexOf(e)}"
            }
            move is Move.Tap -> spot(move.at)
            move is Move.Hold -> spot(move.at)
            move is Move.Drag -> spot(move.from) + spot(move.to)
            move is Move.Scroll -> move.direction.name
            move is Move.OpenApp -> move.name
            move is Move.OpenPage -> move.name + move.values
            else -> ""
        }
        return "${screen.fingerprint}|${move.kind}|$what"
    }

    private fun spot(p: Point?) = if (p == null) "" else "${(p.x * 20).toInt()},${(p.y * 20).toInt()};"
}
