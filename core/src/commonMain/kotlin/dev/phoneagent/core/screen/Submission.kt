package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.WindowKind

/** What became of the typed text. */
internal sealed interface TypedText {
    /** Still in its field, or there was none. */
    data object Untouched : TypedText
    /** Out of sight, and nothing shows that it was saved or sent. */
    data object OutOfSight : TypedText
    /** [seenAs] is the text on the page that now shows it, if there is one. */
    data class Submitted(val fields: Map<String, String>, val seenAs: String?) : TypedText
}

/**
 * Decides whether [move] saved or sent what was typed. A wrong yes makes the agent stop too early, a wrong no makes
 * it send twice, so a yes needs a reason: the text shows up elsewhere, the page says so, the button means it, or the
 * field was emptied by a button that doesn't mean "clear".
 */
internal fun whatBecameOf(typed: Map<String, String>, before: Screen, after: Screen, move: Move, samePage: Boolean): TypedText {
    val drafts = typed.filter { (name, text) -> text.isNotBlank() && !SEARCH.containsMatchIn(name) }
    if (drafts.isEmpty() || !(move is Move.Tap || move is Move.Enter || move is Move.Back || move is Move.Wait)) return TypedText.Untouched

    val target = (move as? Move.Tap)?.let { targetOf(it, before) }
    val name = clean(target?.label ?: (move as? Move.Tap)?.target ?: "")
    val id = target?.viewId?.let(::idWords) ?: ""
    val sends = SEND.matches(name) || name.isEmpty() && SEND_ID.containsMatchIn(id)
    val behind = if (before.dialogOpen) behindDialog(before) else null
    val old = (before.elements + behind?.elements.orEmpty()).map { it.text }
    val news = after.elements.filter { it.text.isNotEmpty() && it.text !in old }
    // When a dialog had hidden the page, an old "已送达" on it looks new.
    val saysDone = (!before.dialogOpen || behind != null) && news.any { it.number == 0 && SUCCESS.containsMatchIn(it.text) && !FAILURE.containsMatchIn(it.text) }

    fun holds(e: Element, text: String) = e.role == Role.Input && bare(e.content) == bare(text)
    val kept = drafts.filter { (field, text) -> after.elements.any { holds(it, text) || isLeftAlone(it, field, before) } }
    // Many web pages say thanks and leave the form filled in.
    if (kept.isNotEmpty() && sends && saysDone) return TypedText.Submitted(drafts, null)

    val fields = drafts - kept.keys
    // A person picked for "to" is not yet a message.
    if (fields.isEmpty() || samePage && fields.keys.all { RECIPIENT.containsMatchIn(it) }) return TypedText.Untouched
    // A question such as "确定发送？" lies over the page. The text is still there, waiting.
    if (after.dialogOpen && !before.dialogOpen && !saysDone) return TypedText.Untouched

    val visible = fields.values.any { text -> before.elements.any { holds(it, text) } }
    // A pop-up with a field of its own: "OK" in it saves nothing yet when another question follows (renaming the phone),
    // or when the page underneath still offers to save (the date in a contact).
    if (visible && before.dialogOpen && !saysDone && CONFIRM.matches(name) &&
        (after.dialogOpen || after.elements.any { it.number > 0 && SEND.matches(clean(it.label)) })) return TypedText.Untouched
    val seen = fields.values.filter { places(after, it).size > places(before, it).size }
    // An older message may contain the same words.
    fun quote(text: String) = places(after, text).let { now -> (now - places(before, text).toSet()).firstOrNull() ?: now.last() }
    val yes = TypedText.Submitted(fields, seen.firstOrNull()?.let(::quote))
    val no = if (visible) TypedText.OutOfSight else TypedText.Untouched

    // In a chat the field stays and is empty again.
    val page = before.takeUnless { it.dialogOpen && !visible } ?: behind
    val blank = after.elements.filter { it.role == Role.Input && it.content.isEmpty() }
    val emptied = if (page == null) blank.any { e -> fields.keys.any { isCalled(e, it) } }
    else page.elements.filter { b -> fields.values.any { holds(b, it) } }.any { b -> blank.any { isSameField(b, it, page) } }
    // "昵称" stays for the next comment, but a tag that left its field doesn't mean that the note around it was saved.
    if (kept.keys.any { !RECIPIENT.containsMatchIn(it) }) return if (sends && (emptied || seen.isNotEmpty())) yes else TypedText.Untouched

    if (CANCEL.containsMatchIn(fold(name)) || name.isEmpty() && CANCEL_ID.containsMatchIn(id)) return no
    val chooses = target != null && target.role !in setOf(Role.Button, Role.Icon)
    val agrees = CONFIRM.matches(name)
    // The next page of a form often repeats what was typed, for checking. So does a map after choosing a place.
    if (!samePage && !before.dialogOpen && !sends && !agrees && !saysDone && (chooses || NEXT.matches(name))) return no
    // Another page may have shown a short name such as "妈妈" all along.
    if (visible && seen.any { samePage || plain(it).length > 4 }) return yes
    if (move is Move.Back) return no
    if (saysDone && (visible || before.dialogOpen)) return yes
    if (!emptied && seen.isEmpty()) {
        // A picker for the time closed over a form whose text is only scrolled away. Android doesn't report the page
        // behind a dialog, but a page that still offers to save has not been saved.
        val sameForm = if (page == null) after.elements.any { it.number > 0 && SEND.matches(clean(it.label)) } else page !== before && isPage(after, markOf(page))
        if (sameForm) return no
        if (samePage && news.any { COMPLAINT.containsMatchIn(it.text) }) return no
    }
    if (sends) return yes
    // "放弃编辑？" and "确定" is the opposite of sending.
    if (before.dialogOpen && before.elements.any { it.number == 0 && GIVE_UP.containsMatchIn(it.text) }) return no
    if (agrees && (visible || before.dialogOpen) || GO_ON.matches(name) && before.dialogOpen) return yes

    // An icon inside the field is the one that clears it.
    val clears = target != null && before.elements.any { it.role == Role.Input && it.box.covers(target.box) }
    return if (emptied && !clears && !chooses) yes else no
}

