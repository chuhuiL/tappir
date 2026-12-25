package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.BlankKind

/** Finds what belongs to a person rather than to the phone: names, messages, numbers, addresses in a sentence. */
internal object Personal {
    data class Find(val words: String, val kind: BlankKind, val what: What)
    enum class What { Who, Message, Digits, Email, Link }

    private const val STOP = "[^\\s，。,.!！?？:：;；、「」“”\"'\\u0000]"
    private const val ME = "我|自己|一个|一些|几个|某|你|他|她|它|大家|所有|手机|电脑|电视|平板|客服|这|那|每|一下|上次|下次|平时|平常|往常|以前|之前|刚才|爸妈用|老人用"
    private val nameZh = listOf(
        Regex("(?:给|跟|和|向|对(?!方)|替|帮|约|找|问|通知|提醒|告诉|联系)($STOP{1,8}?)(?=发|打(?!开)|说|回(?!来)|写|拨|视频|语音|留言|转|报)"),
        Regex("(?:告诉|通知|提醒|联系|呼叫|打给|发给|回复|拨打|转发给|分享给|打电话给|发短信给|发消息给)($STOP{1,8}?)(?=[，,。:：「“\"\\s]|$|说|我|他|她|你|您|别|不|要|记得|快|可以|明天|今天|今晚|晚上)"),
        Regex("(?:和|跟|与|打开|看看|看|找|翻)(?:和|跟|与)?($STOP{1,8}?)的(?=聊天|对话|电话|微信|短信|消息|号码|朋友圈|邮件|主页|头像|位置|生日)"),
    )
    private val messageZh = Regex("(?:回复说|回复道|内容(?:是|为)|写着|说|写|留言|回复)[:：，,]?\\s*[「“\"]?([^」”\"\\u0000]{2,})[」”\"]?$")
    private val messageContext = Regex("短信|消息|微信|信息|邮件|留言|回复|告诉|发给|朋友圈|微博|评论")
    private val nameEn = listOf(
        Regex("\\b(?:[Tt]o|[Cc]all|[Tt]ext|[Mm]essage|[Mm]sg|[Ee]mail|[Tt]ell|[Aa]sk|[Rr]emind|[Pp]ing|[Dd]ial|[Ww]ith|[Ff]rom|[Ff]or)\\s+([A-Z][A-Za-z'’-]*(?:\\s[A-Z][A-Za-z'’-]*){0,2})"),
        Regex("\\b(?:call|text|message|email|tell|ask|remind|ping|dial)\\s+((?:my\\s)?[a-z][a-z'’-]*)(?=\\s|$|[,.:])", RegexOption.IGNORE_CASE),
        Regex("\\b([A-Z][A-Za-z-]*)['’]s\\s(?=chat|number|messages?|phone|photos?|email|address|location|birthday)"),
    )
    private val messageEn = Regex("(?:\\b|(?=\\u0000))(?:saying|that says|say|with the text|write|\\u0000\\s+that)[:,]?\\s+[“\"]?([^”\"\\u0000]{2,})[”\"]?$", RegexOption.IGNORE_CASE)
    private val messageContextEn = Regex("\\b(?:text|message|msg|email|mail|tell|reply|post|comment)\\b", RegexOption.IGNORE_CASE)
    private val notNames = "me us it him her them everyone someone somebody one some the a an my this that all new now please up back about if to when".split(' ').toSet()
    private val secret = Regex("(?:密码|口令|验证码|取件码|\\b(?:pin|password|passcode|code))[^0-9A-Za-z\\u0000]{0,3}(?:是|为|is )?\\s?([0-9A-Za-z-]*[0-9][0-9A-Za-z-]*)", RegexOption.IGNORE_CASE)
    private val quoted = Regex("[「“\"《]([^」”\"》\\u0000]{1,200})[」”\"》]")
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")
    private val link = Regex("(?:https?://|www\\.)[^\\s，。「」“”\"\\u0000]+", RegexOption.IGNORE_CASE)
    private val digits = Regex("\\+?[0-9０-９](?:[\\s()-]{0,2}[0-9０-９]){4,}")

    /** In the order they should become blanks: the surest first. [sentence] is a template; blanks are left alone. */
    fun find(sentence: String): Find? {
        val s = pieces(sentence).joinToString("") { if (it is Piece.Plain) it.text else "\u0000" }
        email.find(s)?.let { return Find(it.value, BlankKind.Text, What.Email) }
        link.find(s)?.let { return Find(it.value, BlankKind.Text, What.Link) }
        digits.find(s)?.let { return Find(it.value.trim(), BlankKind.Number, What.Digits) }
        secret.find(s)?.let { return Find(it.groupValues[1], BlankKind.Text, What.Digits) }
        quoted.findAll(s).map { it.groupValues[1] }.firstOrNull { !UiWords.only(it) }?.let { return Find(it, BlankKind.Text, What.Message) }
        names(s).firstOrNull()?.let { return Find(it, BlankKind.Person, What.Who) }
        val message = (if (messageContext.containsMatchIn(s)) messageZh.find(s) else null) ?: if (messageContextEn.containsMatchIn(s)) messageEn.find(s) else null
        return message?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && !UiWords.only(it) }?.let { Find(it, BlankKind.Text, What.Message) }
    }

    fun isName(sentence: String, words: String): Boolean = names(sentence).any { it.equals(words, ignoreCase = true) }

    fun hasLongNumber(text: String): Boolean = digits.containsMatchIn(text)
    fun hasLink(text: String): Boolean = link.containsMatchIn(text) || email.containsMatchIn(text)

    private fun names(s: String): Sequence<String> =
        nameZh.asSequence().flatMap { it.findAll(s) }.map { it.groupValues[1] }.filter { !Regex("^(?:$ME)").containsMatchIn(it) && !UiWords.only(it) } +
            nameEn.asSequence().flatMap { it.findAll(s) }.map { it.groupValues[1] }
                .filter { n -> n.lowercase().split(' ').let { w -> w.first() !in notNames || (w.first() == "my" && w.size > 1) } && !UiWords.only(n) }
}
