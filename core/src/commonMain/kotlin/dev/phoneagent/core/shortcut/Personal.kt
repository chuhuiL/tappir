package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.BlankKind

/**
 * Finds what belongs to a person rather than to the phone: names, messages, numbers, addresses in a sentence. It is used
 * for sharing, so it would rather take a word too many: that costs one more blank, a word too few gives somebody away.
 */
internal object Personal {
    /** [tail]: everything from [words] to the end of the sentence belongs to it, blanks included. */
    data class Find(val words: String, val kind: BlankKind, val what: What, val tail: Boolean = false)
    enum class What { Who, Message, Digits, Email, Link }

    // Chinese names stand behind a word such as 给 and in front of what is done with them.

    private const val STOP = "[^\\s，。,.!！?？:：;；、「」“”\"'\\u0000]"
    private const val LATIN = "[A-ZÀ-Þ][A-Za-zÀ-ž'’.-]*(?:\\s[A-ZÀ-Þ][A-Za-zÀ-ž'’.-]*){0,3}"
    private const val WHO = "\\s?($LATIN|$STOP{1,8}?(?:、$STOP{1,8}?){0,7})\\s?"
    private const val ME = "我|自己|一个|一些|几个|某|你|他|她|它|大家|所有|手机|电脑|电视|平板|客服|这|那|每|一下|上次|下次|平时|平常|往常|以前|之前|刚才|爸妈用|老人用"
    /** "我老板王强" is somebody, "我" is not. */
    private const val MINE = "我(?:的|们)?(?:老板|同事|朋友|同学|老师|老婆|老公|媳妇|对象|男友|女友|男朋友|女朋友|领导|经理|客户|室友|邻居|哥|姐|弟|妹|儿子|女儿|表|堂|叔|舅|姨|姑)."
    private const val WRITING = "短信|消息|微信|信息|邮件|语音|留言"
    private const val SURNAME = "(?:欧阳|上官|司马|诸葛|夏侯|东方|皇甫|尉迟|公孙|慕容|令狐|司徒|[王李张刘陈杨赵黄周吴徐孙胡朱高林何郭马罗梁宋郑谢韩唐冯于董萧程曹袁邓许傅沈曾彭吕苏卢蒋蔡贾丁魏薛叶阎余潘杜戴夏钟汪田任姜范方石姚谭廖邹熊金陆郝孔白崔康毛邱秦江史顾侯邵孟龙段雷钱汤尹黎易常武乔贺赖龚文施陶洪安倪严牛温芦季俞章鲁葛伍韦申尤毕聂焦向柳邢岳齐梅庄辛管祝左涂谷祁舒耿牟詹关费纪靳童欧甄裴席]|[小老阿])"
    private const val AROUND = "和|跟|与|给|约|陪|请|替|帮|向|对(?!方)|叫|问|见|接|送|把|找|看|到|去|记下|删除|搜|下|翻|通知|提醒|告诉|让|从|还有|的|是|买|拍|写|打|回"
    private const val AFTER = "\\s|[，。,.、；;：:？?！!”」\"\\u0000]|$|的|说|讲|吃|喝|开会|见|去|来|买|家|在|到|明天|今天|后天|今晚|昨天|早上|上午|下午|中午|晚上|周|星期|发|打|回|带|起床|生日|一起|要|有|不|别|是|给|和|跟|与|聚|拉黑|看|聊|约|碰|还|也|会|能|就|了|请|问|送|接|换|取|寄|转|让|几|那|这|从|过|出|住|做|写|结婚|电话|微信|手机|号码|视频"
    private val nameZh = listOf(
        Regex("(?:给|跟|和|向|对(?!方)|替|帮|约|找|问|通知|提醒|告诉|联系)$WHO(?=发|打(?!开)|说|回(?!来)|写|拨|视频|语音|留言|转|报)"),
        Regex("(?:告诉|通知|提醒|联系|呼叫|回复|拨打|打给|[发打转寄送写分][^\\s，。,.\\u0000]{0,6}?给)$WHO(?=[，,。:：「“\"\\s]|$|说|我|他|她|你|您|别|不|要|记得|快|可以|明天|今天|今晚|晚上)"),
        Regex("(?:和|跟|与|打开|看看|看|找|翻|搜|一下|删除|删掉|清空|清除|置顶|屏蔽)(?:和|跟|与)?$WHO(?=的(?:聊天|对话|电话|微信|短信|消息|号码|朋友圈|邮件|主页|头像|位置|生日|动态|名片|群))"),
        Regex("(?:给|替)$WHO(?=买|送|寄|带|订|点)"),
        Regex("@($STOP{1,20})"),
        // Anywhere else a name is known by its surname, or by 小, 老 and 阿 in front of it.
        Regex("(?:^|$AROUND|[，。,、；;\\s])($SURNAME(?![的了是在要有不])[\\u4E00-\\u9FFF]{1,2}?)(?=$AFTER)"),
    )
    /** Words that only look like a surname with a name. */
    private val noNames = ("高铁 高德 高速 高清 高考 高温 高级 高数 金融 金额 金山 金价 金币 白天 白色 白云 白噪音 方便 方法 方案 方式 方向 马上 马路 马桶 常用 常见 常州 安排 安静 安全 安装 安卓 " +
        "程序 程度 温度 温水 温州 黄金 黄河 黄山 黄色 黄油 江苏 江西 江边 石家庄 石头 石油 许多 任何 任务 毛巾 毛衣 雷达 雷雨 钱包 武汉 武术 徐州 苏州 郑州 杭州 余额 余下 段落 史记 康复 夏天 夏令营 " +
        "秦皇岛 汤圆 牛奶 牛肉 牛排 梅花 梅雨 关机 关于 关掉 关注 关灯 费用 费率 纪念 纪录 纪要 舒服 向上 向下 向左 向右 向前 左边 左侧 童话 童装 孔雀 易拉宝 龙虾 田地 文字 文章 文件 文本 文档 文具 周末 周边 周围 周报 " +
        "季度 季节 章节 管理 管家 祝福 祝贺 席位 谷歌 谷物 叶子 花 林区 严重 严格 于是 康熙 岳父 岳母 小时 小区 小说 小米 小吃 小程序 小红书 小店 小票 小费 小号 小组 小学 小猫 小狗 小孩 小朋友 老人 老师 老家 老板 老婆 老公 老妈 老爸 老地方 老样子 老规矩 阿里").split(' ').toSet()

