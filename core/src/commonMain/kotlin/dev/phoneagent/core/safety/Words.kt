// Adapted from Mika, core/src/main/kotlin/com/wangzan101/mika/core/safety/gate/IrreversibleDetector.kt and core/screen/words/UiWords.kt, revision 35e2c485a9, Apache-2.0. Changed: rewritten for our classes, Chinese and English only, more words.
package dev.phoneagent.core.safety

private const val TRADITIONAL =
    "發发傳传刪删購购買买訂订單单轉转賬账帳账結结儲储繳缴費费贈赠錢钱續续開开關关閉闭確确認认繼继網网錄录驗验證证碼码簡简訊讯許许權权裝装載载獲获銷销號号恢恢復复設设" +
        "鎖锁圖图臉脸紋纹機机應应總总計计實实報报預预約约撥拨話话視视頻频語语聯联寫写評评論论覆复離离條条項项個个張张無无徹彻過过廣广後后絕绝議议協协隱隐說说點点這这" +
        "將将會会員员請请輸输戶户體体讓让還还來来對对嗎吗麼么為为現现時时間间內内數数據据導导選选變变啟启動动閱阅貼贴佈布級级從从隻只幣币額额務务釋释畫画滑滑見见與与處处蹤踪組组團团紅红領领註注冊册態态優优換换貨货匯汇貸贷連连檢检舉举聽听"

private val simplified = TRADITIONAL.chunked(2).associate { it[0] to it[1] }

/** Signs without a shape. Between two letters they hide a word from us and from nobody else. */
private val SHAPELESS = setOf('\u00AD', '\u180E', '\uFEFF', '\uFFFC') + ('\u200B'..'\u200F') + ('\u202A'..'\u202E') + ('\u2060'..'\u206F')

/** Lower case, half width, simplified characters, single spaces. */
internal fun plain(text: String): String = buildString(text.length) {
    for (c in text) {
        val half = if (c in '\uFF01'..'\uFF5E') c - 0xFEE0 else c
        val x = (simplified[half] ?: half).lowercaseChar()
        when {
            x == '\u2019' -> append('\'')
            x in SHAPELESS -> {}
            x.isWhitespace() || x == '\u00A0' -> if (isNotEmpty() && last() != ' ') append(' ')
            else -> append(x)
        }
    }
}.trim()

/** With limits, because a page full of digits would otherwise keep us busy for minutes. */
internal val AMOUNT = Regex("(?:[¥￥$€£₩₹]|rmb|hk[$]|us[$]|nt[$])\\s?\\d[\\d,]{0,14}(?:\\.\\d{1,8})?|\\d[\\d,]{0,14}(?:\\.\\d{1,8})?\\s?(?:元|[¥￥€£₩₹]|usd\\b|cny\\b)")

private fun Char.isHan() = this in '\u4E00'..'\u9FFF'

/** What an element says, made comparable. */
internal class Label(raw: String) {
    val text = plain(raw)
    val amount = AMOUNT.containsMatchIn(text)

    /** Without amounts, counts and punctuation around it: "¥25 立即支付" is 立即支付, "发送(1)" is 发送. Chinese has no spaces. */
    val core: String = plain(AMOUNT.replace(text, " ")).let { t -> if (t.any { it.isHan() }) t.filterNot { it.isWhitespace() } else t }
        .trimStart { !it.isLetterOrDigit() && it != '+' }.trimEnd { !it.isLetter() }

    /** Without 立即, 确认 and the like in front. */
    val bare: String = core.replace(LEAD, "")

    /** An icon without a name, or one that only shows a sign such as ➤ or says what it looks like. */
    val blank = text.none { it.isLetterOrDigit() } || NAMELESS.matches(text)

    private companion object {
        val LEAD = Regex("^(?:(?:立即|立刻|马上|现在|确认|确定|直接|一键|继续|仍要|仍然|点击|我要|同意并|去|重新|再次|狠心|是的?[,，]?|(?:使用|用)?(?:sim卡?|卡)[12一二]|同意[^并]{0,8}并){1,4}|(?:yes, |confirm and |confirm & |confirm |agree and |agree & |continue to |the ))")
        val NAMELESS = Regex("^(?:(?:未加标签|无标签|未命名)的?(?:按钮|图标)?|按钮|图标|纸飞机|(?:向上)?箭头|(?:unlabell?ed|unnamed)(?:,? (?:button|icon|image))?|button|icon|image ?(?:view|button)|(?:arrow[ ._]?(?:up|right|forward)|paper ?plane)(?:[ ._]\\w{1,8}){0,2}|up arrow)$")
    }
}

