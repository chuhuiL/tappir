package dev.phoneagent.core.features

import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.CheckInput
import dev.phoneagent.core.contract.Detail
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.OneShot
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.StepInput
import dev.phoneagent.core.contract.TaskRecord

/**
 * The last thing before a model. Wherever one of the owner's saved details turns up, the model reads its label
 * instead, and the picture of such a screen is held back. What the owner said in the request itself stays.
 */
class PrivateBrain(private val inner: Brain, private val details: () -> List<Detail>) : Brain {
    override val info get() = inner.info

    override suspend fun step(input: StepInput) = Mask(input.task).let {
        val shown = input.copy(task = it.task(input.task), screen = it.screen(input.screen), notice = input.notice?.let(it::text), hints = input.hints.map(it::text))
        // Without a word about it, a model took ‹税号› for an empty form and searched the whole phone for the number.
        inner.step(if (shown == input) shown else shown.copy(hints = listOf(if (input.task.lang == Lang.Zh) EXPLAINED_ZH else EXPLAINED_EN) + shown.hints))
    }

    override suspend fun check(input: CheckInput) = Mask(input.task).let {
        inner.check(input.copy(task = it.task(input.task), lastScreens = input.lastScreens.map(it::screen), answer = it.text(input.answer)))
    }

    override suspend fun ask(shot: OneShot) = Mask(null).let {
        inner.ask(shot.copy(instruction = it.text(shot.instruction), screen = shot.screen?.let(it::screen)))
    }

    private inner class Mask(task: TaskRecord?) {
        private val said = task?.run { squeeze((listOf(said) + ownerSaid + blanks.values).joinToString("\n")) }.orEmpty()
        /** Longest first: an address contains its own city. */
        private val hidden = details().filter { squeeze(it.value).length >= 3 && squeeze(it.value) !in said }.sortedByDescending { it.value.length }
            .map { d -> Regex(squeeze(d.value).map { Regex.escape(it.toString()) }.joinToString(GAP), RegexOption.IGNORE_CASE) to "‹${d.label}›" }

        fun text(s: String): String = hidden.fold(s) { now, (value, label) -> value.replace(now) { label } }

        fun screen(s: Screen): Screen {
            val elements = s.elements.map { it.copy(text = text(it.text), hint = text(it.hint), content = text(it.content)) }
            if (elements == s.elements && text(s.title) == s.title) return s
            val raw = s.raw.run { RawScreen(look, takenAtMs, app, appName, text(page), locked = locked) }
            return Screen(raw, text(s.title), elements, s.dialogOpen, s.moreBelow, s.fingerprint, s.blind)
        }

        fun task(t: TaskRecord): TaskRecord = if (hidden.isEmpty()) t else t.copy(
            goals = t.goals.map { it.copy(text = text(it.text)) },
            notes = t.notes.map(::text),
            log = t.log.map { l -> l.copy(move = move(l.move), did = text(l.did), result = text(l.result)).let { if (it == l) l else it.copy(trace = null) } },
            submitted = t.submitted.map { it.copy(fields = fields(it.fields)) },
            typed = fields(t.typed),
            pages = t.pages.map(::text),
        )

        private fun fields(f: Map<String, String>) = f.entries.associate { text(it.key) to text(it.value) }

        private fun move(m: Move): Move = when (m) {
            is Move.Type -> m.copy(text = text(m.text), target = text(m.target))
            is Move.Tap -> m.copy(target = text(m.target))
            is Move.Hold -> m.copy(target = text(m.target))
            is Move.OpenPage -> m.copy(values = m.values.mapValues { text(it.value) })
            else -> m
        }
    }

    private companion object {
        const val EXPLAINED_ZH = "‹税号› 这样写的，是主人存好的资料。为了隐私只给你看名字，手机上已经是真实内容，算填好了。不用再找，也不要照着打。"
        const val EXPLAINED_EN = "Words like ‹tax number› stand for the owner's saved details. You see only their names, for privacy; the phone holds the real content, so they count as filled in. Don't look for them and don't type them."
        /** Forms like to put gaps into numbers. */
        const val GAP = "[\\s\\-]*"
        fun squeeze(s: String) = s.filterNot { it.isWhitespace() || it == '-' }
    }
}
