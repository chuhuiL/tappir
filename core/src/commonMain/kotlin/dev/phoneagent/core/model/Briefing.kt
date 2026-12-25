package dev.phoneagent.core.model

import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.CheckInput
import dev.phoneagent.core.contract.Coordinates
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveKind
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.StepInput
import dev.phoneagent.core.contract.TaskRecord

/**
 * Turns the record of a task into the text a model reads.
 *
 * Only the owner may give orders, but most of this text comes from somewhere else: a message on the screen can say
 * anything, and it also ends up in the log and in the notes. Three rules keep it in its place:
 * - Lines copied from the screen start with "│". No other line does, and no screen text can start a line without it.
 * - The owner's words start with ">". Text from elsewhere is squeezed into one line behind our own words.
 * - Invisible characters and the control words of chat models are taken out.
 */
internal object Briefing {
    private const val SCREEN = "│ "
    private const val OWNER = "> "

    /** Also line breaks that only some programs treat as such. */
    private val BREAKS = Regex("\r\n|[\n\r\u000B\u000C\u0085\u2028\u2029]")

    /** <|im_start|>, <｜User｜>, </tool_call>, [INST]: local servers may take these for the end of a message. */
    private val CONTROL = Regex("<(?=/?[|｜]|/?[A-Za-z_][A-Za-z0-9_:]*>)|\\[(?=/?(INST|SYSTEM_PROMPT|TOOL_CALLS|TOOL_RESULTS|AVAILABLE_TOOLS)\\])")

    private fun clean(text: String) = buildString {
        text.forEachIndexed { i, c ->
            if (!invisible(c) && !(i > 0 && text[i - 1] == HIDDEN_COPY) && !half(text, i)) append(if (c == '\t') ' ' else c)
        }
    }.replace(CONTROL) { if (it.value == "<") "‹" else "［" }

    /** Half an emoji, left where somebody cut a text. It can't be sent. */
    private fun half(text: String, i: Int) =
        text[i].isHighSurrogate() && text.getOrNull(i + 1)?.isLowSurrogate() != true ||
            text[i].isLowSurrogate() && text.getOrNull(i - 1)?.isHighSurrogate() != true

    /** First half of an invisible copy of ASCII, which is used to hide orders in plain sight. */
    private const val HIDDEN_COPY = '\uDB40'

    /** Control characters, zero-width spaces and direction marks. The joiners stay: emoji and some scripts need them. */
    private fun invisible(c: Char) = c < ' ' && c != '\t' || c == '\u007F' || c == '\u00AD' || c == '\u200B' || c == '\u200E' || c == '\u200F' ||
        c in '\u202A'..'\u202E' || c in '\u2060'..'\u2069' || c == '\uFEFF' || c == HIDDEN_COPY

    fun oneLine(text: String, limit: Int = 300): String {
        val line = clean(text.replace(BREAKS, " ")).trim()
        return if (line.length <= limit) line else line.take(limit).dropLastWhile { it.isHighSurrogate() } + "…"
    }

    /** An app's name as the model sees it. */
    fun appName(name: String) = oneLine(name, 40)

    /** A question from another part of the app. It can hold lines from the screen, so it is cleaned but not marked. */
    fun question(text: String) = text.split("\n").joinToString("\n") { clean(it.replace(BREAKS, " ")).trimEnd() }

    private fun marked(text: String, mark: String) =
        text.split(BREAKS).joinToString("\n") { mark + clean(it).trimEnd() }

    /** [list] is what [Move.ReadList] brought back. It was copied from the phone as well, so it stands here. */
    fun screen(rendered: String, lang: Lang, list: String? = null) = lang.say("屏幕：", "SCREEN:") + "\n" + marked(rendered, SCREEN) +
        if (list == null) "" else "\n\n" + lang.say("刚才读到的整个列表：", "THE WHOLE LIST YOU JUST READ:") + "\n" + marked(list, SCREEN)