    private val me = Regex("^(?:$ME)")
    private val mine = Regex("^$MINE")
    /** "{谁}, Bob" and "{谁} and Bob" */
    private val listAfterBlank = Regex("\\u0000(?:,|\\s(?:and|&))?\\s$")
    private val blankAlone = Regex("^\\u0000[」”\"]?(?:$|[^\\u0000A-Za-z0-9\\u4E00-\\u9FFF])")

    // English names are capitalised, or stand right behind "call" and its like.

    private val calls = "call text message msg email e-mail mail tell ask remind ping dial".split(' ').toSet()
    private val writings = "text message msg email mail note dm sms photo picture call".split(' ').toSet()
    private val names = calls + "to with from for and & ring phone facetime whatsapp dm sms notify invite meet let buy give send see visit thank congratulate pay skype skip mute block unblock add wish help".split(' ')
    private val notNames = ("me us it him her them everyone everybody someone somebody one some the a an my our your his their this that these those all new now please up back about if to when what who how where why " +
        "monday tuesday wednesday thursday friday saturday sunday saying says reading telling january february march april june july august september october november december i i'm i'll i'd i've").split(' ').toSet()
    private val notOwners = "it's that's what's who's where's here's there's let's he's she's how's one's today's tomorrow's tonight's yesterday's phone's".split(' ').toSet()
    private val titles = "dr mr mrs ms prof st".split(' ').toSet()

    // What is written to somebody begins behind these words and goes on to the end.

