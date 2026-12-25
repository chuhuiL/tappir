package dev.phoneagent.app.shell

import android.util.Log
import dev.phoneagent.app.R
import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.MoveGate
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.Picture
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenActions
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.Suggestion
import dev.phoneagent.core.contract.SystemClock
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Touch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

class Found(val screen: Screen, val pages: List<Suggestion>)

/**
 * 看一眼就办: one look, one model call, then one page that is already filled in. The owner presses save there.
 * Works on the app in front and on text or a picture from the share sheet. Whatever goes wrong comes out as a
 * [BrainFailure] with words for the owner.
 */
class LookAndDo(
    private val gate: MoveGate,
    private val reader: ScreenReader,
    private val actions: ScreenActions,
    private val brain: () -> Brain?,
    private val lang: () -> Lang,
    private val words: Words,
    private val clock: Clock = SystemClock,
) {
    /** [looked] is called as soon as the page was read; from then on our own windows may be shown again. */
    suspend fun here(looked: () -> Unit): Found = inWords {
        val brain = brainOrFail()
        delay(150) // The card and the keyboard are on their way out.
        gate.awaitRest(quietMs = 250, limitMs = 1500)
        val raw = gate.look(withPicture = brain.info.seesPictures)
        looked()
        val screen = reader.read(raw, lang())
        Found(screen, actions.suggest(screen, brain, lang()))
    }

    suspend fun inText(text: String): Found = inWords {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_LINES)
        val nodes = lines.mapIndexed { i, line ->
            val top = i.toDouble() / MAX_LINES
            RawNode(ref = i, kind = NodeKind.Text, text = line, box = Box(0.05, top, 0.95, top + 1.0 / MAX_LINES))
        }
        suggest(RawScreen(0, clock.nowMs(), "", words(R.string.shell_shared), nodes = nodes))
    }

    suspend fun inPicture(picture: Picture): Found = inWords {
        if (!brainOrFail().info.seesPictures) throw BrainFailure(BrainFailure.Kind.NoPictures, words(R.string.shell_no_pictures))
        suggest(RawScreen(0, clock.nowMs(), "", words(R.string.shell_shared), picture = picture))
    }

    /** The accessibility service may be switched off in the middle, for example. */
    private suspend fun inWords(look: suspend () -> Found): Found =
        try {
            look()
        } catch (e: CancellationException) {
            throw e
        } catch (e: BrainFailure) {
            throw e
        } catch (e: Exception) {
            Log.w("LookAndDo", "Failed", e)
            throw BrainFailure(BrainFailure.Kind.Other, words(R.string.shell_look_failed))
        }

    private suspend fun suggest(raw: RawScreen): Found {
        val screen = reader.read(raw, lang())
        return Found(screen, actions.suggest(screen, brainOrFail(), lang()))
    }

    /** Null when the page opened, otherwise why not. Goes through the same gate as every other move. */
    suspend fun open(found: Found, page: Suggestion): String? {
        gate.open()
        val task = TaskRecord(id = "look-${clock.nowMs()}", said = page.title, lang = lang(), startedAtMs = clock.nowMs())
        return when (val passage = gate.pass(page.open, found.screen, task, lang())) {
            is Passage.Moved -> if (passage.touch == Touch.Sent || passage.touch == Touch.Unsure) null else words(R.string.shell_page_failed)
            is Passage.Refused -> passage.why
            is Passage.Declined, is Passage.HandedBack, Passage.Interrupted -> null
        }
    }

    private fun brainOrFail(): Brain = brain() ?: throw BrainFailure(BrainFailure.Kind.Key, words(R.string.shell_no_brain))

    private companion object {
        const val MAX_LINES = 60
    }
}