    /** Every row, but only right after reading. Later the model has its note, and the record keeps the beginning. */
    fun listJustRead(task: TaskRecord, limit: Int): String? = task.log.lastOrNull()?.takeIf { it.move is Move.ReadList && it.worked }?.result
        ?.let { if (it.length <= limit) it else it.take(limit) + "\n" + task.lang.say("（太长，后面的没有列出）", "(too long, the rest is left out)") }

    /** The last one is what the phone shows now. */
    fun screens(rendered: List<String>, lang: Lang) = rendered.mapIndexed { i, one ->
        val ago = rendered.lastIndex - i
        (if (ago == 0) lang.say("现在的屏幕：", "SCREEN NOW:") else lang.say("往前数第 $ago 屏：", "SCREEN, $ago BEFORE THAT:")) + "\n" + marked(one, SCREEN)
    }.joinToString("\n\n")

    /** Apps and pages change rarely, so they stand in the cached part. */
    fun about(apps: List<AppInfo>, pages: List<PageInfo>, lang: Lang) = buildList {
        if (apps.isNotEmpty()) add(lang.say("手机上的应用：", "APPS ON THIS PHONE: ") + apps.joinToString(lang.say("、", ", ")) { appName(it.name) })
        if (pages.isNotEmpty()) add(lang.say("可以直接打开的页面：", "PAGES YOU CAN OPEN DIRECTLY:") + pages.joinToString("") { page ->
            val values = page.values.joinToString(lang.say("、", ", "))
            "\n- ${page.name}" + if (values.isEmpty()) "" else lang.say("（可以填：$values）", " (can be filled in: $values)")
        })
    }.joinToString("\n\n")

    /**
     * What stays the same longest comes first, because services that cache by themselves do so from the start.
     * [fault] is what was wrong with the last answer.
     */
    fun step(input: StepInput, strong: Boolean, picture: SentPicture?, coordinates: Coordinates, fault: String?): String = buildList {
        val task = input.task
        val lang = task.lang
        fun section(zh: String, en: String, lines: List<String>) {
            if (lines.isNotEmpty()) add(lang.say("$zh：", "$en:") + lines.joinToString("") { "\n" + it })
        }
        fun line(zh: String, en: String, text: String) { if (text.isNotBlank()) add(lang.say("$zh：", "$en: ") + text) }

        owner(task.said, task.ownerSaid, lang)
        section("已经做过", "DONE SO FAR", log(task.log, if (strong) 40 else 12, lang))
        section("已经提交过，不要再做一次", "ALREADY SUBMITTED, DON'T DO IT AGAIN", submitted(task))
        section("目标", "GOALS", task.goals.map { "${it.number}. [${if (it.proven) "x" else " "}] ${oneLine(it.text)}" })
        if (strong && task.goals.isEmpty()) line("目标", "GOALS", lang.say("还没有。这次回答要给出 goals。", "none yet. Give goals in this answer."))
        section("笔记", "NOTES", task.notes.takeLast(8).map { "- " + oneLine(it, if (strong) 300 else 120) })
        line("看过的页面", "PAGES SEEN", task.pages.takeLast(8).joinToString(lang.say("；", "; ")) { oneLine(it, 60) })
        line("填了但还没保存或发送", "TYPED BUT NEITHER SAVED NOR SENT", fields(task.typed, lang))
        line("现在", "NOW", input.now)
        section("关于这个应用", "ABOUT THIS APP", input.hints.take(5).map { "- " + oneLine(it) })
        line("试过没有反应的编号", "NUMBERS THAT DID NOTHING", input.dead.sorted().joinToString(", "))
        val forbidden = MoveKind.entries - input.allowed
        if (strong) line("现在不能用的动作", "MOVES YOU CAN'T USE NOW", forbidden.joinToString(", ") { it.wire })
        else line("现在能用的动作", "MOVES YOU CAN USE NOW", SmallStep.actions(input).joinToString(", "))
        if (strong && picture != null) add(when (coordinates) {
            Coordinates.Pixels -> lang.say(
                "截图：宽 ${picture.width}、高 ${picture.height} 像素。x、y 用这张图的像素，从左上角数起。",
                "PICTURE: ${picture.width} pixels wide, ${picture.height} high. x and y are pixels of this picture, counted from the top left.",
            )
            Coordinates.Thousandths -> lang.say(
                "截图：x、y 用 0 到 1000 的整数，从左到右、从上到下。",
                "PICTURE: x and y go from 0 to 1000, left to right and top to bottom.",
            )
        }) else if (strong) add(lang.say("这一步没有截图，所以不能用 x、y。", "There is no picture this time, so x and y can't be used."))
        input.notice?.let { line("提醒", "NOTICE", oneLine(it)) }
        fault?.let { line("你上一次的回答没法用，重新回答", "YOUR LAST ANSWER COULD NOT BE USED, ANSWER AGAIN", oneLine(it)) }
    }.joinToString("\n\n")