    private const val OPEN = "[:：，,]?\\s*[「“\"]?"
    private const val AND_THEN = "(?![，,]?\\s?(?:然后|再|并|接着|最后|之后|and then|then))"
    /** Told outright, so everything behind it is the message. */
    private val said = listOf(
        Regex("(?:告诉|通知|提醒|转告|叮嘱|回复)(?:一下|一声)?\\s?(?:\\u0000|他们?|她们?|对方|大家)(?:一下|一声)?$OPEN$AND_THEN(?!说|的|[，,]?\\s?内容)"),
        Regex("(?:给|跟|向|对)\\s?\\u0000\\s?(?:发|回|写|留)(?:了?一?[条个封])?(?:$WRITING)$OPEN$AND_THEN(?!说|写|内容|的)"),
        Regex("(?:发|回|写)[^\\u0000]{0,4}给\\s?\\u0000$OPEN$AND_THEN(?!说|写|看|内容|的)"),
        Regex("\\u0000\\s?的?(?:发|回|写|留|打)?(?:[去个过])?(?:一?[条个封])?(?:$WRITING|电话)?[，,]?\\s?(?:并|再|就)?(?:说|写道?|讲|留言|内容(?:是|为)|:|：)$OPEN"),
        Regex("\\u0000[^\\u0000]*?\\b(?:saying|that says|says|say|with the (?:text|message|words)|reading)\\b[:,]?\\s*[“\"]?", RegexOption.IGNORE_CASE),
        Regex("\\b(?:reply|answer|respond)\\b[^\\u0000]*\\u0000[^\\u0000]*?\\bwith\\s+[“\"]?", RegexOption.IGNORE_CASE),
        Regex("\\u0000\\s*:\\s*[“\"]?"),
    )
    private const val NOT_YET = "(?!(?:saying|says|say|that says|with the|a|an)\\b)"
    /** Told in passing. "Text Anna the last photo" has no message in it, so words of the phone may stay. */
    private val passing = listOf(
        Regex("(?:请|叫|让)\\s?\\u0000$OPEN(?=.*(?:$WRITING|告诉|发给))"),
        Regex("\\b(?:tell|text|message|msg|email|e-mail|mail|remind|notify|ping|dm|whatsapp|sms|ask|let|reply to|write to|write)\\s+(?:\\u0000|him|her|them)(?:\\s+know)?(?:\\s+that)?[:,]?\\s+[“\"]?$AND_THEN$NOT_YET", RegexOption.IGNORE_CASE),
    )
    private val messageZh = Regex("(?:回复说|回复道|内容(?:是|为)|写着|说|写|留言|回复)[:：，,]?\\s*[「“\"]?([^」”\"\\u0000]{2,})[」”\"]?$")
    private val messageContext = Regex("短信|消息|微信|信息|邮件|留言|回复|告诉|发给|朋友圈|微博|评论")
    private val messageEn = Regex("(?:\\b|(?=\\u0000))(?:saying|that says|say|with the text|write)[:,]?\\s+[“\"]?([^”\"\\u0000]{2,})[”\"]?$", RegexOption.IGNORE_CASE)
    private val messageContextEn = Regex("\\b(?:text|message|msg|email|mail|tell|reply|post|comment)\\b", RegexOption.IGNORE_CASE)

    private val secret = Regex("(?:密码|口令|验证码|取件码|\\b(?:pin|password|passcode|code))[^0-9A-Za-z\\u0000]{0,3}(?:是|为|is )?\\s?([0-9A-Za-z-]*[0-9][0-9A-Za-z-]*)", RegexOption.IGNORE_CASE)
    private val quoted = Regex("[「“\"《]([^」”\"》\\u0000]{1,200})[」”\"》]")
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")
    private val link = Regex("(?:https?://|www\\.)[^\\s，。「」“”\"\\u0000]+", RegexOption.IGNORE_CASE)
    private val digits = Regex("\\+?[0-9０-９](?:[\\s()./·–-]{0,2}[0-9０-９]){4,}")

