package dev.phoneagent.core.features

import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Detail
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveGate
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Touch

/**
 * Lets a model say "fill in my details" without ever seeing them. Every field goes through [inner], so the safety
 * policy judges each one, and nothing is submitted here.
 */
class DetailsGate(
    private val inner: MoveGate,
    private val reader: ScreenReader,
    private val details: () -> List<Detail>,
    private val brain: suspend () -> Brain?,
) : MoveGate by inner {
    private val fill = DetailsFill()

    override suspend fun pass(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Passage {
        if (move !is Move.OpenPage || move.name != PageNames.FILL_DETAILS) return inner.pass(move, screen, task, lang)
        val zh = lang == Lang.Zh
        suspend fun now() = reader.read(inner.look(withPicture = false), lang)
        val plan = try {
            fill.plan(now(), details(), brain())
        } catch (e: BrainFailure) {
            return Passage.Refused(e.message.orEmpty())
        }
        if (plan.fills.isEmpty()) return Passage.Refused(if (zh) "这一页没有能用主人资料填的空格。" else "Nothing on this page can be filled with the owner's details.")
        var filled = 0
        for (one in plan.fills) {
            val page = now()
            val type = fill.again(one, page) ?: continue
            when (val passage = inner.pass(type, page, task, lang)) {
                is Passage.Moved -> if (passage.touch == Touch.Sent) filled++
                else -> return passage
            }
            inner.awaitRest(quietMs = 150, limitMs = 1_000)
        }
        return if (filled > 0) Passage.Moved(Touch.Sent, Risk.Edit) else Passage.Refused(if (zh) "一个空格也没填进去。" else "None of the fields took the text.")
    }
}