/** The field called [name] says what it said before the move, in the app's own way of writing it. */
private fun isLeftAlone(now: Element, name: String, before: Screen): Boolean =
    now.role == Role.Input && now.content.isNotEmpty() && isCalled(now, name) &&
        before.elements.any { it.role == Role.Input && it.text == now.text && it.viewId == now.viewId && it.content == now.content }

private fun isCalled(field: Element, name: String) = name.isNotBlank() && fold(name) in setOf(fold(field.text), fold(field.hint))

/** Fields made from one template share an id, so another name that was there before means another field. */
private fun isSameField(old: Element, new: Element, before: Screen): Boolean =
    fold(old.text) == fold(new.text) || old.viewId.isNotEmpty() && old.viewId == new.viewId &&
        before.elements.none { it !== old && it.role == Role.Input && fold(it.text) == fold(new.text) }

/** The page that the open dialog lies on; null when the phone doesn't report it. */
private fun behindDialog(screen: Screen): Screen? {
    val raw = screen.raw
    val dialogs = raw.windows.filter { it.kind == WindowKind.Dialog }
    val windows = raw.windows - dialogs.toSet()
    val title = windows.firstOrNull { it.kind == WindowKind.App }?.title ?: ""
    val page = RawScreen(raw.look, raw.takenAtMs, raw.app, raw.appName, title, windows, raw.nodes.filter { n -> dialogs.none { it.id == n.window } })
    return DefaultScreenReader().read(page, Lang.Zh).takeIf { it.elements.isNotEmpty() }
}

/** The element a tap went to, also when it went by place. */
internal fun targetOf(move: Move.Tap, screen: Screen): Element? =
    screen.element(move.element) ?: move.at?.let { p -> screen.elements.filter { it.number > 0 && p in it.box }.minByOrNull { it.box.area } }

/** Where [text] can be read outside a field. A draft is not a sent message. */
private fun places(screen: Screen, text: String): List<String> {
    val wanted = plain(text)
    return screen.elements.filter { it.role != Role.Input && !DRAFT.containsMatchIn(it.text) }.flatMap { it.text.split(SEP) }
        .filter { if (wanted.length < 3) plain(it) == wanted else wanted in plain(it) || it.endsWith("…") && plain(it.dropLast(1)).length > 5 && wanted.startsWith(plain(it.dropLast(1))) }
}

/** Phones regroup numbers, so "138 0013 8000" and "13800138000" are the same text. */
private fun plain(s: String) = fold(s).replace("-", "")

/** For the content of a field, which may have become "(555) 123-4567" or "¥12.50". */
private fun bare(s: String) = fold(s).let { all -> all.filter(Char::isLetterOrDigit).ifEmpty { all } }

private fun words(s: String) = Regex(s, RegexOption.IGNORE_CASE)

internal val SEARCH = words("搜索|搜一搜|查找|(?<![a-z])(search|find\\b)|网址|地址栏|\\burl\\b|address bar")
private val RECIPIENT = words("收件人|收信人|抄送|联系人|recipient|^(to|cc|bcc)\\s*[:：]?$")
private val DRAFT = words("草稿|\\bdraft")
private val SUCCESS = words("已(发送|保存|提交|发布|添加|创建|送达)|(发送|保存|提交|发布|添加|创建)成功|\\b(sent|saved|submitted|posted|created|delivered)\\b")
private val COMPLAINT = words("失败|请(先|重新)?(填|输入|选择)|必填|不能为空|不正确|不对|有误|required|invalid|incorrect|please (enter|fill|select|choose)|can.?t be (empty|blank)|\\b(failed|couldn.?t)\\b")
internal val FAILURE = words("失败|未能|未发送|未送达|未保存|无法|没有|重试|\\b(not|failed|couldn.?t|unable|retry)\\b")
private val SEND = words("(保存|存储|更新|发送|提交|发布|发表|完成)(并.{1,6}|短信|消息|信息|邮件|彩信|联系人|活动|日程)?|✓|√|" +
    "(save|update|send|submit|post|publish|done)( (now|message|sms|mms|text|text message|email|mail|contact|event|changes))?")

/** These can also open an empty form, so the typed text must have been in sight. */
private val CONFIRM = words("确定|确认|好|好的|是|(创建|新建|添加|回复|评论)(联系人|活动|日程)?|ok|okay|yes|confirm|(create|add|reply|comment)( (contact|event))?")

private val NEXT = words("下一步|下一页|继续|预览|核对|next|continue|preview|review")

/** In a pop-up they agree to it, on a page they lead to the next one. */
private val GO_ON = words("继续|仍然.{2,4}|continue|.{2,6} anyway")
private val GIVE_UP = words("放弃|舍弃|丢弃|未保存|不保存|退出|离开|删除|discard|unsaved|without saving|leave|lose|delete")
private val CANCEL = words("取消|返回|清除|清空|关闭|放弃|舍弃|不保存|删除|向上导航|上一层级|^[×✕✖x]$|cancel|^back$|goback|navigateup|clear|^close$|discard|don.?tsave|delete")
private val SEND_ID = words("(^|_)(send|save|submit|publish|done|confirm)(_|$)")
private val CANCEL_ID = words("(^|_)(cancel|back|clear|close|delete|discard)(_|$)")