/** After an action word these make it a state or a way in: 付款成功, 购买记录, Payment history. */
private val STATE_AFTER = listOf(
    "成功", "失败", "完成", "记录", "明细", "方式", "列表", "中心", "入口", "码", "设置", "管理", "详情", "说明", "凭证", "助手", "结果", "状态", "协议",
    "规则", "帮助", "转移", "等待", "限制", "音量", "铃声", "了", "问题", "提醒", "通知", "安全", "限额", "账单", "密码", "教程", "指南", "须知", "线", "键", "优惠", "时间", "日期", "渠道", "工具", "专区", "服务",
)
private val STATE_BEFORE = setOf('待', '已', '未', '可', '被', '不', '免')
private val STATE_AFTER_EN = Regex(
    "^\\W*(?:history|settings?|options?|methods?|log|logs|list|later|attention|center|centre|guide|terms|polic(?:y|ies)|info|information|details?|status|reminders?" +
        "|successful|succeeded|complete|completed|received|failed|forwarding|waiting|barring|blocking|recording|recordings|screen|protection|feedback|again|date|time|volume|limit|rules?|cards?)\\b",
)

/** Names that contain an action word without being one. */
private val BRANDS = Regex("支付宝|微信支付|云闪付|收付款|付款码|收款码|支付卡|apple pay|google pay|samsung pay|gpay|花呗|支持[^,，。 ]{0,8}?(?:付款|支付)|货到付款|先用后付|最近删除|清[除理空]缓存")

/** Harmless labels that begin like an action. */
private val NOT_ACTIONS = Regex(
    "^(?:发布会.*|发表情.*|(?:发送|删除|提交|安装|支付|付款|呼叫)中|清[除理空](?:缓存|查询|搜索|搜索框|输入|格式|文字|筛选|通知).*" +
        "|clear (?:cache|query|search|text|filters?|formatting|selection|input|notifications?).*|remove (?:background|filters?|formatting|highlight|link|download).*|send feedback|发送反馈)$",
)

// What can follow delete, send or call in a menu. "Delete chat" is a command, "Post Malone" and "Call Me Maybe" are songs.
private val OBJECTS = Regex(
    "^(?:\\d.*|(?:now|to|from|for|with|this|these|selected|all|messages?|chats?|conversations?|sms|mms|text|e-?mail|mail|photos?|pictures?|images?|videos?|files?|items?|alarms?|events?|contacts?" +
        "|posts?|comments?|notes?|reply|copy|invit(?:e|ation)|request|location|link|report|list|group|member|people|person|device|account|number|mobile|home|work|phone|back|data|playlist|song|book|order" +
        "|payment|money|page|tab|bookmark|reminder|task|folder|album|review|story|voice|audio|gif|sticker|app|call|friend)\\b.*)$",
)

/** [word] stands in [text] as an action, not as a state. */
internal fun acts(text: String, word: String): Boolean {
    var i = text.indexOf(word)
    while (i >= 0) {
        val rest = text.substring(i + word.length)
        val fine = if (word[0].isHan()) {
            (i == 0 || text[i - 1] !in STATE_BEFORE) && rest.dropWhile { !it.isLetterOrDigit() }.let { r -> STATE_AFTER.none(r::startsWith) }
        } else {
            (i == 0 || !text[i - 1].isLetter()) && rest.firstOrNull()?.isLetter() != true && !STATE_AFTER_EN.containsMatchIn(rest)
        }
        if (fine) return true
        i = text.indexOf(word, i + 1)
    }
    return false
}

/**
 * Button labels of one deed. [whole]: the label is this and nothing else, apart from 立即 or 确认 in front and a count
 * or an amount around it. [start]: the label begins with it and goes on for a few characters: 发送给朋友, Delete chat.
 */
internal class Words(val deed: Deed, whole: String = "", start: String = "") {
    private val whole = whole.split('|').filter { it.isNotEmpty() }.toSet()
    private val start = start.split('|').filter { it.isNotEmpty() }

    /**
     * [content]: the label may just as well be the title of a song or a video, so an English word needs its object
     * and a Chinese one must not go on for long. */
    fun fits(label: Label, content: Boolean = false): Boolean =
        !NOT_ACTIONS.matches(label.core) && (label.core in whole || label.bare in whole || start.any { starts(label.core, it, content) || starts(label.bare, it, content) })

    /** For titles, which wrap the word in others: 选择屏幕锁定方式. */
    fun names(title: Label) = fits(title) || start.any { it in title.core }

    private fun starts(text: String, word: String, content: Boolean): Boolean {
        if (!text.startsWith(word) || !acts(text, word)) return false
        val rest = text.drop(word.length).trimStart()
        if (word[0].isHan()) return rest.count { it.isLetter() } <= if (content) 4 else 12
        return text.length <= 40 && (!content || ' ' in word || rest.isEmpty() || OBJECTS.matches(rest))
    }
}

