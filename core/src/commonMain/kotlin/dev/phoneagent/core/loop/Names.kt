package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.TaskRecord

/** Finds what the model meant by a name. It writes "打开时钟应用" when the app is called 时钟. */
internal object Names {
    fun app(asked: String, apps: List<AppInfo>): AppInfo? {
        val want = plain(asked)
        if (want.isEmpty()) return null
        fun names(a: AppInfo) = (a.otherNames + a.name).map(::plain).filter { it.isNotEmpty() }
        apps.firstOrNull { plain(it.name) == want || it.id == asked.trim() }?.let { return it }
        apps.firstOrNull { want in names(it) }?.let { return it }
        val inside = apps.map { a -> a to (names(a).filter { it.length >= 2 && it in want }.maxOfOrNull { it.length } ?: 0) }.filter { it.second > 0 }
        val longest = inside.maxOfOrNull { it.second }
        inside.filter { it.second == longest }.singleOrNull()?.let { return it.first }
        return if (inside.isEmpty() && want.length >= 2) apps.filter { a -> names(a).any { want in it } }.singleOrNull() else null
    }

    fun page(asked: String, pages: List<PageInfo>): PageInfo? = pages.firstOrNull { plain(it.name) == plain(asked) }

    /** True when the model says one thing and points at another. */
    fun mismatch(target: String, e: Element): Boolean {
        val said = plain(ROLE_WORDS.replace(target.lowercase(), ""))
        val label = plain(e.text + e.hint + e.content + e.viewId.substringAfterLast('/'))
        if (said.isEmpty() || label.isEmpty() || wide(said) != wide(plain(e.text + e.hint + e.content))) return false
        return if (wide(said)) said.none { it in label } else said !in label && label !in said &&
            target.lowercase().split(NOT_WORD).none { it.length >= 3 && it in label }
    }

    private fun wide(s: String) = s.any { it > '\u2E7F' }

    private fun plain(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

    private val ROLE_WORDS = Regex("按钮|图标|输入框|开关|标签页?|选项|条目|\\b(button|icon|field|switch|tab|option|item|the)\\b")
    private val NOT_WORD = Regex("[^a-z0-9]+")
}

/**
 * Two people with the same name. A small model quietly wrote to the first 王伟, so code asks. Only among
 * people: search results in the settings also share names, and there a wrong guess costs nothing.
 */
internal object Namesakes {
    /** The rows to choose from, or null when there is nothing to ask. */
    fun rows(screen: Screen, tapped: Element, task: TaskRecord): List<String>? {
        val asked = task.said + " " + task.ownerSaid.joinToString(" ")
        val name = head(tapped.text)
        if (name.length < 2 || name !in asked || ALL.containsMatchIn(task.said)) return null
        if (tapped.role == Role.Input || tapped.role == Role.Toggle || task.ownerSaid.any { tapped.text in it }) return null
        val rows = screen.elements.filter { it.number > 0 && it.role == tapped.role && head(it.text) == name }.map { it.text }.distinct()
        if (rows.size < 2) return null
        if (rows.none { PHONE.containsMatchIn(it) } && !PEOPLE.containsMatchIn("${screen.app} ${screen.raw.appName} ${screen.title}")) return null
        val fits = rows.filter { row -> row.split(BREAK).drop(1).any { it.length >= 2 && it in asked } }
        return if (fits == listOf(tapped.text)) null else rows
    }

    private fun head(text: String) = text.trim().split(BREAK).first()

    private val BREAK = Regex("""[\s·,，;；|(（)）:：]+""")
    private val PHONE = Regex("""\d[\d *\-]{4,}""")
    private val ALL = Regex("""所有|全部|每个|都|\b(all|every|each|both)\b""", RegexOption.IGNORE_CASE)
    private val PEOPLE = Regex("联系人|通讯录|收件人|电话|信息|短信|微信|contact|people|recipient|dialer|messag|mms|sms|whatsapp|telegram", RegexOption.IGNORE_CASE)
}
