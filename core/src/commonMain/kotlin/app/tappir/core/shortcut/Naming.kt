package app.tappir.core.shortcut

import app.tappir.core.contract.Lang

/** The first [n] characters, but never half an emoji. */
internal fun String.cut(n: Int): String = if (length > n && this[n - 1].isHighSurrogate()) take(n - 1) else take(n)

/** A short name and one emoji from the sentence alone. The name never contains what the owner filled in. */
internal object Naming {
    private const val HOLE = "\u0000"
    private val politeZh = Regex("^(?:请|麻烦你?|帮我|帮忙|给我|我想要?|我要|能不能|可以|劳驾|顺便|现在|明天|今天|今晚|后天|一下|,|，|\\s)+")
    private val politeEn = Regex("^(?:please|can you|could you|would you|i want to|i want you to|i'd like to|help me|hey|,|\\s)+", RegexOption.IGNORE_CASE)
    private val aroundZh = Regex("(?:给|跟|和|向|对|找|告诉|提醒|通知|在|到|为|把|说|写|内容是|内容写|回复)?[:：,，\\s「“\"]*$HOLE[」”\"]*(?:分钟|小时|秒|点钟?|个|元|块|%|度)?")
    private val aroundEn = Regex("(?:\\b(?:to|for|at|with|from|in|on|of|about|saying|that says|with the text|called|named)\\s+)?[:,\\s“\"]*$HOLE(?:['’]s\\b)?[”\"]*(?:\\s*(?:minutes?|hours?|seconds?|percent|%))?", RegexOption.IGNORE_CASE)
    private val looseEnd = Regex("(?:\\s+(?:that|and|to|for|with|at|on|in|of|by|from|the|a|an|saying|is|my))+$", RegexOption.IGNORE_CASE)
    private val toSomeone = setOf("text", "message", "call", "email", "mail", "tell", "ask", "remind", "write", "send")
    private val clause = Regex("[，。；！？,.;!?\\n]")

    fun name(template: String, lang: Lang): String {
        val say = Say(lang)
        val flat = pieces(template).joinToString("") { if (it is Piece.Plain) it.text else HOLE }
        val bare = if (lang == Lang.Zh) flat.replace(aroundZh, " ") else flat.replace(aroundEn, " ")
        val first = bare.split(clause).map { it.replace(if (lang == Lang.Zh) politeZh else politeEn, "").replace(Regex("\\s+"), " ").trim() }
            .firstOrNull { it.length >= 2 } ?: return say.fallbackName
        if (lang == Lang.Zh) return first.cut(12)
        val words = first.split(' ').fold("") { line, w -> if (line.isEmpty()) w else if (line.length + w.length < 26) "$line $w" else return@fold line }
        // "Text {who} that {what}" leaves "Text that". Nobody would find that again.
        val name = words.cut(26).replace(looseEnd, "")
        return (if (name.lowercase() in toSomeone) "$name someone" else name).replaceFirstChar { it.uppercase() }
    }

    private val icons = listOf(
        "⏱️" to "倒计时 计时 timer countdown",
        "⏰" to "闹钟 叫我 叫醒 起床 alarm wake",
        "🌙" to "睡前 睡觉 深色 夜间 dark night bedtime sleep",
        "💬" to "短信 消息 微信 聊天 报平安 回复 text message sms reply",
        "📞" to "电话 拨打 call phone dial",
        "✉️" to "邮件 邮箱 email mail",
        "📅" to "日历 日程 会议 预约 安排 calendar event meeting appointment",
        "🎵" to "音乐 播放 歌 music song play",
        "🧭" to "导航 地图 路线 navigate map directions",
        "🚕" to "打车 叫车 taxi ride",
        "🍜" to "外卖 点餐 吃 food lunch dinner",
        "🛒" to "购物 买 buy shopping order",
        "📷" to "拍照 拍一张 扫码 相机 photo camera scan",
        "🖼️" to "照片 相册 截图 pictures gallery screenshot",
        "🌤️" to "天气 下雨 weather rain",
        "🔋" to "省电 电量 电池 battery",
        "📶" to "网络 热点 wifi wi-fi wlan hotspot network",
        "🎧" to "蓝牙 耳机 bluetooth headphones",
        "🔕" to "静音 勿扰 mute silent disturb",
        "🔔" to "铃声 音量 声音 ring volume sound",
        "📝" to "备忘 笔记 记下 记一 note notes memo",
        "📦" to "快递 取件 包裹 parcel package delivery",
        "🧹" to "清理 空间 storage clean",
        "🔎" to "搜索 查 找 search find look",
        "⚙️" to "设置 打开 关闭 关掉 settings turn switch",
    ).map { (icon, words) -> icon to words.split(' ') }

    fun icon(template: String): String {
        val t = plainText(template)
        return icons.firstOrNull { (_, words) -> words.any { w -> if (w[0].code < 0x2E80) places(t, w).isNotEmpty() else w in t } }?.first ?: "⚡"
    }
}