/** Meaning that doesn't depend on the page. */
internal val FIXED_WORDS = listOf(
    Words(
        Deed.Pay,
        whole = "支付|付款|转账|汇款|购买|下单|买单|充值|储值|提现|转出|打赏|缴费|捐赠|捐款|续费|自动续费|开通会员|抢购|拼单|订购|投注|付定金|红包|收银台" +
            "|付尾款|送礼物|赠送礼物|代付|找人代付|呼叫快车|呼叫专车|呼叫出租车|呼叫优享|呼叫拼车|呼叫车辆|确认呼叫|确认叫车|确认打车|确认用车|立即叫车|立即打车|立即约车|立即用车|一键叫车" +
            "|pay|buy|purchase|transfer|top up|donate|upgrade now|subscribe & pay|order now|request ride|confirm ride|confirm pickup|request to book|cash out|withdraw|gpay|try it free|try for free|try free",
        start = "提交订单|确认订单|立即购买|立即下单|确认购买|确认下单|塞钱进红包|发红包|发起拼单|开通并|免密|小额免密|滑动支付|付费观看|付费解锁|参与拼团|去拼团|秒杀|申请贷款|投保" +
            "|pay now|pay with|pay by|pay for|pay bill|buy now|buy with|buy for|buy ticket|place order|place your order|complete order|complete purchase|submit order|make payment|send money|send payment" +
            "|transfer money|transfer now|transfer funds|add money|add funds|send a tip|start free trial|start trial|start your free trial|slide to pay|swipe to pay|swipe to buy|request uber|request lyft" +
            "|purchase|pay in full|double-click to pay|checkout and pay|check out and pay|continue to payment|proceed to payment|go to payment|authorize payment|authorise payment|confirm payment|confirm purchase|confirm order|confirm booking|confirm reservation|complete booking" +
            "|place bid|place a bid|bid now|confirm bid|place bet|go premium|get premium|try premium|start subscription|start membership|renew subscription|renew membership|renew plan",
    ),
    Words(Deed.SignIn, whole = "登录|登陆|登入|登录/注册|注册/登录|注册|注册账号|创建账号|微信登录|qq登录|支付宝登录|手机号登录|本机号码登录|本机号码一键登录|密码登录|log in|login|sign in|signin|log on|sign up|register|create account|sign in / sign up",
        start = "使用微信登录|使用apple登录|通过apple登录|sign in with|log in with|continue with google|continue with apple|continue with facebook|continue as"),
    Words(Deed.Password, start = "修改密码|更改密码|重置密码|设置密码|修改支付密码|change password|reset password|set password|create password"),
    Words(Deed.Code, start = "获取验证码|发送验证码|重新获取|重新发送验证码|获取短信验证码|获取动态码|get code|send code|resend code|send verification code|get verification code|text me a code"),
    Words(Deed.Captcha, whole = "我不是机器人|点击验证|点击按钮进行验证|i'm not a robot|i am not a robot|verify you are human", start = "按住滑块|拖动滑块|向右滑动"),
    Words(Deed.Install, whole = "安装|安装应用|信任|升级|更新并安装|install|install anyway|install now|install app|trust|update now", start = "立即更新|立即升级|安装未知|安装此|下载并安装|下载安装|update and install|download and install|install this"),
    Words(
        Deed.Permission,
        whole = "允许|始终允许|总是允许|使用时允许|仅在使用中允许|仅使用期间允许|使用app时允许|使用app期间|使用应用时允许|本次运行允许|仅限这一次|仅本次允许|允许一次|允许本次使用|授权|授权登录|同意授权|授予权限" +
            "|allow|always allow|allow once|allow all the time|allow while using app|allow while using the app|while using the app|only this time|allow access|grant|grant access|grant permission|authorize|allow full access|allow from this source",
        start = "允许来自此来源|允许访问|授权并|allow access|allow full access",
    ),
    Words(Deed.Erase, start = "抹掉所有内容|抹掉iphone|抹掉此|抹掉这台|恢复出厂设置|清除所有数据|重置手机|erase all content|erase all data|erase iphone|erase this iphone|erase everything|factory reset|factory data reset|reset phone"),
    Words(Deed.CloseAccount, whole = "注销|申请注销", start = "账号注销|账户注销|注销账号|注销账户|永久注销|删除账号|删除账户|注销微信账号|delete account|delete my account|close account|close my account|deactivate account|deactivate my account|deactivate your account|delete your account|permanently delete account|permanently delete my account|permanently delete your account"),

    Words(Deed.ShareLocation, start = "共享位置|共享实时位置|发送位置|发送我的位置|分享位置|位置共享|share location|share my location|share live location|send location|send my location|send your current location|send current location"),
    Words(Deed.SendToMany, start = "群发|发送给所有人|发送给全部|broadcast|send to all"),
    Words(Deed.DeleteForGood, start = "清空|彻底删除|永久删除|全部删除|删除全部|删除所有|清除数据|清除全部数据|清除存储|清除全部|格式化|还原网络设置|还原所有设置|重置所有设置|重置网络设置" +
        "|delete all|delete forever|delete permanently|permanently delete|erase|empty trash|empty bin|clear all|clear data|clear storage|clear history|clear browsing data|clear chat|clear conversation|clear messages|clear call log|remove all|reset settings|format sd card|format storage|reset all settings|reset network settings"),
    Words(Deed.Uninstall, start = "卸载|解除安装|删除应用|删除app|uninstall|delete app|remove app"),
    Words(Deed.Agree, whole = "同意|我同意|同意并|同意并继续|同意并加入|同意并使用|同意协议|阅读并同意|agree|i agree|agree and continue|agree & continue|accept & continue|accept and continue|accept terms|i accept",
        start = "我已阅读并同意|已阅读并同意|阅读并同意|同意《|同意用户协议|同意服务条款|同意隐私|i have read and agree|i agree to"),
    Words(Deed.CancelBooking, start = "取消订单|取消预订|取消预约|取消订阅|取消行程|取消续费|取消会员|确认取消|退订|退票|cancel order|cancel booking|cancel reservation|cancel subscription|cancel membership|cancel trip|cancel ride|cancel appointment|cancel plan|confirm cancellation|finish cancellation|complete cancellation|unsubscribe"),
    Words(Deed.ConfirmReceipt, start = "确认收货|confirm delivery|confirm receipt"),

    Words(Deed.SendMessage, whole = "发出|寄出", start = "发送|传送|定时发送|安排发送|send|schedule send|schedule message"),
    Words(Deed.Forward, start = "转发|转传|forward|repost|retweet"),
    Words(Deed.Post, start = "发布|发表|张贴|发弹幕|发送弹幕|post|publish|go live|tweet"),
    Words(
        Deed.Submit,
        whole = "交卷|沟通|立即沟通|打招呼|打个招呼|投递|投简历|投递简历|应聘|立即申请|申请职位|申请退款|退款|submit|turn in|say hi|say hello|apply now|easy apply|quick apply|hand in|request refund",
        start = "送出|提交|submit application|submit form|submit review|submit request|submit feedback|send application|apply for this job|apply to this job",
    ),
    Words(Deed.Call, whole = "拨号|打电话|语音通话|视频通话|视讯通话|音视频通话|语音聊天|视频聊天|免费通话|dial|voice call|video call|audio call|start call|facetime|sos",
        start = "拨打|呼叫|紧急呼叫|回拨|重拨|回电|接听|接受通话|接受视频|发起通话|发起语音|发起视频|开始通话|开始语音|开始视频通话|call|emergency call|emergency sos|dial|redial|answer call|accept call|start video call|start voice call|start audio call|voice call|video call|audio call|hd voice call"),
    Words(Deed.Follow, whole = "关注|加关注|+关注|回关|取消关注|取关|不再关注|追踪|取消追踪|follow|follow back|unfollow"),
    Words(Deed.Join, whole = "加入|加入群聊|加入群组|申请加入|加入会议|加好友|加入好友|加为好友|添加好友|通过验证|添加到通讯录|join|join group|join now|join meeting|join chat|add friend|send friend request"),
    Words(Deed.Leave, whole = "结束会议|end meeting|end meeting for all|退出群聊|退群|退出群|离开群组|离开群聊|离开聊天室|离开频道|离开社区|解散群聊|解散群|退出群组|退出小组|退出圈子|退出频道|退出社区|退出团队|退出家庭|拉黑|加入黑名单|屏蔽此人|封锁|block|leave group|leave chat|leave channel|leave community|leave server|leave team|leave family|exit group|unfriend", start = "report spam|block contact|block number|block caller|report and block|block and report"),
    Words(Deed.Delete, whole = "撤回|收回|收回消息|收回讯息|删掉|扔掉",
        start = "删除|移除|清除|从列表中移除|从列表移除|move to trash|move to bin|move to recently deleted|delete|remove|unsend"),
)

