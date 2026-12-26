package app.tappir.voice

/*
 * How the sentence model writes the wake words. It knows neither 貘 nor Tappir and writes something that sounds similar:
 * "小莫小莫", "消磨消磨", "Hey tapper", "Hey tap here", "黑塔本". The lists come from 69 synthetic voices, clean, with
 * music and from across a room. This wide net only says where the wake word ends, so that the rest can be shown.
 */
private const val GAP = "[\\s,，.。!！?？、]*"
private const val MO = "[貘莫末墨默沫陌魔磨漠寞摸膜抹模摩蘑么没嬷茉谋某木牟慕目牧梦波破]"
private const val XIAO = "[小晓笑肖消萧校啸潇孝夏想项羡像向宵效叫让杨]"
private const val HEY = "(?<![a-z])(?:hey|hay|hi|he|hate|pay|a|嘿|黑|嗨|诶|可以|配|佩)"
private const val HERE = "(?:here|hear|her|year|are you|are|your|you|而已|而语|而|尔|儿|于|语)"
private const val TAP = "(?:t(?:a|o|u|ai|ar)[pbv]{1,2}(?:here|hear|her|year|you|are)?(?:$GAP$HERE)?(?![a-z])" +
    "|t(?:a|ai|al|ar|am|o|u)[pbvm]{1,2}[a-z]{1,4}(?![a-z])" +
    "|[塔他踏它太铁台][皮比批屁匹本平不贝倍巴布别兵盆普婆朋崩]$GAP[尔儿而日]?)"
private val alike = Regex(
    "$XIAO$GAP(?:$MO|不|过)$GAP$XIAO(?:$GAP$MO)?(?:$GAP$XIAO$GAP$MO)*|$HEY$GAP$TAP",
    RegexOption.IGNORE_CASE,
)

/*
 * What really can be the wake word: every character reads xiao or mo, and none belongs to a common word such as 消磨 or
 * 小魔女. In English the "hey" has to be there, and the name has to sound like Tappir: not "he tapped", not "a table".
 * "Hey tap here" is how half of the voices are written; "Hey, tap here to continue" is something else.
 */
private const val XIAO_ONLY = "[小晓笑肖萧校啸潇孝宵效]"
private const val MO_ONLY = "(?:魔(?![女头王鬼法术方])|陌(?!生)|模(?![型样特式])|摩(?!托)|蘑(?!菇)|末(?![日尾班])|默(?![默认])|沫(?!沫)|磨(?![坊刀蹭])|莫(?!名其|斯科)|[貘墨漠寞摸膜抹嬷茉])"
private val certain = Regex(
    "$XIAO_ONLY$GAP$MO_ONLY$GAP$XIAO_ONLY$GAP$MO_ONLY|" +
        "(?<![a-z])(?:hey|hay|嘿|嗨|黑)$GAP(?:t[aou]i?[pb]{1,2}(?:y|i|i?a|i?er|[aieo]r|eer)s?(?![a-z])|t[ao]p$GAP(?:(?:here|hear|ear|year)(?![a-z])(?!$GAP(?:to|for|if|and|or|when|now)(?![a-z]))|[尔儿而])|[塔踏][皮比屁批]$GAP[尔儿而])",
    RegexOption.IGNORE_CASE,
)

/** [said] is what came after the wake word. Without [sure] it only sounded a bit like it, and the owner is asked. */
data class Called(val said: String, val sure: Boolean)

/** Everything before the wake word was not meant for us. Null when there is nothing like it in there. */
fun afterName(text: String): Called? {
    var said = text
    var found = false
    var sure = false
    while (true) {
        val one = alike.find(said) ?: break
        // The first may stand anywhere. A second one counts only right behind it: somebody was not sure of being heard.
        if (found && one.range.first > 0) break
        found = true
        // Looked for in the whole text, because the next character decides whether 小魔 is a 小魔女.
        if ((certain.find(said, one.range.first)?.range?.first ?: said.length) in one.range) sure = true
        said = tidy(said.substring(one.range.last + 1))
    }
    return if (found) Called(said, sure) else null
}

/** Without what a pause leaves at the ends. */
fun tidy(text: String): String = text.trim { it.isWhitespace() || it in ",，.。、!！;；:：" }

private val stop = Regex(
    "^(?:$XIAO$MO)*(?:快|先|马上|赶紧|请)?(?:停下来?|停止|停)+(?:吧|了)?$|" +
        "^(?:hey )?(?:$TAP )?(?:please )?stop(?: (?:it|now|that|stop))*$",
    RegexOption.IGNORE_CASE,
)

/** Nothing but "stop". A sentence that only has the word in it is not one. */
fun isStop(text: String): Boolean = stop.matches(text.filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(Regex("(?<=[\\u4e00-\\u9fff]) +(?=[\\u4e00-\\u9fff])"), ""))
