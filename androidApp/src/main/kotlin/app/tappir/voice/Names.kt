package app.tappir.voice

/**
 * How the sentence model writes the wake words. It knows neither 貘 nor Tappir and writes what sounds the same:
 * "小莫小莫", "Hey tap here".
 */
private const val MO = "[貘莫末墨默沫陌魔磨漠寞摸膜抹模摩蘑么麽没嬷茉谋某猫木牟]"
private const val XIAO = "[小晓笑肖消萧校啸潇]"
private const val GAP = "[\\s,，.。!！?？、]*"
private val name = Regex(
    "$XIAO$GAP$MO(?:$GAP$XIAO$GAP$MO)+|" +
        "\\b(?:hey|hay|hi|he|a|嘿|嗨|黑|诶)$GAP(?:t[aeiou]+[pb]+(?:s|p|y|ie|er|ers|or|ar|ir|eer|ear|ur|a|al|ed|here)?(?:$GAP(?:here|hear|her|year|ear|er|are))?|[塔他她它太泰踏]$GAP[皮比批屁匹啪]$GAP[尔儿而]?)(?![a-z])",
    RegexOption.IGNORE_CASE,
)

/**
 * What was said after the wake word. Everything before it was not meant for us. Null when the wake word is not in there:
 * then the keyword model was fooled, by a television for example, and nothing may start.
 */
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
    "^(?:$XIAO$GAP$MO$GAP)*(?:快|先|马上|赶紧|请)?(?:停下来?|停止|停)+(?:吧|了)?$|" +
        "^(?:hey )?(?:t[aeiou]+[pb]+\\w{0,4} (?:here |her )?)?(?:please )?stop(?: (?:it|now|that|stop))*$",
    RegexOption.IGNORE_CASE,
)

/** Nothing but "stop". A sentence that only has the word in it is not one. */
fun isStop(text: String): Boolean = stop.matches(text.filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(Regex("(?<=[\\u4e00-\\u9fff]) +(?=[\\u4e00-\\u9fff])"), ""))