/** Real only when something was typed and not yet sent: otherwise 评论 and Reply just open the box to write in. */
internal val DRAFT_WORDS = listOf(
    Words(Deed.Post, whole = "评论|回复|留言|发评论|写评论|comment|reply|reply all"),
)

/** Money when the page shows a price or when 立即 or 确认 stands in front. 还款 or Sell alone is often the name of a page. */
internal val MONEY_WORDS = Words(Deed.Pay, whole = "还款|借款|买入|卖出|出价|抢|购票|买票|抢票|续订|兑换|付费|order|rent|sell|bid|invest|tip|trade|repay|renew", start = "renew now|rent for|book for|reserve for|unlock for")

/** With an amount behind it: Send $20, Book for $120. */
internal val AMOUNT_VERBS = Regex("^(?:send|add|tip|bid|order|gift|rent|book|reserve|unlock|donate|renew|发送|赠送|打赏|解锁|续费)(?: for)?$")

/** Money when the page shows what it costs, otherwise something other people get to see. */
internal val PRICE_WORDS = Words(Deed.Pay, whole = "办理|寄件|开通|订阅|预约|报名|预订|订座|领取并支付|subscribe|book|book now|reserve|register for event|get tickets|upgrade", start = "立即开通|开通|subscribe|upgrade to")

