package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Change
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveGate
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Looks at the phone, and waits for it to come to rest after a move. */
internal class Eyes(
    private val gate: MoveGate,
    private val reader: ScreenReader,
    private val lang: Lang,
    private val withPicture: Boolean,
    private val sources: Sources,
    private val onLook: (Screen) -> Unit,
) {
    /** What the phone shows now, as far as we know. */
    lateinit var screen: Screen
        private set

    /** The last three different screens, newest last. */
    val latest = ArrayDeque<Screen>()

    suspend fun look(): Screen {
        val raw = gate.look(withPicture)
        currentCoroutineContext().ensureActive()
        screen = reader.read(raw, lang)
        sources.saw(screen)
        latest.lastOrNull()?.let { if (it.fingerprint == screen.fingerprint) latest.removeLast() }
        latest += screen
        if (latest.size > 3) latest.removeFirst()
        onLook(screen)
        return screen
    }

    /**
     * Waits for rest, looks and compares. "Nothing changed" is said only after three looks: a stale look
     * is what makes agents add or delete twice. After something [serious], such as a message, it waits longer still.
     */
    suspend fun settle(before: Screen, move: Move, typed: Map<String, String>, serious: Boolean = false): Change {
        val opens = move is Move.OpenApp || move is Move.OpenPage || move == Move.Home
        delay(if (opens) 300 else 120)
        if (opens) gate.awaitRest(400, 5_000) else gate.awaitRest(250, 1_500)
        var change = compare(before, move, typed)
        for (pause in if (serious) LOOK_AGAIN + LOOK_LONGER else LOOK_AGAIN) {
            if (!change.nothing || move is Move.Wait) break
            delay(pause)
            change = compare(before, move, typed)
        }
        var rounds = 0
        while (rounds++ < 3 && stillLoading(before)) {
            delay(500)
            gate.awaitRest(500, 3_000)
            change = compare(before, move, typed)
        }
        return change
    }

    private suspend fun compare(before: Screen, move: Move, typed: Map<String, String>) = reader.compare(before, look(), move, typed, lang)

    private fun stillLoading(before: Screen): Boolean =
        screen.blind && !before.blind || screen.elements.any { it.text.length <= 12 && LOADING.containsMatchIn(it.text) }

    private companion object {
        val LOOK_AGAIN = listOf(700L, 800L)
        val LOOK_LONGER = listOf(1_500L, 2_500L)
        val LOADING = Regex("加载中|正在加载|载入中|请稍[候等]|^loading|please wait", RegexOption.IGNORE_CASE)
    }
}
