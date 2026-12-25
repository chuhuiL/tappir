package app.tappir.voice

/*
 * How the sentence model writes the wake words. It knows neither 貘 nor Tappir and writes something that sounds the same:
 * "小莫小莫", "消磨消磨", "Hey tapper", "Hey tap here", "黑塔本". The lists come from 69 synthetic voices, clean, with
 * music and from across a room. They can be generous, because the small model must have heard the word as well.
 */
private const val GAP = "[\\s,，.。!！?？、]*"
private const val MO = "[貘莫末墨默沫陌魔磨漠寞摸膜抹模摩蘑么没嬷茉谋某木牟慕目牧梦波破]"
private const val XIAO = "[小晓笑肖消萧校啸潇孝夏想项羡像向宵效叫让杨]"
private const val HEY = "(?<![a-z])(?:hey|hay|hi|he|hate|pay|a|嘿|黑|嗨|诶|可以|配|佩)"
private const val HERE = "(?:here|hear|her|year|are you|are|your|you|而已|而语|而|尔|儿|于|语)"
private const val TAP = "(?:t(?:a|o|u|ai|ar)[pbv]{1,2}(?:here|hear|her|year|you|are)?(?:$GAP$HERE)?(?![a-z])" +
    "|t(?:a|ai|al|ar|am|o|u)[pbvm]{1,2}[a-z]{1,4}(?![a-z])" +
    "|[塔他踏它太铁台][皮比批屁匹本平不贝倍巴布别兵盆普婆朋崩]$GAP[尔儿而日]?)"
private val name = Regex(
    "$XIAO$GAP(?:$MO|不|过)$GAP$XIAO(?:$GAP$MO)?(?:$GAP$XIAO$GAP$MO)*|$HEY$GAP$TAP",
    RegexOption.IGNORE_CASE,
)

/** What was said after the wake word. Everything before it was not meant for us. Null when the wake word is not in there. */
fun afterName(text: String): String? {
    var said = text
    var found = false
    while (true) {
        val one = name.find(said) ?: break
        // The first may stand anywhere. A second one counts only right behind it: somebody was not sure of being heard.
        if (found && one.range.first > 0) break
        found = true
        said = tidy(said.substring(one.range.last + 1))
    }
    return said.takeIf { found }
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