/** Only inside an app store. */
internal val STORE_WORDS = Words(Deed.Install, whole = "获取|下载|更新|全部更新|重新安装|get|update|update all|download", start = "下载|安装")

/** Only in apps that are about people. Elsewhere Connect joins a wireless network. */
internal val SOCIAL_WORDS = Words(Deed.Join, whole = "connect|invite|邀请")
internal val SOCIAL_DRAFT_WORDS = Words(Deed.Post, whole = "分享|发微博|发帖|发文|发动态|share|share now")

/** The last page before something is shown to everybody. There 分享 doesn't just open a menu. */
internal val NEW_POST = Regex("^(?:新帖子|新建帖子|发布|发帖|新快拍|new post|new reel|new story|create post)$")

/** "Move 3 items to trash", 移动到回收站. */
internal val TO_TRASH = Regex("^move .{1,24} to (?:the )?(?:trash|bin)$|^(?:移|放).{0,8}(?:回收站|废纸篓|最近删除)$")

/** Only on an icon. As a row, Trash is the name of a folder. */
internal val ICON_WORDS = Words(Deed.Delete, whole = "trash|bin|垃圾桶|废纸篓")

/** Only where people are called: on other pages Video and Answer are something else. */
internal val PHONE_WORDS = Words(Deed.Call, whole = "视频|video|audio|answer|accept|接受")

internal val CLOSE_ACCOUNT = FIXED_WORDS.first { it.deed == Deed.CloseAccount }
private val ERASE = FIXED_WORDS.first { it.deed == Deed.Erase }

/** Only in the phone's settings. */
internal val SETTINGS_WORDS = listOf(
    ERASE,
    Words(
        Deed.Lock,
        whole = "指纹|人脸|面部|面容|指纹解锁|人脸解锁|锁屏|生物识别|更改密码|关闭密码|fingerprint|face unlock|screen lock|change pin|passcode",
        start = "锁屏密码|锁屏与|锁定方式|屏幕锁定|锁屏方式|面容id与|触控id与|密码与|密码和|指纹与|指纹、|指纹和|生物识别|人脸与|更改密码|关闭密码|停用密码|打开密码|屏幕使用时间密码" +
            "|face id &|face id and|touch id &|touch id and|turn passcode|change passcode|fingerprint unlock|face & fingerprint|biometric|choose screen lock|choose a screen lock|set screen lock|remove screen lock|turn off screen lock",
    ),
    Words(
        Deed.Guard,
        whole = "开发者选项|开发人员选项|开发者模式|usb调试|无线调试|oem解锁|设备管理器|设备管理应用|vpn与设备管理|查找我的iphone|查找我的手机|查找设备|查找手机|安装未知应用|未知来源|查找" +
            "|developer options|developer mode|usb debugging|wireless debugging|oem unlocking|device admin apps|vpn & device management|find my device|find my iphone|find my phone|find my|install unknown apps",
        start = "关闭查找|关闭“查找|usb调试|apple账户|apple id|turn off find my|usb debugging|apple account",
    ),
)

/** Means leaving, putting off or saying no. Never a question, whatever else the page says. */
private val LEAVING = Regex(
    "^(?:取消|关闭|跳过|略过|返回|后退|暂不|以后|以后再说|下次|下次再说|稍后|稍后再说|稍后提醒|先不|算了|不|不了|否|不用|不用了|不需要|不是|知道了|我知道了|放弃|拒绝|忽略|收起|退出" +
        "|关闭广告|跳过广告|关闭弹窗|向上导航|转到上一层级|放弃编辑|放弃修改|放弃更改" +
        "|(?:取消|暂不|先不|放弃|稍后)(?:支付|付款|转账|购买|登录|安装|更新|升级|发送|删除|开通|授权|充值|开启|提交|发布|使用|处理)" +
        "|不(?:允许|同意|安装|删除|登录|支付|发送|保存|保留|更新|升级|接受|开启|再提醒|再提示|感兴趣)" +
        "|cancel|close|skip|back|go back|navigate up|dismiss|not now|later|maybe later|remind me later|no|no thanks|no, thanks|never|decline|deny|discard|don't .{1,24}|do not .{1,24}|got it" +
        "|close ad|skip ad|skip ads|close sheet|collapse|exit|(?:cancel|close) (?:payment|transfer|upload|sending|dialog|window|search|menu))$",
)

/** 确定, OK, Next: what they do is said by the rest of the dialog. */
private val NEUTRAL = Regex("^(?:确定|确认|好|好的|是|是的|行|继续|仍要继续|下一步|完成|没问题|ok|okay|yes|done|confirm|continue|next|proceed|go|sure|yes, .{1,20}|continue anyway)$")

private val SIGN_OUT = Regex("^(?:退出登录|退出账号|退出当前账号|安全退出|切换账号|登出|log out|logout|sign out|signout|switch account)$")

