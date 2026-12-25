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
    /** [rows] are the choices for the owner, [tapped] is the one the model went for. */
    class Twins(val name: String, val rows: List<String>, val tapped: String)

    /** Null when there is nothing to ask. */
    fun of(screen: Screen?, tapped: Element, task: TaskRecord, words: Words): Twins? {
        val asked = task.said + " " + task.ownerSaid.joinToString(" ")
        fun wasSaid(s: String) = asked.contains(s, ignoreCase = true)
        val name = head(tapped.text)
        if (screen == null || name.length < 2 || !wasSaid(name) || everybody(name, task.said)) return null
        if (tapped.role == Role.Input || tapped.role == Role.Toggle) return null
        val same = screen.elements.filter { it.number > 0 && it.role == tapped.role && head(it.text).equals(name, ignoreCase = true) }
        val mine = same.indexOfFirst { it.text == tapped.text && it.ref == tapped.ref && it.box == tapped.box }
        if (same.size < 2 || mine < 0) return null
        if (same.none { PHONE.containsMatchIn(it.text) } && !PEOPLE.containsMatchIn("${screen.app} ${screen.raw.appName} ${screen.title}")) return null
        val fits = same.filter { e -> e.text.split(BREAK).drop(1).any { it.length >= 2 && wasSaid(it) } }
        if (fits.size == 1 && fits[0] === same[mine]) return null
        // Many lists show nothing but the name. Then only the place tells them apart.
        val rows = same.mapIndexed { i, e -> if (same.count { it.text == e.text } > 1) words.nth(e.text, same.take(i + 1).count { it.text == e.text }) else e.text }
        if (rows[mine] == tapped.text && task.ownerSaid.any { tapped.text in it }) return null
        return Twins(name, rows, rows[mine])
    }

    /** "给两个王伟都发". Somewhere else, such as in "大家都到了", these words mean nothing. */
    private fun everybody(name: String, said: String): Boolean {
        val n = Regex.escape(name)
        return Regex("""(所有|全部|每个|两个|几个|\b(all|every|each|both)\b)[^，。,.说]{0,8}$n|$n[^，。,.说]{0,3}都""", RegexOption.IGNORE_CASE).containsMatchIn(said)
    }

    private fun head(text: String) = text.trim().split(BREAK).first()

    private val BREAK = Regex("""[\s·,，;；|(（)）:：]+""")
    private val PHONE = Regex("""\d[\d *\-]{4,}""")
    private val PEOPLE = Regex("联系人|通讯录|收件人|电话|信息|短信|微信|contact|people|recipient|dialer|messag|mms|sms|whatsapp|telegram", RegexOption.IGNORE_CASE)
}
