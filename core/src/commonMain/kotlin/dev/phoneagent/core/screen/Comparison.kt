package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Change
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.WindowKind

/** Says in one line what a move did. The most important fact comes first, because models stop reading early. */
internal class Comparison(
    private val before: Screen,
    private val after: Screen,
    private val move: Move,
    private val typed: Map<String, String>,
    private val say: Say,
    private val nowBefore: Int,
    private val nowAfter: Int,
) {
    /** Android doesn't say whose window it is that asks for a permission. */
    private val newApp = before.app != after.app && before.app.isNotEmpty() && after.app.isNotEmpty()
    private val locked = after.raw.locked && !before.raw.locked
    private val scrolled = move is Move.Scroll || move is Move.Drag
    private val pageChanged = newApp || locked || before.dialogOpen != after.dialogOpen ||
        !scrolled && move !is Move.Type && !isPage(after, markOf(before)) && !sameField() && !titleCounts()

    private val pairs: List<Pair<Element, Element>>
    private val gone: List<Element>
    private val new: List<Element>

    init {
        val left = after.elements.toMutableList()
        val found = mutableListOf<Pair<Element, Element>>()
        val alone = mutableListOf<Element>()
        fun match(e: Element, fits: (Element) -> Boolean): Boolean {
            val i = left.indexOfFirst { it.role == e.role && fits(it) }
            if (i >= 0) found += e to left.removeAt(i)
            return i >= 0
        }
        // First the ones that say the same in the same row, then the ones with the same name.
        val renamed = before.elements.filterNot { e -> match(e) { it.text == e.text && it.viewId == e.viewId && rowOf(it, after)?.text == rowOf(e, before)?.text } }
            .filterNot { e -> match(e) { it.viewId == e.viewId && (e.role == Role.Input && e.viewId.isNotEmpty() || fold(it.label) == fold(e.label) && isSameThing(e, it)) } }
        // Then the ones whose text changed in place. On another page or after scrolling, something else stands there.
        for (e in renamed) if (pageChanged || scrolled && !isTime(e.text) || !match(e) { it.viewId == e.viewId && isAt(it, e) }) alone += e
        pairs = found.sortedBy { (_, b) -> after.elements.indexOf(b) }
        gone = alone.filterNot { a -> left.any { it.role == a.role && onlyTicked(a, it) } }
        new = left.filterNot { b -> alone.any { it.role == b.role && onlyTicked(it, b) } }
    }

    /** The keyboard that opens for a field may cover most of the page. */
    private fun sameField(): Boolean = before.title == after.title && after.elements.any { f ->
        f.focused && before.elements.any { it.role == Role.Input && it.viewId == f.viewId && fold(it.text) == fold(f.text) }
    }

    /** "已选择 1 项" and "已选择 2 项" head the same page. Longer numbers are people. */
    private fun titleCounts(): Boolean {
        fun words(s: Screen) = s.title.replace(COUNT, "#")
        val a = before.elements.mapTo(mutableSetOf()) { it.text }
        val b = after.elements.mapTo(mutableSetOf()) { it.text }
        return before.title != after.title && words(before) == words(after) && a.count { it in b } * 2 >= maxOf(a.size, b.size)
    }

    /** Two meetings may both be called "今天". Only one of a kind, or one that stayed where it was, is the same one. */
    private fun isSameThing(a: Element, b: Element): Boolean {
        fun only(e: Element, s: Screen) = s.elements.count { it.role == e.role && fold(it.label) == fold(e.label) } == 1
        return !(scrolled && a.role == Role.Item) && (isAt(a, b) || only(a, before) && only(b, after))
    }

    /** The row that a switch or button sits in. */
    private fun rowOf(e: Element, s: Screen): Element? =
        if (e.role == Role.Item || e.role == Role.Text) null
        else s.elements.filter { it.role == Role.Item && it.ref != e.ref && it.box.covers(e.box) }.minByOrNull { it.box.area }

    private fun isAt(a: Element, b: Element) = abs(a.box.left - b.box.left) < 0.02 && abs(a.box.top - b.box.top) < 0.01

    fun change(): Change {
        val secrets = (before.elements + after.elements).filter { it.secret }.map { it.text }
        val known = typed.mapValues { (name, text) -> if (name in secrets || SECRET.containsMatchIn(name)) "•••" else text }
        val fate = whatBecameOf(known, before, after, move, !pageChanged)
        val sent = fate as? TypedText.Submitted
        val facts = mutableListOf<String>()
        sent?.let { facts += submission(it) }
        if (pageChanged) facts += page() else facts += samePage(sent)
        if (fate is TypedText.OutOfSight && pageChanged) facts += say("没有看到刚才输入的字被提交", "Nothing shows that the typed text was submitted")
        if (facts.isNotEmpty()) return Change(facts.joinToString(say("；", ". ")), pageChanged = pageChanged, submitted = sent?.fields)
        return quiet()
    }

    private fun submission(sent: TypedText.Submitted): String {
        val start = say("输入框里的字已经提交", "The typed text was submitted")
        if (sent.seenAs != null) return start + say("，页面上出现了", " and now shows on the page: ") + say.quote(short(sent.seenAs))
        return start + say("：", ": ") + sent.fields.entries.joinToString(say("，", ", ")) { (name, text) ->
            if (name.isBlank()) short(text) else "$name=${short(text)}"
        }
    }

    private fun page(): String {
        val dialog = after.elements.firstOrNull { it.role == Role.Dialog }?.text?.let { short(it, 60) } ?: ""
        val nowOn = say("现在是 ", "Now on ") + after.title
        return when {
            locked -> say("手机锁屏了", "The phone is locked")
            newApp -> say("换到了 ", "Switched to ") + after.title
            after.dialogOpen && dialog.isEmpty() -> say("弹出了一个窗口", "A pop-up opened")
            after.dialogOpen -> say("弹出窗口", "A pop-up opened: ") + say.quote(dialog)
            before.dialogOpen -> say("弹窗关了，", "The pop-up closed. ") + nowOn
            // Same title, other content: the name alone would sound as if nothing had happened.
            before.title == after.title -> listOfNotNull(nowOn, appeared()).joinToString(say("，", ". "))
            else -> nowOn
        }
    }

    private fun samePage(sent: TypedText.Submitted?): List<String> {
        if (before.fingerprint == after.fingerprint && before.blind && after.blind) return emptyList()
        val facts = mutableListOf<String>()
        // The summary of a row often follows its switch: "已关闭" becomes "已开启". Once is enough.
        val switched = pairs.filter { (a, b) -> a.on != b.on }.map { it.second.label }
        val changed = pairs.mapNotNull { (a, b) ->
            if (sent != null && a.role == Role.Input || a.on == b.on && b.label.isNotEmpty() && b.label in switched) null else stateChange(a, b)
        }
        changed.take(4).forEach { facts += it }
        if (changed.size > 4) facts += say("还有 ${changed.size - 4} 处变化", "${changed.size - 4} more changes")
        if (move is Move.Type && before.element(move.element)?.secret == true) facts += say("密码框填过了，内容看不到", "The password field was filled in, its content is hidden")
        pairs.firstOrNull { (a, b) -> b.focused && !a.focused && sent == null && move !is Move.Type }
            ?.let { (_, b) -> facts += say("光标在${say.quote(nameOf(b))}里", "The cursor is in ${say.quote(nameOf(b))}") }
        appeared(sent)?.let { facts += it }
        val lost = names(gone)
        if (lost.isNotEmpty() && !(scrolled && facts.isNotEmpty())) facts += say("消失了：", "Gone: ") + lost
        if (facts.isEmpty() && sent == null && keyboard(before) != keyboard(after)) facts += if (keyboard(after)) say("键盘弹出来了", "The keyboard opened") else say("键盘收起来了", "The keyboard closed")
        return facts
    }

    private fun keyboard(s: Screen) = s.raw.windows.any { it.kind == WindowKind.Keyboard }

    private fun appeared(sent: TypedText.Submitted? = null): String? {
        // A message that shows up with "发送失败" has to be named in full.
        val fresh = names(new.filterNot { sent?.seenAs != null && sent.seenAs in it.text && !FAILURE.containsMatchIn(it.text) })
        return if (fresh.isEmpty()) null else say("新出现：", "New: ") + fresh
    }

    private fun names(some: List<Element>): String {
        val all = some.map { short(it.text) }.filter { it.isNotEmpty() }.distinct()
        val names = all.filter { name -> all.none { it.startsWith(name + SEP) } }
        val rest = names.size - 4
        return say.list(names.take(4)) + if (rest > 0) say(" 等 ${names.size} 项", " and $rest more") else ""
    }

    private fun stateChange(a: Element, b: Element): String? {
        // Which of two alarms at 07:00 it was, only the row can tell.
        val alike = after.elements.count { it.role == b.role && it.label == b.label } > 1
        val name = short(rowOf(b, after)?.text?.takeIf { alike } ?: nameOf(b))
        fun turned(from: String, to: String) = "$name: $from → $to"
        return when {
            a.on != b.on && a.role == Role.Radio -> turned(radio(a.on), radio(b.on))
            a.on != b.on -> turned(switch(a.on), switch(b.on))
            a.content != b.content -> "$name: " + fromTo(a.content, b.content)
            b.selected && !a.selected -> say("选中了${say.quote(name)}", "${say.quote(name)} is selected")
            a.selected && !b.selected && pairs.none { (x, y) -> y.selected && !x.selected } -> say("不再选中${say.quote(name)}", "${say.quote(name)} is no longer selected")
            a.text != b.text && a.role != Role.Input && !onlyTicked(a, b) ->
                if (a.label == b.label && a.text != a.label && b.text != b.label) "$name: " + fromTo(a.text.substringAfter(SEP), b.text.substringAfter(SEP))
                else fromTo(a.text, b.text)
            a.number > 0 && b.number == 0 -> say("${say.quote(name)}现在不能用了", "${say.quote(name)} is not available any more")
            a.number == 0 && b.number > 0 -> say("${say.quote(name)}现在可以用了", "${say.quote(name)} is available now")
            else -> null
        }
    }

    /** Two long texts that start alike are shown from where they part. */
    private fun fromTo(a: String, b: String): String {
        val same = a.commonPrefixWith(b).length
        fun part(s: String) = (if (same > 20 && maxOf(a.length, b.length) > 40) "…" + short(s.drop(same - 5)) else short(s)).ifEmpty { say("空", "empty") }
        return "${part(a)} → ${part(b)}"
    }

    private fun switch(on: Boolean?) = if (on == null) "?" else if (on) say("开", "on") else say("关", "off")

    private fun radio(on: Boolean?) = if (on == null) "?" else if (on) say("选中", "selected") else say("未选", "not selected")

    private fun nameOf(e: Element) = e.label.ifEmpty { idWords(e.viewId) }.ifEmpty { say(e.role.zh, e.role.en) }

    /** The clock on the page, or a countdown that went on by itself. Any other time was set by someone. */
    private fun onlyTicked(a: Element, b: Element): Boolean {
        if (steady(a, nowBefore) != steady(b, nowAfter)) return false
        if (a.role == Role.Input) return true
        val passed = ((after.raw.takenAtMs - before.raw.takenAtMs) / 1000).coerceAtLeast(0)
        val x = timeOf(a.text)
        val y = timeOf(b.text)
        if (x != null && y != null) {
            val apart = if (x > y) x - y else y - x
            return isClock(x, nowBefore) && isClock(y, nowAfter) ||
                apart <= passed + 2 || // With seconds, such as a stopwatch.
                before.raw.takenAtMs == 0L && apart <= 60 // The driver knows no time.
        }
        fun numbers(e: Element, now: Int) = e.text.split(SEP).filterNot { part -> timeOf(part)?.let { isClock(it, now) } ?: false }
            .flatMap { part -> NUMBER.findAll(part).map { it.value.toLongOrNull() ?: 0 } }
        val m = numbers(a, nowBefore)
        val n = numbers(b, nowAfter)
        // "9 小时 34 分钟后响铃" may lose a minute. Half an hour more means that the alarm was moved.
        val step = (m.lastOrNull() ?: 0) - (n.lastOrNull() ?: 0)
        val most = if (SECONDS.containsMatchIn(a.text) || a.number > 0) passed + 2 else passed / 60 + 1
        // Only "5 秒前" goes up by itself. "30 秒" that became "35 秒" was set by someone.
        return m.dropLast(1) == n.dropLast(1) && step in (if (RELATIVE.containsMatchIn(a.text)) -most else 0)..most
    }

    /** No text and no state changed. */
    private fun quiet(): Change {
        val moved = pairs.any { (a, b) -> abs(a.box.center.x - b.box.center.x) > 0.015 || abs(a.box.center.y - b.box.center.y) > 0.015 }
        val field = (move as? Move.Type)?.let { t -> before.element(t.element)?.takeIf { fold(it.content) == fold(t.text) && it.content.isNotEmpty() } }
        return when {
            field != null -> Change(say("${say.quote(nameOf(field))}里本来就是", "${say.quote(nameOf(field))} already said ") + say.quote(short(field.content)), nothing = true)
            before.fingerprint != after.fingerprint -> Change(say("列出来的内容没变，屏幕别的地方变了", "What is listed is the same, but something else on the screen changed"))
            before.blind && after.blind && !samePicture() -> Change(say("这一屏没有元素列表，变化要看截图", "No element list for this screen, compare the pictures"))
            moved -> Change(say("内容的位置动了，文字和状态没变", "Things moved, but no text or state changed"))
            pictureChanged() -> Change(say("文字和状态没变，但画面变了，看截图", "No text or state changed, but the picture did"))
            move is Move.Scroll -> Change(say("没有滚动，可能已经到头了", "It did not scroll, this may be the end"), nothing = true)
            else -> Change(say("屏幕没有变化", "Nothing changed on the screen"), nothing = true)
        }
    }

    private fun samePicture(): Boolean {
        val a = before.raw.picture ?: return false
        return after.raw.picture?.jpeg?.contentEquals(a.jpeg) ?: false
    }

    /** A clock changes a few bytes of the file. Two hundredths more or less is a different picture. */
    private fun pictureChanged(): Boolean {
        val a = before.raw.picture ?: return false
        val b = after.raw.picture ?: return false
        return a.width == b.width && a.height == b.height && abs(a.jpeg.size - b.jpeg.size.toDouble()) > a.jpeg.size * 0.02
    }

    private companion object {
        val COUNT = Regex("""(?<!\d)\d{1,3}(?!\d)""")
        val SECRET = Regex("""密码|口令|验证码|安全码|passw|passcode|\bpin\b|\bcv[vc]\b""", RegexOption.IGNORE_CASE)
    }
}
