package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveKind
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.kind

/**
 * Takes the detours out of a finished task. A step is dropped only when leaving it out can't change the result:
 * it had no effect, it was undone at once, or it was plain walking around.
 */
internal object Detours {
    private val phoneMoves = setOf(
        MoveKind.Tap, MoveKind.Hold, MoveKind.Type, MoveKind.Scroll, MoveKind.Drag,
        MoveKind.OpenApp, MoveKind.OpenPage, MoveKind.Back, MoveKind.Home, MoveKind.Enter,
    )

    /** Labels that close a pop-up and mean nothing else. "关闭" is missing on purpose: it also means "turn off". */
    private val closers = setOf(
        "知道了", "我知道了", "以后再说", "稍后", "稍后再说", "暂不", "暂不更新", "不了", "不了谢谢", "跳过", "×", "✕",
        "got it", "not now", "later", "maybe later", "no thanks", "skip", "dismiss", "remind me later",
    )
    private val exits = setOf("取消", "返回", "向上导航", "转到上一层级", "cancel", "back", "go back", "navigate up")

    fun isPhoneMove(line: LogLine) = line.move.kind in phoneMoves

    /** [said] guards words that mean something in the request: in "跳过这首歌" 跳过 is no pop-up. */
    fun drop(log: List<LogLine>, said: String): List<LogLine> {
        var steps = closedPopUps(said.lowercase(), log.filter { it.worked && (isPhoneMove(it) || it.move is Move.HandOver) })
        while (true) {
            val shorter = beforeFreshStart(roundTrips(typedTwice(switchedTwice(steps))))
            if (shorter.size == steps.size) return shorter
            steps = shorter
        }
    }

    /** The step before a pop-up led to the page that was there once the pop-up was gone. */
    private fun closedPopUps(said: String, steps: List<LogLine>): List<LogLine> = steps.fold(emptyList()) { kept, line ->
        val last = kept.lastOrNull()
        when {
            !closesPopUp(line) || label(line) in said -> kept + line
            last?.trace == null || line.trace?.after == null -> kept
            else -> kept.dropLast(1) + last.copy(trace = last.trace.copy(after = line.trace.after))
        }
    }

    private fun closesPopUp(line: LogLine) = line.move is Move.Tap && line.risk == Risk.Look && label(line) in closers

    /** Went into a page and left it again by the way it came. */
    private fun roundTrips(steps: List<LogLine>): List<LogLine> {
        for (from in steps.indices) {
            val home = steps[from].trace?.before ?: continue
            if (samePage(home, steps[from].trace?.after)) continue
            for (to in steps.lastIndex downTo from + 1) {
                val trip = steps.subList(from, to + 1)
                if (samePage(home, steps[to].trace?.after) && leaves(steps[to]) && trip.none(::hasEffect)) return steps.take(from) + steps.drop(to + 1)
            }
        }
        return steps
    }

    /** Opening an app or a page works from anywhere, so the walking around before it was not needed. */
    private fun beforeFreshStart(steps: List<LogLine>): List<LogLine> {
        val start = steps.indices.lastOrNull { i -> i > 0 && fromAnywhere(steps[i].move) && !hasEffect(steps[i - 1]) } ?: return steps
        val keep = steps.take(start).indexOfLast(::hasEffect) + 1
        return steps.take(keep) + steps.drop(start)
    }

    /** Typing replaces the whole field and a slider stays where it was left, so only the last time counts. */
    private fun typedTwice(steps: List<LogLine>): List<LogLine> = steps.filterIndexed { i, line ->
        when (line.move) {
            is Move.Type -> steps.drop(i + 1).takeWhile { it.move is Move.Type }.none { sameThing(line, it) }
            is Move.Drag -> Sliders.wanted(line)?.first.let { name -> name == null || steps.drop(i + 1).takeWhile { it.move is Move.Drag }.none { Sliders.wanted(it)?.first == name } }
            else -> true
        }
    }

    /** On and off again right away: a slip. */
    private fun switchedTwice(steps: List<LogLine>): List<LogLine> {
        val i = steps.indices.firstOrNull { i ->
            i + 1 < steps.size && Switches.wanted(steps[i]) != null && sameThing(steps[i], steps[i + 1]) &&
                Switches.wanted(steps[i + 1]).let { it != null && it != Switches.wanted(steps[i]) }
        } ?: return steps
        return steps.take(i) + steps.drop(i + 2)
    }

