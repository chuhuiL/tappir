package dev.phoneagent.core.features

/** Things that are never typed by code, never offered and never put into a prompt: codes, passwords, card numbers. */
internal object Private {
    private val SECRET_WORDS = Regex(
        "密码|口令|验证码|校验码|动态码|短信码|安全码|确认码|授权码|激活码|邀请码|提取码|恢复码|" +
            "password|passwd|pwd|passcode|passphrase|captcha|(?<![a-z])(?:otp|2fa|pin|cvv2?|cvc2?|cvn)(?![a-z])|one[- _]?time|" +
            "(?:verif[a-z]*|security|auth[a-z]*|sms|login|recovery|backup|invite|confirmation|access)[- _]?code",
        RegexOption.IGNORE_CASE,
    )
    private val CARD_WORDS = Regex(
        "卡号|银行卡|信用卡|储蓄卡|借记卡|工资卡|有效期|持卡人|支付|付款|" +
            "card[- _]?(?:number|no|num|holder)|(?:credit|debit|bank)[- _]?card|expir|(?<![a-z])(?:mm ?/ ?yy|iban)",
        RegexOption.IGNORE_CASE,
    )
    /** "Code" alone is a one-time code, unless it says otherwise. */
    private val PLAIN_CODE = Regex("(?<![a-z])code(?![a-z])", RegexOption.IGNORE_CASE)
    private val HARMLESS_CODE = Regex("(?:zip|post(?:al)?|country|area|tax|credit|company|organi[sz]ation)[- _]?code", RegexOption.IGNORE_CASE)

    /** [label] is everything known about a field: label, hint, text beside it, view id. */
    fun isPrivateField(label: String): Boolean {
        val text = fold(label)
        return SECRET_WORDS.containsMatchIn(text) || CARD_WORDS.containsMatchIn(text) ||
            PLAIN_CODE.containsMatchIn(HARMLESS_CODE.replace(text, ""))
    }

    fun speaksOfCodes(line: String) = SECRET_WORDS.containsMatchIn(fold(line))

    private val LONG_NUMBER = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){11,18}[Xx]?(?![0-9])")
    private val LINK = Regex("(https?://[^\\s/\\u4e00-\\u9fff]+)/[^\\s\\u4e00-\\u9fff]+")
    private val CODE = Regex("[A-Za-z0-9]{4,}")

    fun isCardNumber(text: String): Boolean {
        val digits = fold(text).filter { it.isDigit() }
        if (digits.length !in 13..19 || fold(text).any { !it.isDigit() && it != ' ' && it != '-' }) return false
        val sum = digits.reversed().mapIndexed { i, c -> if (i % 2 == 0) c.digitToInt() else (c.digitToInt() * 2).let { if (it > 9) it - 9 else it } }.sum()
        return sum % 10 == 0
    }

    private val WEIGHTS = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)

    fun isIdNumber(text: String): Boolean {
        val id = fold(text).filter { it.isLetterOrDigit() }.uppercase()
        if (id.length != 18 || id.take(17).any { !it.isDigit() }) return false
        return "10X98765432"[WEIGHTS.indices.sumOf { id[it].digitToInt() * WEIGHTS[it] } % 11] == id[17]
    }

    /** The lines as they may be shown to a model. */
    fun hide(lines: List<String>): List<String> = lines.mapIndexed { i, line ->
        val coded = speaksOfCodes(line) || i > 0 && speaksOfCodes(lines[i - 1]) && line.length <= 12
        // A link can hold a login. The model only needs to know where it leads.
        val masked = LONG_NUMBER.replace(LINK.replace(line) { it.groupValues[1] + "/…" }) { m -> if (isCardNumber(m.value) || isIdNumber(m.value)) dots(m.value) else m.value }
        if (!coded) masked else CODE.replace(masked) { m -> if (m.value.any { it.isDigit() }) dots(m.value) else m.value }
    }

    private fun dots(s: String) = "•".repeat(s.length)
}
