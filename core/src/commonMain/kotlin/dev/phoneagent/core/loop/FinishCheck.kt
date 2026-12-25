package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.CheckInput
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.TaskRecord

/**
 * "done" is a claim. Only facts that code can see refuse it. Goals the model forgot to mark as proven never do:
 * in our test that refusal made a model that was right create a second, empty contact.
 */
internal class FinishCheck(private val words: Words) {
    private var refusals = 0
    private val told = mutableSetOf<String>()

    /** Set when the task may end although something still speaks against it. */
    var doubtful = false
        private set

    /** Why the task isn't finished yet, or null. */
    fun refuse(task: TaskRecord, screen: Screen): String? {
        doubtful = false
        val open = unsent(task.typed, screen)
        val why = when {
            screen.dialogOpen -> words.dialogOpen(screen.title)
            // Some apps save by themselves, so the same text is held against the model once only.
            open.isNotEmpty() -> words.unsent(words.list(open.map { (k, v) -> "$k: ${v.short(30)}" })).takeIf { told.add(open.toString()) }
            task.log.none { it.worked } && !question(task.said) -> words.nothingDone().takeIf { told.add("nothing") }
            else -> return null
        }
        return reject(why)
    }

    /** After the model check. Null: it was rejected often enough, end it as uncertain. */
    fun reject(why: String?): String? {
        if (why != null && refusals < 2) {
            refusals++
            return why
        }
        doubtful = true
        return null
    }

    /** More than one goal or app, something sent, a long way, or a gap in the evidence: worth a second look. */
    fun worthALook(task: TaskRecord): Boolean =
        task.goals.size > 1 || task.submitted.isNotEmpty() || task.log.size > 8 || unproven(task) ||
            task.log.filter { it.worked && it.app.isNotEmpty() }.map { it.app }.toSet().size > 1

    /**
     * For a small brain, which can't check its own work: ours rejected right results and accepted a wrong one.
     * A simple task is believed when code saw something change; a long one stays in doubt.
     */
    fun believable(task: TaskRecord): Boolean =
        task.goals.size <= 1 && task.log.size <= 8 && !unproven(task) && (task.submitted.isNotEmpty() || !worthALook(task) || task.log.any { it.worked && it.risk >= Risk.Edit })

    /** Told to send or to make something, but nothing went out or changed. Or a step that nobody knows the end of. */
    private fun unproven(task: TaskRecord): Boolean {
        fun did(least: Risk) = task.submitted.isNotEmpty() || task.log.any { it.worked && it.sure && it.risk >= least }
        val open = task.log.any { a -> !a.sure && (a.risk >= Risk.Edit || a === task.log.last()) && task.log.none { it.step > a.step && it.sure && it.worked && it.did == a.did } }
        // Walking to the right page looks like progress. "Bluetooth is off" was said that way with the switch still on.
        return open || SEND.containsMatchIn(task.said) && !did(Risk.ReachOut) ||
            (MAKE.containsMatchIn(task.said) || CHANGE.containsMatchIn(task.said) && !question(task.said)) && !did(Risk.Edit)
    }

    companion object {
        /** The checker sees facts only: no notes, no goals the agent marked as proven by itself. */
        fun input(task: TaskRecord, screens: List<Screen>, answer: String) =
            CheckInput(task.copy(notes = emptyList(), goals = task.goals.map { it.copy(proven = false) }), screens, answer)

        /** Typed texts that were neither saved nor sent. A field that now says something else no longer counts. */
        fun unsent(typed: Map<String, String>, screen: Screen): Map<String, String> = typed.filter { (field, text) ->
            val inputs = screen.elements.filter { it.canType && fieldName(it) == field }
            inputs.isEmpty() || inputs.any { squeeze(text) in squeeze(it.content) }
        }

        /** Can be answered from the page in front, without a single move. */
        fun question(said: String) = QUESTION.containsMatchIn(said) && !ORDER.containsMatchIn(said)

        private val QUESTION = Regex(
            "[?？吗]|多少|几[点个号]|什么|谁|哪|怎么|是不是|有没有|告诉我|总结|念一下|读一下|翻译|" +
                "^(what|who|when|where|which|how|why|is|are|does|can|tell me|read|summari[sz]e|translate)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val SEND = Regex(
            "发(短信|信息|消息|微信|邮件|给|到|一[条封个]|[条封个]|送)|给.{1,12}发|回复|转发|告诉(?!我)|打个?电话|打给|拨打|" +
                "\\b(send|reply|forward)\\b|^(please |can you )?(text|message|call|e-?mail)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val MAKE = Regex("新建|添加|加到|加个|创建|删|(定|设|建)[^，。]{0,12}(闹钟|提醒|日程)|记(一下|下来|到)|改成|改为|\\b(add|create|delete|remove|rename|remind)\\b|\\bset an? ", RegexOption.IGNORE_CASE)
        private val CHANGE = Regex(
            "开|关|调|设|换|静音|别让|不要让|改|最[大小高低亮暗]|\\b(turn|switch|set|change|enable|disable|mute|unmute|dim|raise|lower|make|stop)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val ORDER = Regex("发|定|设|打开|关掉|关闭|删|加|建|改|告诉(?!我)|\\b(send|set|open|turn|delete|add|create|call|text|write)\\b", RegexOption.IGNORE_CASE)
    }
}

internal fun fieldName(e: Element): String =
    e.text.ifBlank { e.hint }.ifBlank { e.viewId.substringAfterLast('/') }.ifBlank { "输入框" }

/** Text in a search box or an address bar is not a draft: it is never saved or sent. */
internal fun isSearch(e: Element): Boolean = SEARCH.containsMatchIn("${e.text} ${e.hint} ${e.viewId}")

private val SEARCH = Regex("搜|查找|网址|search|find|url|address_bar|query", RegexOption.IGNORE_CASE)

/** Apps reformat what was typed: 138 0013 8000, full-width signs, a trailing line break. */
internal fun same(a: String, b: String): Boolean = squeeze(a) == squeeze(b)

private fun squeeze(s: String) = buildString {
    for (c in s) if (!c.isWhitespace() && c != '-') append(if (c in '！'..'～') c - 0xFEE0 else c)
}

internal fun String.short(most: Int): String = replace('\n', ' ').trim().let { if (it.length <= most) it else it.take(most - 1) + "…" }