    fun hasEffect(line: LogLine): Boolean {
        if (line.risk > Risk.Look || line.move is Move.HandOver || (line.move as? Move.OpenPage)?.values?.isNotEmpty() == true) return true
        val role = line.trace?.selector?.role
        return when (line.move) {
            is Move.Drag -> true
            // A tap that left the page as it is may have chosen something on it.
            is Move.Tap, is Move.Hold -> role == Role.Toggle || role == Role.Radio || role == Role.Slider ||
                (role != Role.Input && (line.trace?.after == null || samePage(line.trace.before, line.trace.after)))
            else -> false
        }
    }

    private fun leaves(line: LogLine) = line.move == Move.Back || line.move == Move.Home || (line.move is Move.Tap && label(line) in exits)

    private fun label(line: LogLine) = (line.trace?.selector?.text ?: line.move.target).trim().trimEnd('。', '!', '！', '.').lowercase()

    private fun sameThing(a: LogLine, b: LogLine): Boolean {
        val x = a.trace?.selector ?: return false
        val y = b.trace?.selector ?: return false
        return x.role == y.role && x.text == y.text && x.viewId == y.viewId && x.near == y.near && x.nth == y.nth && samePage(a.trace.before, b.trace.before)
    }

    fun fromAnywhere(move: Move) = move is Move.OpenApp || move is Move.OpenPage || move == Move.Home

    fun samePage(a: PageMark?, b: PageMark?): Boolean {
        if (a == null || b == null || a.app != b.app || a.title != b.title) return false
        if (a.landmarks.isEmpty() || b.landmarks.isEmpty()) return a.title.isNotEmpty() && a.landmarks.size == b.landmarks.size
        val common = a.landmarks.count { it in b.landmarks }
        return common * 2 >= minOf(a.landmarks.size, b.landmarks.size)
    }
}

/** Tapping a switch turns it over, so a saved step has to know which way it should end up. */
internal object Switches {
    private val turned = Regex("([^；;]*?)[:：]? ?(?:开|关|on|off) ?(?:→|->) ?(开|关|on|off)", RegexOption.IGNORE_CASE)
    private val already = Regex("已经是(开|关)的|was already (on|off)", RegexOption.IGNORE_CASE)

    /** The state after this step, read from the result that code wrote. Null when it is not a switch or not known. */
    fun wanted(line: LogLine): Boolean? {
        if (line.move !is Move.Tap) return null
        already.find(line.result)?.let { return isOn(it.groupValues[1] + it.groupValues[2]) }
        val tapped = line.trace?.selector
        val name = tapped?.text.orEmpty().ifEmpty { line.move.target }.substringBefore(" · ")
        val all = turned.findAll(line.result).map { it.groupValues[1].trim() to isOn(it.groupValues[2]) }.toList()
        // One switch may move others with it. The one that was tapped counts.
        val own = all.filter { name.isNotEmpty() && it.first.endsWith(name, ignoreCase = true) }
        return own.ifEmpty { if (tapped?.role == Role.Toggle) all else own }.map { it.second }.distinct().singleOrNull()
    }

    private fun isOn(word: String) = word == "开" || word.equals("on", ignoreCase = true)
}

/**
 * A slider is saved as its name and the percentage it ended at, taken from the result that code wrote. The way of the
 * finger is worth nothing on another phone; the walker drags, reads the value and corrects.
 */
internal object Sliders {
    private val moved = Regex("([^；;:：]*)[:：] ?[0-9]{1,3} ?% ?(?:→|->) ?([0-9]{1,3}) ?%")
    private val already = Regex("[「“](.*)[」”](?:已经是| was already at) ?([0-9]{1,3})%")
    private val percent = Regex("([0-9]{1,3}) ?%")

    fun wanted(line: LogLine): Pair<String, Int>? {
        val drag = line.move as? Move.Drag ?: return null
        fun nameIn(m: MatchResult) = m.groupValues[1].substringAfterLast(". ").trim()
        // Turning the ringtone down takes the notifications along. The one under the finger is the one that was meant.
        val all = moved.findAll(line.result).toList()
        val m = already.find(line.result) ?: all.singleOrNull() ?: all.singleOrNull { nameIn(it).isNotEmpty() && drag.target.contains(nameIn(it), ignoreCase = true) } ?: return null
        val name = nameIn(m)
        return (name to m.groupValues[2].toInt()).takeIf { name.isNotEmpty() && it.second <= 100 }
    }

    fun move(percent: Int) = Move.Drag(Point(0.0, 0.0), Point(percent / 100.0, 0.0), "$percent%")

    /** The percentage of a saved step, or null when the step is no slider. */
    fun percent(move: Move): Int? = (move as? Move.Drag)?.let { percent(it.target) }?.takeIf { move == move(it) }

    fun percent(text: String): Int? = percent.matchEntire(text.trim())?.groupValues?.get(1)?.toInt()?.takeIf { it <= 100 }
}
