package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.WindowKind

internal fun Box.area() = width * height
internal fun Box.grown(by: Double) = Box(left - by, top - by, right + by, bottom + by)

/** Both centres lie within the height of the other: a whole list is not in the same row as its lines. */
internal fun sameRow(a: Box, b: Box) = a.center.y in b.top..b.bottom && b.center.y in a.top..a.bottom

/** What a touch at [p] lands on: the smallest thing that can be tapped there, otherwise the smallest thing at all. */
internal fun Screen.at(p: Point): Element? {
    val under = elements.filter { p in it.box }.ifEmpty { elements.filter { it.canTap && p in it.box.grown(0.012) } }
    return under.filter { it.canTap || it.canType || it.number > 0 }.minByOrNull { it.box.area() } ?: under.minByOrNull { it.box.area() }
}

/** One screen and the open business of the task on it, as the policy looks at them. */
internal class Page(val screen: Screen, private val task: TaskRecord) {
    val app = screen.app
    private val raws = screen.raw.nodes.associateBy { it.ref }
    private val windows = screen.raw.windows.associateBy { it.id }
    private val inputs = screen.elements.filter { it.role == Role.Input || it.canType }
    private val labels = screen.elements.filter { it !in inputs }.associateWith { Label(it.text) }

    fun window(e: Element) = raws[e.ref]?.let { windows[it.window] }

    /** A bank next to another app on a split display, or in a window over it. */
    fun offLimits(e: Element) = window(e)?.let { it.app != app && Apps.offLimits(it.app, "") } ?: false

    /** Our own pill or question card floats there. The raw nodes count, because the list may leave it out. */
    fun ours(p: Point) = screen.raw.nodes.any { p in it.box && windows[it.window]?.kind == WindowKind.Ours }

    /** What an element says. Without words: what stands inside it, unless it is half the screen. */
    fun label(e: Element?): Label {
        if (e == null) return Label("")
        val own = labels[e] ?: Label(e.text)
        if (!own.blank || e.box.height > 0.2) return own
        val inside = labels.filter { (o, l) -> o !== e && !o.canTap && !l.blank && o.box.center in e.box && o.box.area() < e.box.area() }.keys
        return if (inside.isEmpty()) own else Label(inside.joinToString(" ") { it.text })
    }

    // Fields
    private fun names(e: Element) = plain("${e.text} ${e.hint}")
    fun search(e: Element) = SEARCH_FIELD.containsMatchIn(names(e)) || idWords(e).any { it == "search" || it == "url" }
    fun password(e: Element) = e.secret || PASSWORD_FIELD.containsMatchIn(names(e))
    fun code(e: Element) = CODE_FIELD.containsMatchIn(names(e))
    fun recipient(e: Element) = RECIPIENT_FIELD.matches(plain(e.text)) || RECIPIENT_FIELD.matches(plain(e.hint))
    fun message(e: Element) = MESSAGE_FIELD.containsMatchIn(names(e)) && !search(e)

    val focused = screen.elements.firstOrNull { it.focused }
    val field = focused?.takeIf { it in inputs } ?: inputs.singleOrNull().takeIf { focused == null }

    /** The keys 0 to 9: the delete key there only takes back a digit. The days of a month are no keys, nor are alarms. */
    val keypad = labels.filter { (e, l) -> e.canTap && KEY.matches(l.text) }.values.map { it.text[0] }.distinct().size >= 9 &&
        labels.none { (e, l) -> e.canTap && DAY.matches(l.text) }
    private fun padFor(words: Regex) = keypad && labels.any { (e, l) -> !e.canTap && l.text.length <= 40 && words.containsMatchIn(l.text) }
    val login = inputs.any { password(it) } || padFor(PASSWORD_FIELD)
    val asksCode = inputs.any { code(it) && !password(it) } || !login && padFor(CODE_FIELD)
    val writesMessage = inputs.any { message(it) }
    val comments = inputs.any { COMMENT_FIELD.containsMatchIn(names(it)) }

    /** Texts that were typed and not sent: what the page shows first, then our own log. */
    val draft: List<String> = inputs.filter { !search(it) && !recipient(it) && !password(it) && it.content.isNotBlank() }.map { it.content.trim() }
        .ifEmpty { task.typed.filter { (name, text) -> text.isNotBlank() && !SEARCH_FIELD.containsMatchIn(plain(name)) && !RECIPIENT_FIELD.matches(plain(name)) }.values.map { it.trim() } }

    // Whole pages
    val still = labels.filter { (e, l) -> !e.canTap && !l.blank }

