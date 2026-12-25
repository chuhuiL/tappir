package dev.phoneagent.core.features

/** Things that are never typed by code, never offered and never put into a prompt: codes, passwords, card numbers. */
internal object Private {
    private val SECRET_WORDS = Regex(
        "密码|口令|验证码|校验码|动态码|短信码|安全码|确认码|授权码|激活码|邀请码|提取码|恢复码|登[录陆]码|随机码|一次性码|" +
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
    private val EVERYDAY_CODE = Regex("(?:pick-?\\s?up|booking|reservation|order|tracking|promo|discount|coupon|voucher|gift|dress|qr|bar|source|product|city|flight)[- _]?code", RegexOption.IGNORE_CASE)
    /** Fields for a code that don't say "code". Most of them speak of the phone or mailbox it was sent to. */
    private val CODE_FIELD = Regex(
        "验证(?!手机|邮箱|邮件)|(?<![0-9-])[4-8]\\s?位|密保|收到的|发送[到至]|(?<![0-9-])[4-8][- ]?digits?|(?:we|been|just) (?:sent|texted|emailed)|" +
            "(?<![a-z])(?:card|token|valid (?:thru|until|through)|security (?:number|question|answer)|secret (?:question|answer)|authenticator)(?![a-z])",
        RegexOption.IGNORE_CASE,
    )

    /** [label] is everything known about a field: label, hint, text beside it, view id. */
    fun isPrivateField(label: String): Boolean {
        val text = fold(label)
        return SECRET_WORDS.containsMatchIn(text) || CARD_WORDS.containsMatchIn(text) || CODE_FIELD.containsMatchIn(text) ||
            PLAIN_CODE.containsMatchIn(HARMLESS_CODE.replace(text, ""))
    }

    fun speaksOfCodes(line: String) = fold(line).let {
        SECRET_WORDS.containsMatchIn(it) || PLAIN_CODE.containsMatchIn(EVERYDAY_CODE.replace(HARMLESS_CODE.replace(it, ""), ""))
    }

    private val LONG_NUMBER = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){11,18}[Xx]?(?![0-9])")
    /** Address and everything behind it, with or without https. The part before the @ can be a password. */
    private val LINK = Regex(
        "(?:(https?://)(?:[^\\s/?#@]{1,80}@)?([^\\s/?#@\\u4e00-\\u9fff]+)|((?<![A-Za-z0-9@.-])(?:[A-Za-z0-9-]{1,63}\\.){1,8}[A-Za-z]{2,12}))" +
            "([/?#](?:[^\\s\\u4e00-\\u9fff]|[\\u4e00-\\u9fff]+(?=[^\\s\\u4e00-\\u9fff]*[=&%]))*)?",
    )
    /** In a line about a code: 482913, 482 913, 4-8-2-9, a1b2c3, and whatever stands behind "password:". */
    private val DIGITS = Regex("[0-9](?:[ -]?[0-9]){2,}")
    private val CODE = Regex("[A-Za-z0-9]{4,}")
    private val PASSWORD = Regex("(?:密码|口令|password|passwd|pwd|passcode|passphrase)(?:\\s?(?:为|是|is(?![a-z]))?\\s?:|\\s?(?:为|是)|\\s(?:is\\s)?)\\s?([!-~]+)", RegexOption.IGNORE_CASE)
    private const val EDGE = "[\\s:.,!*()【】•·-]{0,8}"
    /** The line says "密码" and nothing else, so the next line is the password. */
    private val PASSWORD_LABEL = Regex("$EDGE(?:[\\u4e00-\\u9fff]{0,4}(?:密码|口令)|(?:wi-?fi )?(?:password|passcode|passphrase|pin))$EDGE", RegexOption.IGNORE_CASE)
    private val ONLY_DIGITS = Regex("$EDGE[0-9](?:[ -]?[0-9]){3,7}$EDGE")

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

    /** The lines as they may be shown to a model. [times] are the dates and hours in a line; they are no secret. */
    fun hide(lines: List<String>, times: (Int) -> List<IntRange> = { emptyList() }): List<String> {
        val flat = lines.map(::fold)
        val coded = flat.map(::speaksOfCodes)
        return lines.mapIndexed { i, line ->
            val out = line.toCharArray()
            fun cover(r: IntRange) { for (k in r) if (!out[k].isWhitespace()) out[k] = '•' }
            for (m in LONG_NUMBER.findAll(flat[i])) if (isCardNumber(m.value) || isIdNumber(m.value)) cover(m.range)
            // The code can stand in a line of its own, above or below the words that say what it is.
            val near = line.length <= 12 && (coded.getOrElse(i - 1) { false } || coded.getOrElse(i + 1) { false }) ||
                ONLY_DIGITS.matches(flat[i]) && (i - 3..i + 3).any { coded.getOrElse(it) { false } }
            if (coded[i] || near) {
                for (part in gaps(times(i), line.length)) {
                    val text = flat[i].substring(part)
                    for (m in DIGITS.findAll(text) + CODE.findAll(text).filter { it.value.any(Char::isDigit) }) cover(m.range.first + part.first..m.range.last + part.first)
                }
                for (m in PASSWORD.findAll(flat[i])) {
                    val word = m.range.last - m.groupValues[1].length + 1..m.range.last
                    if (times(i).none { it.first <= word.last && word.first <= it.last }) cover(word)
                }
            }
            if (i > 0 && PASSWORD_LABEL.matches(flat[i - 1]) && times(i).isEmpty() && line.length <= 40 && ' ' !in flat[i].trim() && !hasChinese(line)) cover(line.indices)
            // The model only needs to know where a link leads. What stands behind the host can be a login.
            LINK.replace(out.concatToString()) { m ->
                if (m.groupValues[4].isEmpty() && m.groupValues[1].isEmpty()) m.value
                else m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + if (m.groupValues[4].length > 1) "/…" else ""
            }
        }
    }

    /** What is left of a line without [taken]. */
    private fun gaps(taken: List<IntRange>, length: Int): List<IntRange> {
        var from = 0
        return buildList {
            for (r in taken.sortedBy { it.first }) { if (r.first > from) add(from until r.first); from = maxOf(from, r.last + 1) }
            if (from < length) add(from until length)
        }
    }
}
