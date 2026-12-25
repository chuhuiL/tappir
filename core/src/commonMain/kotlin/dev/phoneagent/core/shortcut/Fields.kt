package dev.phoneagent.core.shortcut

/** What a field is for, read from its label, its id and the title next to it. */
internal object Fields {
    private val search = Regex("搜索|搜一搜|查找|search|\\bfind\\b", RegexOption.IGNORE_CASE)
    private val recipient = Regex("收件人|收信人|抄送|联系人|姓名|recipient|contact|^to\\b|\\bto:", RegexOption.IGNORE_CASE)
    private val body = Regex("内容|正文|消息|短信|body|text|message", RegexOption.IGNORE_CASE)
    private val label = Regex("标签|备注|label|note", RegexOption.IGNORE_CASE)
    private val repeat = Regex("^days$|重复|repeat", RegexOption.IGNORE_CASE)
    private val secret = Regex("密码|口令|password|passcode|\\bpin\\b", RegexOption.IGNORE_CASE)

    fun isSearch(field: String) = search.containsMatchIn(field)
    fun isRecipient(field: String) = recipient.containsMatchIn(field.trim())
    /** A text written for this occasion, not one that finds or names something. */
    fun isMessage(field: String) = !isSearch(field) && !isRecipient(field)
    fun isBody(key: String) = body.containsMatchIn(key)
    fun isLabel(key: String) = label.containsMatchIn(key)
    fun isRepeat(key: String) = repeat.containsMatchIn(key)
    fun isSecret(field: String) = secret.containsMatchIn(field)
}