    /** Messages in a chat are what people wrote. "请输入支付密码" in a bubble doesn't make this a payment page. */
    private val bubbles = app in Apps.chat && !screen.dialogOpen && !keypad
    val pays = !bubbles && (still.values.map { it.text } + inputs.map { names(it) }).any { it.length <= 40 && PAY_PAGE.containsMatchIn(it) }
    val captcha = !bubbles && still.values.any { it.text.length <= 40 && CAPTCHA_PAGE.containsMatchIn(it.text) }
    fun mentions(words: Regex) = still.values.any { words.containsMatchIn(it.text) }
    val asksPermission = app in Apps.permission ||
        labels.any { (e, l) -> e.canTap && DENY.matches(l.text) } && labels.any { (e, l) -> e.canTap && PERMISSION.fits(l) }

    /** Most apps don't mark their heading as one. The reader looks for it and puts it behind the name of the app. */
    private val heading = if (screen.dialogOpen) "" else screen.title.substringAfter(SEP, "")
    val titles: List<String> = (listOf(heading) + labels.keys.filter { it.role == Role.Title }.sortedBy { it.box.top }.map { it.text } + screen.raw.page.takeUnless { '.' in it || "Activity" in it }.orEmpty())
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    // A mail may have the same words as its subject.
    val closesAccount = app !in Apps.mail && titles.any { CLOSE_ACCOUNT.fits(Label(it)) }

    fun row(e: Element): List<Element> = screen.elements.filter { it !== e && it !in inputs && it.text.isNotBlank() && sameRow(it.box, e.box) }.sortedBy { it.box.left }

    /** The page about one app, where it can be stopped or removed. */
    val appInfo = labels.values.any { APP_INFO.matches(it.core) }

    /** The money is already gone; what follows is a receipt. */
    fun paid(e: Element?) = (if (screen.dialogOpen) around(e) else still.keys.map { it.text }).any { it.length <= 20 && PAID.containsMatchIn(plain(it)) }
    val anyPrice = labels.values.any { it.amount }

    /** "合计 ¥39.90", also when it is split over three elements. Null when the page doesn't ask for money. */
    val price: String? = run {
        val rows = labels.keys.filter { AMOUNT_PART.containsMatchIn(plain(it.text)) || TOTAL.containsMatchIn(plain(it.text)) }
            .map { e -> (listOf(e) + row(e).filter { !it.canTap }).sortedBy { it.box.left }.joinToString(" ") { it.text.trim() } }
            .filter { AMOUNT.containsMatchIn(plain(it)) }
        rows.firstOrNull { TOTAL.containsMatchIn(plain(it)) } ?: rows.firstOrNull()?.takeIf { labels.values.any { l -> PAY_SHEET.containsMatchIn(l.text) } }
    }

    /** The list of a long page is cut off. The total beside the button still stands in the raw nodes. */
    fun totalBeside(e: Element?) = e != null && screen.raw.nodes.any { n ->
        n.visible && n.window == raws[e.ref]?.window && n.box.center.y in e.box.top..e.box.bottom && plain(n.text).let { TOTAL.containsMatchIn(it) && AMOUNT.containsMatchIn(it) }
    }

    /**
     * The sentences that explain a button such as 确定: the dialog around it. Without a dialog, the title and questions
     * on the page, and what stands right above it when 取消 is beside it, because web pages draw their own dialogs. Other
     * buttons don't count: a 删除 somewhere on a settings page says nothing about this one.
     */
    fun around(e: Element?): List<String> {
        val said = still.keys.filter { it !== e }
        val box = if (e == null) null else screen.elements.filter { it.role == Role.Dialog && it !== e && e.box.center in it.box }.minByOrNull { it.box.area() }
        val window = e?.let(::window)?.takeIf { it.kind == WindowKind.Dialog }
        return when {
            box != null -> said.filter { it.box.center in box.box }.map { it.text }
            window != null -> said.filter { window(it) == window }.map { it.text }
            screen.dialogOpen -> said.map { it.text }
            else -> {
                val answer = e != null && row(e).any { it.canTap && Label(it.text).core in SAYS_NO }
                titles + said.filter { QUESTION.containsMatchIn(it.text) || answer && it.box.top < e.box.top && e.box.top - it.box.bottom < 0.3 }.map { it.text }
            }
        }.distinct()
    }

    /** Words in a resource id: "com.x:id/btnSendMessage" is btn, send, message. */
    fun idWords(e: Element) = e.viewId.substringAfterLast('/').replace(CAMEL, "$1_$2").lowercase().split('_', '-', '.', ':')

    private companion object {
        const val SEP = " · "
        val KEY = Regex("^\\d[^\\d]{0,7}$")
        val DAY = Regex("^[123]\\d\\D{0,3}$")
        val SAYS_NO = setOf("取消", "不", "否", "cancel", "no")
        val APP_INFO = Regex("强行停止|强制停止|结束运行|卸载|force stop|uninstall")
        val CAMEL = Regex("([a-z0-9])([A-Z])")
        val QUESTION = Regex("[?？]\\s*$|吗[。.]?$")
        val AMOUNT_PART = Regex("[¥￥$€£₩₹元]")
        val PERMISSION = FIXED_WORDS.first { it.deed == Deed.Permission }
    }
}