    /** In the order they should become blanks: the surest first. [sentence] is a template; blanks are left alone. */
    fun find(sentence: String): Find? {
        val s = pieces(sentence).joinToString("") { if (it is Piece.Plain) it.text else "\u0000" }
        message(s)?.let { return it }
        email.find(s)?.let { return Find(it.value, BlankKind.Text, What.Email) }
        link.find(s)?.let { return Find(it.value, BlankKind.Text, What.Link) }
        digits.find(s)?.let { return Find(it.value.trim(), BlankKind.Number, What.Digits) }
        secret.find(s)?.let { return Find(it.groupValues[1], BlankKind.Text, What.Digits) }
        quoted.findAll(s).map { it.groupValues[1] }.firstOrNull { !UiWords.only(it) }?.let { return Find(it, BlankKind.Text, What.Message) }
        names(s).firstOrNull()?.let { return Find(it, BlankKind.Person, What.Who) }
        val rest = (if (messageContext.containsMatchIn(s)) messageZh.find(s) else null) ?: if (messageContextEn.containsMatchIn(s)) messageEn.find(s) else null
        return rest?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it !in setOf("什么", "啥", "什么意思") && !UiWords.only(it) }?.let { Find(it, BlankKind.Text, What.Message) }
    }

    /** The message to a person who is a blank already, up to the end of the sentence. */
    private fun message(s: String): Find? {
        fun rest(r: Regex) = r.find(s)?.let { s.substring(it.range.last + 1) }?.takeIf { t ->
            // A blank alone is the message already, whatever else is to be done after it.
            t.any { it.isLetterOrDigit() } && !blankAlone.containsMatchIn(t)
        }
        val words = said.firstNotNullOfOrNull(::rest) ?: passing.firstNotNullOfOrNull(::rest)?.takeIf { !UiWords.only(it) } ?: return null
        return Find(words, BlankKind.Text, What.Message, tail = true)
    }

    fun isName(sentence: String, words: String): Boolean = names(sentence).any { it.equals(words, ignoreCase = true) }

    fun hasLongNumber(text: String): Boolean = digits.containsMatchIn(text)
    fun hasLink(text: String): Boolean = link.containsMatchIn(text) || email.containsMatchIn(text)

    private fun names(s: String): Sequence<String> =
        nameZh.asSequence().flatMap { it.findAll(s) }.map { it.groupValues[1].trim() }
            .filter { (!me.containsMatchIn(it) || mine.containsMatchIn(it)) && !isNoName(it, s) && !UiWords.only(it) } + englishNames(s)

    /** 高铁票, 周三, and 石家 where the sentence says 石家庄. */
    private fun isNoName(words: String, s: String) = words.take(2) in noNames || words in noNames || (words[0] == '周' && words.length > 1 && words[1] in "一二三四五六日天末") ||
        noNames.any { it.length > words.length && it.startsWith(words) && it in s }

    private class Word(val text: String, val at: Int) { val end get() = at + text.length; val plain = text.trimEnd('.').lowercase() }

    private fun englishNames(s: String): List<String> {
        val words = mutableListOf<Word>()
        var i = 0
        fun inside(c: Char) = c.isLetterOrDigit() || c in "'’-" || c == '&'
        while (i < s.length) {
            if (!inside(s[i])) { i++; continue }
            val from = i
            while (i < s.length && inside(s[i])) i++
            // "Dr. Smith" and "J. Smith" go on after the dot.
            if (i < s.length && s[i] == '.' && (s.substring(from, i).lowercase() in titles || i - from == 1 && s[from].isUpperCase())) i++
            words += Word(s.substring(from, i), from)
        }
        fun joined(n: Int) = n + 1 < words.size && s.substring(words[n].end, words[n + 1].at).isBlank()
        fun owned(w: String) = w.lowercase().let { it.endsWith("'s") || it.endsWith("’s") } && w.lowercase().replace('’', '\'') !in notOwners
        /** Capitalised, or in a script without capitals. */
        fun looksLikeOne(w: Word) = (w.text[0].isUpperCase() || w.text[0].isLetter() && !w.text[0].isLowerCase()) && w.plain !in notNames && w.plain.replace('’', '\'') !in notNames && !UiWords.only(w.text)
        fun nameFrom(first: Int): String {
            var last = first
            while (!owned(words[last].text) && last - first < 3 && joined(last) && looksLikeOne(words[last + 1])) last++
            return s.substring(words[first].at, words[last].end).let { if (owned(words[last].text)) it.dropLast(2) else it }
        }
        val out = mutableListOf<String>()
        var afterName = false
        for (n in words.indices) {
            val w = words[n]
            val before = words.getOrNull(n - 1)?.takeIf { joined(n - 1) }
            val behindBlank = w.text[0].isUpperCase() && listAfterBlank.containsMatchIn(s.substring(maxOf(0, w.at - 8), w.at))
            if (looksLikeOne(w) && (before != null && before.plain in names || behindBlank || afterName || owned(w.text))) {
                out += nameFrom(n); afterName = true; continue
            }
            if (w.plain != "and" && w.text != "&") afterName = false
            // "send anna a text"
            val getsOne = joined(n) && joined(n + 1) && words[n + 1].plain in setOf("a", "an") && words[n + 2].plain in writings
            if (before == null || !(before.plain in calls || getsOne && before.plain in names) || w.text[0] !in 'a'..'z') continue
            // "call mom", "email my boss John"
            if (w.plain == "my" && joined(n) && !UiWords.only(words[n + 1].text)) {
                out += s.substring(w.at, words[n + 1].at) + nameFrom(n + 1)
            } else if (w.plain !in notNames && !UiWords.only(w.text)) out += nameFrom(n)
        }
        return out.filter { it.isNotBlank() }
    }
}
