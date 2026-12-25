package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Submitted
import dev.phoneagent.core.contract.TaskRecord

/**
 * Finds out whether something was already sent or saved in this task. A model that doesn't see the effect
 * of a save does it again: ours made the same contact three times and sent one message three times.
 */
internal object Repeats {
    /** While typing: the page would again hold everything that was submitted before. */
    fun whileTyping(task: TaskRecord, app: String?, title: String, values: Collection<String>): Submitted? =
        find(task, app, title, values) { old, now -> old.sumOf { it.length } >= 4 && now.containsAll(old) }

    /** "Set an alarm for 7:30" once more: too short for the rule above, but clearly the same. */
    fun samePage(task: TaskRecord, move: Move.OpenPage): Submitted? =
        task.submitted.firstOrNull { s -> task.log.any { it.step == s.step && it.move == move } }

    /** Just before 发送 or 保存: nothing here is new. */
    fun beforeSubmit(task: TaskRecord, app: String, title: String, values: Collection<String>): Submitted? =
        find(task, app, title, values) { old, now ->
            // A lone "1" in a quantity field is not content.
            now.any { it.length >= 4 || !it.all(Char::isDigit) && (it.length >= 2 || it[0] > '\u2E7F') } && (old.containsAll(now) || now.containsAll(old))
        }

    /** The same button again on the emptied page, straight after it sent something. */
    fun sameButton(task: TaskRecord, app: String, label: String): Submitted? = task.submitted.lastOrNull()?.takeIf { s ->
        s.app == app && task.log.none { it.step > s.step && it.worked } &&
            task.log.firstOrNull { it.step == s.step }?.trace?.selector?.text.orEmpty() == label
    }

    private fun find(
        task: TaskRecord, app: String?, title: String, values: Collection<String>,
        same: (old: Set<String>, now: Set<String>) -> Boolean,
    ): Submitted? {
        val now = values.map(::content).filter { it.isNotEmpty() }.toSet()
        if (now.isEmpty()) return null
        return task.submitted.firstOrNull { s ->
            (app == null || s.app == app) &&
                s.fields.values.map(::content).filter { it.isNotEmpty() }.toSet().let { it.isNotEmpty() && same(it, now) } &&
                !forSomeoneElse(task, s, title, now)
        }
    }

    /**
     * "Tell mum and dad": the same words to a second person are fine. Only if the owner named both, the first
     * one got theirs, and the first one is nowhere to be seen in the way to this page. A page that opens filled in
     * knows its person by number only, so there two numbers stand for the two names.
     */
    private fun forSomeoneElse(task: TaskRecord, old: Submitted, title: String, now: Set<String>): Boolean {
        val said = task.said + " " + task.ownerSaid.joinToString(" ")
        val asked = plain(said)
        val several = SEVERAL.containsMatchIn(said)
        val earlier = task.submitted.filter { it.step < old.step }.maxOfOrNull { it.step } ?: 0
        val then = place(task, earlier, old.step, titleAt(task, old.step), old.fields.values.map(::plain))
        val here = place(task, old.step, Int.MAX_VALUE, title, now)
        fun isPerson(x: String) = if (x.all(Char::isDigit)) x.length >= 7 && (several || x in asked) else x in asked && !NOT_A_PERSON.containsMatchIn(x)
        fun onlyIn(a: Set<String>, b: Set<String>) = a.any { x -> isPerson(x) && b.none { x in it || it in x } }
        return onlyIn(then, here) && onlyIn(here, then)
    }

    private fun titleAt(task: TaskRecord, step: Int) = task.log.firstOrNull { it.step == step }?.trace?.before?.title.orEmpty()

    /** Whose page this is: its title, what was typed on it and the rows that were tapped to get there. */
    private fun place(task: TaskRecord, after: Int, until: Int, title: String, values: Collection<String>): Set<String> {
        val way = task.log.filter { it.step in (after + 1)..until && it.worked }
        val rows = way.filter { it.move is Move.Tap }.mapNotNull { it.trace?.selector }.filter { it.role == Role.Item || it.role == Role.Radio }.flatMap { it.text.split(BREAK) }
        val given = way.flatMap { (it.move as? Move.OpenPage)?.values?.values.orEmpty() }
        return (title.split(BREAK) + rows + given + values).map(::plain).filter { it.length >= 2 }.toSet()
    }

    /** "发短信" can be the title of a page and stand in the request, but it is nobody. */
    private val NOT_A_PERSON = Regex("短信|信息|消息|邮件|微信|联系人|新建|发送|^发|^写|^(new|text|message|messages|mail|email|send|compose|contacts?)$")

    private val SEVERAL = Regex("和|与|及|、|都|各|分别|每|\\b(and|both|each|all)\\b", RegexOption.IGNORE_CASE)

    private val BREAK = Regex("""[\s·,，;；|(（)）]+""")

    /** Without spaces and signs, unless there is nothing else, as in "👍". */
    private fun content(s: String) = plain(s).ifEmpty { s.trim() }

    private fun plain(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
}

/** Words on buttons that send, save or create something. */
internal fun submits(label: String): Boolean = finishes(label) || says(label, OPEN_OR_SUBMIT)

/** Of these, only the ones that stand at the end of a form and never open an empty one. */
internal fun finishes(label: String): Boolean = says(label, FINISH)

private fun says(label: String, words: List<String>): Boolean {
    val s = label.substringBefore(" · ").trim().lowercase()
    return words.any { s == it || (it.length > 1 && it.first() > '\u2E7F' && s.startsWith(it) && s.length <= it.length + 4) || s.startsWith("$it ") }
}

private val FINISH = listOf(
    "发送", "保存", "存储", "提交", "发布", "发表", "完成", "确定", "确认", "✓", "√",
    "send", "save", "submit", "post", "publish", "done", "ok", "confirm",
)
private val OPEN_OR_SUBMIT = listOf("添加", "新增", "创建", "回复", "转发", "add", "create", "reply", "forward", "share")
