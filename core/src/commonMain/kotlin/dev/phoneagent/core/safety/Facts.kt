package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Question
import dev.phoneagent.core.contract.Role

/** Titles that name a page and not a person. */
private val PAGE_NAMES = Regex(
    "^(?:微信|qq|信息|短信|消息|聊天|新信息|新消息|新短信|新建信息|新建短信|新建对话|新对话|发起对话|写信息|写邮件|撰写|撰写邮件|新邮件|电话|拨号|通话|通话记录|最近通话|联系人|通讯录|收藏|个人收藏|详情|发现|我" +
        "|messages?|chats?|new message|new conversation|new chat|start chat|compose|compose email|new email|phone|dialer|recents|call history|contacts?|contact details|contact info|favou?rites|details)$",
)
private val NOT_A_NAME = Regex("^(?:添加|选择|展开|更多|新建|创建|add|select|choose|expand|show|more|create)")
private val GROUP = Regex("[(（]\\s*(?:[3-9]|\\d{2,})\\s*(?:人|位成员|members|people)?[)）]$|群$|群聊|群组|讨论组|\\bgroup\\b|所有人|全员")
private val TO_IN_TEXT = Regex("(?:发送给|发给|转发给|呼叫|拨打|send to|message to|call)\\s*[：:]?\\s*[“\"「]?([^?？。”\"」]{1,40})", RegexOption.IGNORE_CASE)
private val NUMBER = Regex("[+＋]?\\d[\\d\\s()-]{1,18}\\d")

/** Who gets it. */
internal class Recipient(val name: String, val several: Boolean)

internal fun Page.recipient(target: Element?): Recipient {
    // A dialog names its own recipient. The chat behind it may be somebody else.
    if (screen.dialogOpen) {
        val said = around(target).joinToString(" ")
        val name = TO_IN_TEXT.find(said)?.groupValues?.get(1)?.trim().orEmpty()
        return Recipient(name, GROUP.containsMatchIn(plain(name.ifEmpty { said })))
    }
    val fields = screen.elements.filter { it.role == Role.Input && recipient(it) || it.role == Role.Text && RECIPIENT_FIELD.matches(plain(it.text)) }
    if (fields.isNotEmpty()) {
        val names = fields.flatMap { f -> (listOf(f.content) + row(f).filter { it.role != Role.Icon }.map { it.text }).flatMap { it.split(',', '，', ';', '；', '、', '\n') } }
            .map { it.trim() }.filter { it.isNotEmpty() && !RECIPIENT_FIELD.matches(plain(it)) && it.any(Char::isLetterOrDigit) && !NOT_A_NAME.containsMatchIn(plain(it)) && !leaves(Label(it)) }.distinct()
        return Recipient(names.joinToString("、"), names.size > 1 || names.any { GROUP.containsMatchIn(plain(it)) })
    }
    val title = titles.firstOrNull { !PAGE_NAMES.matches(plain(it)) && plain(it) != plain(screen.raw.appName) }.orEmpty()
    return Recipient(title, GROUP.containsMatchIn(plain(title)))
}

private const val LONG = 200

/** The question, made of what stands on the screen and what we typed. */
internal fun Page.question(deed: Deed, target: Element?, typing: String?, lang: Lang): Question {
    val label = label(target)
    val beside = target?.let { t -> row(t).filter { !leaves(Label(it.text)) }.joinToString(" ") { it.text } }.orEmpty()
    val dialog = if (screen.dialogOpen) around(target).joinToString("\n") else ""
    val unknown = if (lang == Lang.Zh) "没看清是谁，请核对" else "Couldn't read who. Please check"
    val written = (listOfNotNull(typing) + draft).distinct().joinToString("\n")
    fun about() = listOf(dialog, beside, titles.firstOrNull().orEmpty()).firstOrNull { it.isNotBlank() }.orEmpty().take(LONG)

    var recipient = ""
    val content: String
    when (deed) {
        Deed.SendMessage, Deed.SendText, Deed.SendMail, Deed.SendVoice, Deed.SendToMany, Deed.ShareLocation, Deed.Forward -> {
            recipient = recipient(target).name.ifBlank { unknown }
            content = written.ifBlank { dialog }
        }
        Deed.Call -> {
            val number = listOf(label.text, dialog, beside, target?.content.orEmpty()).firstNotNullOfOrNull { NUMBER.find(it)?.value }
                ?: screen.elements.firstNotNullOfOrNull { e -> NUMBER.matchEntire((e.content.ifBlank { e.text }).trim())?.value }.orEmpty()
            // In a list of calls the row says who it is; on a contact's page the title does.
            val inRow = beside.takeIf { it.any(Char::isLetter) } ?: target?.text?.takeIf { target.role == Role.Item }
            recipient = (TO_IN_TEXT.find(target?.text.orEmpty())?.groupValues?.get(1)?.trim() ?: recipient(target).name.ifBlank { inRow.orEmpty() }).ifBlank { number }.ifBlank { unknown }
            content = number
        }
        Deed.Post, Deed.Submit, Deed.PrivateNumber, Deed.BlindTap -> content = written.ifBlank { about() }
        else -> content = about()
    }
    return Question(0, deed.risk, deed.words(lang), screen.raw.appName.ifBlank { screen.app }, recipient.take(LONG), content)
}

/** The sentence for the owner's turn, with the amount when the page shows one. */
internal fun Page.handOver(deed: Deed, lang: Lang): String {
    val price = price?.takeIf { deed == Deed.Pay } ?: return deed.words(lang) + if (lang == Lang.Zh) "。" else "."
    return if (lang == Lang.Zh) "${deed.words(lang)}。$price" else "${deed.words(lang)}. $price"
}