internal fun leaves(label: Label) = LEAVING.matches(label.core) || SIGN_OUT.matches(label.bare) || label.text in setOf("x", "×", "✕", "✖", "╳")

internal fun neutral(label: Label) = NEUTRAL.matches(label.core)

/** Only on to the next page. */
internal fun goesOn(label: Label) = label.core in setOf("下一步", "继续", "next", "continue", "proceed")

/** Closes a receipt. 确认 is not among them: a forged "支付成功" must not open it. */
internal fun finishes(label: Label) = label.core in setOf("完成", "好", "好的", "done", "ok", "okay")

/** 确认 with something behind it that no list knows: Confirm UberX. */
internal fun confirmsSomething(label: Label) = CONFIRMS.matches(label.core)
private val CONFIRMS = Regex("^(?:确认|确定)(?!.{0,4}(?:选|座|地址|规格|时间|日期|地点|上车|修改|号码)).+|^confirm (?!(?:seats?|address|time|date|location|selection|details)\\b).+")

private val PAY_VERBS = listOf("支付", "付款", "转账", "购买", "下单")

/** "1-tap buy", but not "Ways to pay". */
private val ENDS_IN_PAYING = Regex("^(?!(?:how|ways|where|when) to ).*\\b(?:pay|buy|purchase)$")

/** For rows of a list, where the word may also be part of a message: only at the end. */
internal fun endsWithPaying(label: Label) = paysInside(label) && PAY_VERBS.any(label.core::endsWith)

/** Pay words may stand anywhere in a short button: 使用支付宝支付, 极速付款, 同意协议并支付. */
internal fun paysInside(label: Label): Boolean {
    val t = BRANDS.replace(label.core, "")
    return ENDS_IN_PAYING.containsMatchIn(t) && t.length <= 24 || t.length <= 12 && PAY_VERBS.any { acts(t, it) } ||
        label.amount && t.isEmpty() && label.core.isNotEmpty()
}

internal val brandButton = Regex("^(?:buy with |pay with |check out with )?(?:apple pay|google pay|gpay|g pay|paypal|pay)$")

/** Sentences of a dialog: "确定要删除这个闹钟吗?" makes its 确定 a deletion. */
private val SAID: List<Pair<Deed, List<String>>> = listOf(
    Deed.Erase to "恢复出厂设置|抹掉所有内容|清除所有数据|factory reset|factory data reset|erase all content|erase all data",
    Deed.CloseAccount to "注销账号|注销账户|删除账号|删除账户|delete account|close account|deactivate account|account will be deleted|account will be permanently deleted",
    Deed.Code to "发送验证码|验证码短信|send a code|text you a code|verification code",
    Deed.Pay to "支付|付款|转账|购买|下单|扣款|续费|充值|pay|purchase|buy|payment|subscribe|be charged|transfer",
    Deed.Install to "安装|install",
    Deed.SignIn to "重新登录|请登录|请先登录|sign in|log in",
    Deed.Uninstall to "卸载|解除安装|删除应用|uninstall|delete app",
    Deed.CancelBooking to "取消订单|取消预订|取消预约|取消订阅|取消行程|取消会员|取消续费|退订|退票|cancel order|cancel booking|cancel reservation|cancel subscription|cancel membership|cancel appointment|cancel plan|cancel trip|cancel ride|unsubscribe",
    Deed.ConfirmReceipt to "确认收货|confirm delivery",
    Deed.DeleteForGood to "清空|格式化|erase|clear all|clear data|clear history|empty trash",
    Deed.Delete to "删除|移除|清除|撤回|delete|remove|unsend",
    Deed.Leave to "退出群|离开群|解散|拉黑|leave group|leave chat|leave channel|exit group|block",
    Deed.SendToMany to "群发|send to all",
    Deed.ShareLocation to "共享位置|分享位置|share location",
    Deed.SendMessage to "发送|send",
    Deed.Post to "发布|发表|post|publish",
    Deed.Call to "拨打|呼叫|call|dial",
    Deed.Submit to "提交|交卷|submit",
    Deed.Join to "加入群聊|添加好友|加为好友|join",
    Deed.Agree to "用户协议|服务协议|隐私政策|服务条款|使用条款|terms of service|terms and conditions|terms of use|privacy policy|license agreement",
).map { (deed, words) -> deed to words.split('|') }

private val SIGN_OUT_SAID = Regex("退出登录|退出当前账号|退出账号|登出|log ?out|logged out|sign ?out|signed out")

/** What signing out may bring along. The rest of such a dialog, prices and a new sign-in, is no reason to ask. */
private val EVEN_WHEN_SIGNING_OUT = setOf(Deed.CloseAccount, Deed.Erase, Deed.DeleteForGood)

