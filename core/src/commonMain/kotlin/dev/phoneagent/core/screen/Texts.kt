package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang

/** Stands between the texts of one row: "WLAN · 已连接". */
internal const val SEP = " · "

/** The name of an element without the details of its row: "WLAN" of "WLAN · 已连接". */
val Element.label: String get() = text.substringBefore(SEP)

internal class Say(private val lang: Lang) {
    operator fun invoke(zh: String, en: String) = if (lang == Lang.Zh) zh else en

    fun quote(s: String) = this("「$s」", "“$s”")

    fun list(items: List<String>) = items.joinToString(this("、", ", "))
}

/**
 * One line of what a person can read. Line breaks would let a page forge lines of our list, and characters
 * without a shape (zero width, text direction, Unicode tags) can carry words that only a model sees.
 */
internal fun clean(s: String, keepLines: Boolean = false): String {
    val out = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i++]
        when {
            c == '\uDB40' -> i++ // First half of every Unicode tag character.
            c == '\n' && keepLines -> out.append(c)
            c.isWhitespace() -> if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
            c.isISOControl() || c in SHAPELESS -> {}
            else -> out.append(c)
        }
    }
    return out.trim().toString()
}

private val SHAPELESS =
    setOf('\u00AD', '\u180E', '\u200B', '\u200C', '\u200E', '\u200F', '\uFEFF', '\uFFFC') + ('\u202A'..'\u202E') + ('\u2060'..'\u206F')

/** For comparing: no spaces, no upper case, no full-width forms. */
internal fun fold(s: String): String = buildString(s.length) {
    for (c in clean(s)) {
        if (c.isWhitespace()) continue
        append((if (c in '！'..'～') c - 0xFEE0 else c).lowercaseChar())
    }
}

/** For names that carry a counter, such as "微信(3)". Not for list rows, where "文档(1)" and "文档(2)" are two things. */
internal fun foldName(s: String): String = fold(s).replace(COUNTER, "")

private val COUNTER = Regex("""\(\d+\+?\)$""")

internal fun short(s: String, max: Int = 40): String = clean(s).let { if (it.length <= max) it else it.take(max - 1).trimEnd { c -> c.isWhitespace() || c.isHighSurrogate() } + "…" }

private const val HALF_DAY = "上午|下午|早上|晚上|凌晨|中午|am|pm|a\\.m\\.|p\\.m\\."
private val TIME = Regex("""^(?:($HALF_DAY)\s?)?(\d{1,2})[:：](\d{2})(?:[:：](\d{2}))?(?:\s?($HALF_DAY))?$""", RegexOption.IGNORE_CASE)

internal fun isTime(s: String) = TIME.matches(s)

/** Seconds since midnight for a text such as "晚上8:15" or "20:15"; null when it is no time. */
internal fun timeOf(s: String): Int? {
    val (before, h, m, sec, after) = TIME.find(s)?.destructured ?: return null
    val half = (before + after).lowercase()
    val hour = h.toInt() % 24
    val hours = when {
        half.isEmpty() -> hour
        half in setOf("下午", "晚上", "pm", "p.m.") -> hour % 12 + 12
        half == "中午" -> if (hour < 11) hour + 12 else hour
        else -> hour % 12
    }
    return hours * 3600 + m.toInt() * 60 + (sec.toIntOrNull() ?: 0)
}

private val ON = setOf("1", "on", "true", "checked", "开", "开启", "已开启", "打开", "已打开", "已启用")
private val OFF = setOf("0", "off", "false", "unchecked", "notchecked", "关", "关闭", "已关闭", "已停用", "未开启")
private val STATES = ON + OFF + setOf("开关", "switch", "toggle", "checkbox", "selected", "notselected", "已选择", "未选择", "已选中", "未选中")

/** Texts such as "已关闭" on the switch itself. They are its state, not its name. */
internal fun isState(s: String) = fold(s) in STATES

internal fun onOff(s: String): Boolean? = fold(s).let { if (it in ON) true else if (it in OFF) false else null }

/** False for class names such as com.android.settings.SubSettings, which some phones report as the page title. */
internal fun isForPeople(s: String): Boolean =
    s.isNotEmpty() && !(s.none { it.isWhitespace() } && (CLASS_NAME.matches(s) || CAMEL.matches(s)))

private val CLASS_NAME = Regex("""[A-Za-z][\w$]*([./$][\w$]+)+|\w*(Activity|Fragment)\w*""")
private val CAMEL = Regex("""([A-Z][a-z0-9]+){2,}""")
