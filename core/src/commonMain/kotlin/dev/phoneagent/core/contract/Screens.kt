package dev.phoneagent.core.contract

import kotlinx.serialization.Serializable

@Serializable
enum class Lang { Zh, En }

@Serializable
enum class Role(val zh: String, val en: String) {
    Button("按钮", "button"), Item("条目", "item"), Toggle("开关", "switch"), Input("输入框", "field"),
    Tab("标签页", "tab"), Radio("单选", "option"), Slider("滑块", "slider"), Icon("图标", "icon"),
    Title("标题", "title"), Text("文字", "text"), Dialog("弹窗", "dialog"),
}

/** One line of the cleaned list that the model and the safety policy both see. */
@Serializable
data class Element(
    /** 1, 2, 3 … for things that can be used; 0 for plain text. */
    val number: Int,
    val ref: Int,
    val role: Role,
    /** What it says. For an input this is its label, not its content. */
    val text: String,
    val hint: String = "",
    /** Typed text of an input. Empty for password fields. */
    val content: String = "",
    val on: Boolean? = null,
    val selected: Boolean = false,
    val focused: Boolean = false,
    val secret: Boolean = false,
    val viewId: String = "",
    val box: Box,
    val canTap: Boolean = false,
    val canHold: Boolean = false,
    val canType: Boolean = false,
    val canScroll: Boolean = false,
)

class Screen(
    val raw: RawScreen,
    /** For people and for the log: "设置 · 显示". */
    val title: String,
    val elements: List<Element>,
    val dialogOpen: Boolean = false,
    val moreBelow: Boolean = false,
    /** Same app, same elements, same states: same fingerprint. Clocks, cursors and positions don't count. */
    val fingerprint: String,
    /** No usable list. Only the picture can be trusted. */
    val blind: Boolean = false,
) {
    val app: String get() = raw.app
    val look: Long get() = raw.look

    fun element(number: Int): Element? = if (number <= 0) null else elements.firstOrNull { it.number == number }
}

/** Enough to recognise a page again on another day and another phone. */
@Serializable
data class PageMark(val app: String, val title: String = "", val landmarks: List<String> = emptyList())

/** Enough to find an element again on another day. Texts may contain blanks such as {谁}. */
@Serializable
data class Selector(
    val role: Role,
    val text: String = "",
    val viewId: String = "",
    /** Text of the closest title or row, when several elements look the same. */
    val near: String = "",
    /** Position among equal matches, from the top. */
    val nth: Int = 0,
    /** Where it was. Used only to choose between equal matches, never on its own. */
    val at: Point? = null,
)

/** What one move did, found by comparing two looks. Written by code, never by the model. */
data class Change(
    /** One line for the model and the owner, such as "深色主题: 关 → 开". */
    val line: String,
    val nothing: Boolean = false,
    val pageChanged: Boolean = false,
    /** Field name to content, when typed text left the page through a button such as 保存 or 发送. */
    val submitted: Map<String, String>? = null,
)

interface ScreenReader {
    fun read(raw: RawScreen, lang: Lang): Screen

    /** [typed] holds texts typed on this page and not yet submitted, by field name. */
    fun compare(before: Screen, after: Screen, move: Move, typed: Map<String, String>, lang: Lang): Change

    fun mark(screen: Screen): PageMark

    /** True when [screen] is the page that [mark] was taken from. Changed list rows are allowed. */
    fun matches(screen: Screen, mark: PageMark): Boolean

    fun selector(screen: Screen, element: Element): Selector

    /** The one element that fits, or null when there is none or when it is ambiguous. */
    fun find(screen: Screen, selector: Selector): Element?
}