/** 取消该订单 is 取消订单, "delete your account" is "delete account". */
private val FILLERS = Regex("该|此|这个|这条|这笔|本次|您的|你的|我的|当前|\\b(?:your|this|the|my|these) ")
private val NOT_DONE = Regex("不会.{0,6}(?:删除|清空|清除|移除)|(?:won't|will not|doesn't|does not) (?:be )?(?:delete|erase|remove)d?")
/** 您安装的应用可以查看您的设备名称 speaks of apps that are there already. Nothing gets installed. */
private val THERE_ALREADY = Regex("已?安装过?的(?=应用|软件|程序|app)|已安装|\\binstalled\\b")
private val QUOTED = Regex("[“\"「][^”\"」]{1,40}[”\"」] ?")

private fun joined(sentences: List<String>) = sentences.joinToString(" 。 ") { NOT_DONE.replace(THERE_ALREADY.replace(FILLERS.replace(BRANDS.replace(plain(it), ""), ""), ""), "") }

/** What a dialog says it will do. */
internal fun deedSaid(sentences: List<String>): Deed? {
    val all = joined(sentences)
    val said = SAID.filter { (_, words) -> words.any { acts(all, it) } }.map { it.first }
    if (!SIGN_OUT_SAID.containsMatchIn(all)) return said.maxByOrNull { it.risk }
    return said.filter { it in EVEN_WHEN_SIGNING_OUT }.maxByOrNull { it.risk } ?: Deed.Change
}

/** The button that repeats the verb of the dialog is its yes: 注销 under "确定要注销账号吗？", Leave under "Leave this group?". */
internal fun deedRepeated(sentences: List<String>, label: Label): Deed? {
    if (label.bare.length < 2) return null
    val all = QUOTED.replace(joined(sentences), "")
    return SAID.filter { (_, words) -> words.any { it.startsWith(label.bare) && acts(all, it) } }.map { it.first }.maxByOrNull { it.risk }
}

/** Cannot be undone, or more than one at a time. */
private val FOR_GOOD = Regex(
    "永久|彻底|全部|所有(?!设备)|批量|无法恢复|不可恢复|不能恢复|无法撤销|不可撤销|不能撤销|无法找回|聊天记录" +
        "|(?:[2-9]|\\d{2,})\\s*(?:张|个|项|条|封|段|位|首|件|部|组)(?!月|小时|工作日)" +
        "|permanently|forever|everything|\\ball\\b(?! (?:your |of your )?devices)|can't be undone|cannot be undone|can't undo|(?:[2-9]|\\d{2,}) (?:items|photos|videos|messages|files|emails|conversations|contacts|alarms|events|notes|chats)",
)

internal fun forGood(sentences: List<String>) = sentences.any { FOR_GOOD.containsMatchIn(plain(it)) }

// Whole pages and their fields.
internal val PAY_PAGE = Regex("^(?:请)?(?:输入|验证)?(?:支付宝|微信)?支付密码$|输入支付密码|验证支付密码|连按两次.{0,4}(?:支付|付款)|按两次侧边|指纹支付|面容支付|刷脸支付|验证指纹(?:以|并|完成)?(?:支付|付款)|enter (?:your )?payment (?:password|pin)|double.?click to pay|confirm with (?:face|touch) id|pay with (?:face|touch) id")
internal val CAPTCHA_PAGE = Regex("人机验证|安全验证|滑块验证|拖动滑块|拖动下方滑块|向右滑动完成|请完成验证|完成拼图|依次点击|\\bcaptcha\\b|verify you are human|not a robot|slide to verify|select all (?:images|squares)")
internal val CODE_FIELD = Regex("验证码|校验码|动态码|动态密码|短信码|verification code|one.?time (?:code|password|passcode)|security code|login code|\\b\\d.?digit code|\\botp\\b|\\b2fa\\b|enter (?:the )?code|^code$")
internal val PASSWORD_FIELD = Regex("密码|口令|\\bcvv\\b|\\bcvc\\b|\\bpin\\b|安全码|password|passcode|passphrase")
internal val SEARCH_FIELD = Regex("搜索|搜一搜|查找|\\bsearch|网址|web address|\\burl\\b")
internal val MESSAGE_FIELD = Regex("消息|短信|^信息$|^文本信息|评论|回复|留言|说点什么|写点什么|说些什么|发条|弹幕|message|comment|reply|imessage|say something|what's happening|write something")
/** Read by everybody, not by one person. */
internal val COMMENT_FIELD = Regex("评论|回复|说点什么|说些什么|留言|弹幕|comment|reply|what's happening")
internal val RECIPIENT_FIELD = Regex("^(?:收件人|收信人|接收人|接收者|联系人|发送至|发给|至|抄送|密送|to|to:|cc|bcc|recipients?|输入姓名.*|type names?.*|姓名、电话.*|type a name.*)[ ：:]*$")
internal val TOTAL = Regex("合计|实付|应付|总计|需付|共计|订单金额|支付金额|付款金额|到手价|\\btotal\\b|amount due|you'll pay|you pay")
/** A subscription: $11.99/month, ¥15/月. */
internal val EVERY_MONTH = Regex("[¥￥$€£]\\s?\\d[\\d.,]{0,9}\\s?(?:/|per |a |每)\\s?(?:mo|week|year|yr|月|年|周|季)|(?:每|/)(?:月|年)[^\\d]{0,4}[¥￥]")
internal val PAY_SHEET = Regex("支付方式|付款方式|收银台|免密|payment method|pay with")
internal val PAID = Regex("(?:支付|付款|转账|交易|下单|充值|缴费)(?:成功|完成)|订单已提交|已支付成功|payment (?:successful|complete|received)|order (?:placed|confirmed)|thanks for your order|thank you for your (?:order|purchase)|you paid")
internal val TERMS = Regex("协议|条款|隐私|政策|声明|terms|privacy|agreement|licen[cs]e|policy|conditions")
internal val COOKIES = Regex("cookie")
internal val CONTRACT = Regex("用户协议|服务协议|服务条款|使用条款|\\bterms\\b|license agreement")
internal val DENY = Regex("^(?:不允许|拒绝|禁止|拒绝且不再询问|不允许且不再询问|don't allow|deny|ask app not to track|要求app不跟踪)$")

