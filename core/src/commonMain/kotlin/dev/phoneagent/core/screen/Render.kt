package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen

/**
 * The screen as a model reads it, first line included:
 *
 *     屏幕：设置 · 显示
 *     - [标题] 显示
 *     1 [开关 关] 深色主题
 *     2 [输入框 空，提示：搜索联系人]
 *     (下面还有内容)
 *
 * The numbers are those of [Screen.elements], also when [limit] leaves some out.
 */
fun render(screen: Screen, lang: Lang, limit: Int = MAX_ELEMENTS): String {
    val say = Say(lang)
    val shown = mostUseful(screen.elements, limit)
    val lines = mutableListOf(say("屏幕：", "Screen: ") + screen.title)
    if (screen.blind) lines += say("(这一屏没有元素列表，只能看图)", "(No element list for this screen. Only the picture shows it.)")
    shown.mapTo(lines) { line(it, say) }
    if (screen.moreBelow || shown.size < screen.elements.size) lines += say("(下面还有内容)", "(More below)")
    return lines.joinToString("\n")
}

private fun line(e: Element, say: Say): String {
    val number = if (e.number > 0) e.number.toString() else "-"
    val role = say(e.role.zh, e.role.en)
    val states = states(e, say).joinToString(say("，", ", "))
    // A hint that serves as the name already stands in the brackets of an empty field.
    val name = short(if (e.role == Role.Input && e.text == e.hint && e.content.isEmpty()) "" else e.text, if (e.number > 0) 160 else 500)
    val noName = if (e.text.isEmpty() && e.number > 0 && e.role != Role.Input) say("(没有文字", "(no text") + idWords(e.viewId).let { if (it.isEmpty()) "" else ", id: $it" } + ")" else ""
    return "$number [${if (states.isEmpty()) role else "$role $states"}] $name$noName".trimEnd()
}

private fun states(e: Element, say: Say): List<String> = buildList {
    when (e.role) {
        Role.Toggle -> e.on?.let { add(if (it) say("开", "on") else say("关", "off")) }
        Role.Radio -> e.on?.let { add(if (it) say("选中", "selected") else say("未选", "not selected")) }
        Role.Slider -> if (e.content.isNotEmpty()) add(short(e.content))
        Role.Input -> {
            if (e.focused) add(say("光标在此", "cursor here"))
            when {
                e.secret -> add(say("密码", "password"))
                e.content.isNotEmpty() -> add(say("内容：", "content: ") + short(e.content, 300))
                else -> add(say("空", "empty"))
            }
            if (e.hint.isNotEmpty() && e.content.isEmpty()) add(say("提示：", "hint: ") + short(e.hint, 80))
        }
        else -> {}
    }
    if (e.selected) add(say("选中", "selected"))
    val usable = e.role !in setOf(Role.Title, Role.Text, Role.Dialog, Role.Icon)
    if (e.number == 0 && usable) add(say("现在不能用", "not available now"))
    if (e.canHold && !e.canTap) add(say("只能长按", "press and hold only"))
}

/** "iv_close" of "com.shop:id/iv_close": often the only name an icon has. */
internal fun idWords(viewId: String): String = clean(viewId.substringAfterLast('/')).takeIf { it.length <= 40 && it.count(Char::isDigit) < 5 } ?: ""