    /** Without the model's own notes and marks: whoever checks the work must not be talked into it. */
    fun check(input: CheckInput, fault: String?): String = buildList {
        val task = input.task
        val lang = task.lang
        owner(task.said, task.ownerSaid, lang)
        val goals = task.goals.map { it.number to it.text }.ifEmpty { listOf(1 to task.said) }
        add(lang.say("目标：", "GOALS:") + goals.joinToString("") { (number, text) -> "\n$number. ${oneLine(text)}" })
        add(lang.say("经过：", "WHAT HAPPENED:") + log(task.log, 40, lang).joinToString("") { "\n" + it }.ifEmpty { lang.say("什么都没做", " nothing was done") })
        if (task.submitted.isNotEmpty()) add(lang.say("已经提交：", "SUBMITTED:") + submitted(task).joinToString("") { "\n" + it })
        if (task.typed.isNotEmpty()) add(lang.say("填了但还没保存或发送：", "TYPED BUT NEITHER SAVED NOR SENT: ") + fields(task.typed, lang))
        add(lang.say("准备告诉主人的话：", "ANSWER FOR THE OWNER: ") + oneLine(input.answer, 1000))
        fault?.let { add(lang.say("你上一次的回答没法用，重新回答：", "YOUR LAST ANSWER COULD NOT BE USED, ANSWER AGAIN: ") + oneLine(it)) }
    }.joinToString("\n\n")

    private fun MutableList<String>.owner(said: String, later: List<String>, lang: Lang) {
        add(lang.say("主人的话：", "REQUEST:") + "\n" + marked(said, OWNER))
        if (later.isNotEmpty()) add(lang.say("主人后来补充的话：", "THE OWNER ADDED:") + "\n" + later.joinToString("\n") { marked(it, OWNER) })
    }

    private fun submitted(task: TaskRecord) = task.submitted.takeLast(8).map {
        task.lang.say("- 第 ${it.step} 步，", "- step ${it.step}, ") + oneLine(it.app, 60) + task.lang.say("：", ": ") + fields(it.fields, task.lang)
    }

    private fun fields(fields: Map<String, String>, lang: Lang) =
        fields.entries.joinToString(lang.say("，", ", ")) { "${oneLine(it.key, 40)}=${oneLine(it.value, 200)}" }

    /** Older steps are left out several at a time, so that the text in front stays the same for a while. */
    private fun log(log: List<LogLine>, keep: Int, lang: Lang): List<String> {
        val several = keep / 4
        val dropped = if (log.size <= keep) 0 else (log.size - keep + several - 1) / several * several
        val head = if (dropped == 0) emptyList() else listOf(lang.say("前面 $dropped 步已经略去", "the first $dropped steps are left out"))
        return head + log.drop(dropped).map {
            "${it.step}. ${oneLine(it.did, 200)} → ${oneLine(it.result)}" +
                if (it.sure) "" else lang.say("（不确定有没有点到，先看结果，不要重做）", " (not sure whether it landed: look first, don't repeat it)")
        }
    }
}