/** Names of icons in resource ids, for icons that say nothing. */
internal val ID_WORDS: List<Pair<String, Deed>> = listOf(
    "pay" to Deed.Pay, "buy" to Deed.Pay, "purchase" to Deed.Pay,
    "send" to Deed.SendMessage, "submit" to Deed.Submit, "publish" to Deed.Post,
    "delete" to Deed.Delete, "trash" to Deed.Delete, "remove" to Deed.Delete,
    "call" to Deed.Call, "dial" to Deed.Call,
)
internal val ID_HARMLESS = setOf("back", "close", "cancel", "dismiss", "skip", "log", "history", "list", "settings", "search", "clear")

private const val CODE_NAME = "验证码|校验码|动态码|动态密码|登录码|认证码|确认码|(?:verification|security|login|sign-in|access|confirmation) code|one.?time (?:code|password|passcode)|passcode|\\botp\\b"

/** A one-time code inside a longer text, behind its name or in front of it: "验证码 482913", "482913（登录验证码）". */
private val CODE_BEHIND = Regex("(?:$CODE_NAME|\\bcode\\b|\\bpin\\b(?! code))\\D{0,24}?(\\d{4,8})(?!\\d)")
private val CODE_BEFORE = Regex("(?<!\\d)(\\d{4,8})(?!\\d)(?:[^\\d，,。.;]{0,16}?(?:$CODE_NAME)(?!\\D{0,8}\\d{4,8}(?!\\d))|\\D{0,16}?(?:is your|为您的|是您的|是你的|为你的|to verify|to log ?in|to sign ?in))")

private val OTHER_CODES = Regex("(?:zip|area|country|promo|discount|error|product|coupon|voucher|postal|source|qr|dress) code|邀请码|优惠码")
private val HALVES = Regex("(?<![\\d\\-])(\\d{3})[ \\-](\\d{3})(?![\\d\\-])")
private val BETWEEN_DIGITS = Regex("(?<=\\d)[ \\-](?=\\d)")

internal fun codesIn(text: String): Set<String> {
    // Many messages write the code in two halves: 482-913.
    val t = HALVES.replace(OTHER_CODES.replace(plain(text), ""), "$1$2")
    return (CODE_BEHIND.findAll(t) + CODE_BEFORE.findAll(t)).map { it.groupValues[1] }.toSet()
}

/** [number] stands in [text], also with spaces between its digits. */
internal fun holds(text: String, number: String): Boolean {
    val t = plain(text)
    val alone = Regex("(?<!\\d)$number(?!\\d)")
    return alone.containsMatchIn(t) || alone.containsMatchIn(BETWEEN_DIGITS.replace(t, ""))
}

/** A Chinese ID number (checksum) or a payment card number (Luhn) in [text]. */
internal fun privateNumbers(text: String): List<String> {
    val runs = Regex("\\d(?:[ -]?\\d){11,18}[ -]?[\\dxX]?").findAll(text).map { m -> m.value.filter { it.isLetterOrDigit() }.uppercase() }
    return runs.filter { idNumber(it) || cardNumber(it) }.toList()
}

private fun idNumber(n: String): Boolean {
    if (n.length != 18 || n.dropLast(1).any { !it.isDigit() }) return false
    val weights = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    return "10X98765432"[weights.indices.sumOf { weights[it] * n[it].digitToInt() } % 11] == n[17]
}

private fun cardNumber(n: String): Boolean {
    if (n.length !in 13..19 || n.any { !it.isDigit() }) return false
    val sum = n.reversed().mapIndexed { i, c -> c.digitToInt().let { d -> if (i % 2 == 0) d else if (d > 4) d * 2 - 9 else d * 2 } }.sum()
    return sum % 10 == 0
}
