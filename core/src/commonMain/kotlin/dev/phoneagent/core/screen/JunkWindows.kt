package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.WindowKind

/** Pop-ups that code may close without asking a model: tips, ads, update offers. When in doubt, it stays open. */
object JunkWindows {
    /** The button that closes a certainly harmless pop-up, or null. */
    fun closeButton(screen: Screen): Element? {
        val elements = screen.elements
        if (screen.raw.locked || elements.any { it.role == Role.Input || it.role == Role.Slider || it.on == true }) return null
        if (elements.any { RISKY.containsMatchIn(it.text) || CLOCK.containsMatchIn(it.text) }) return null
        val front = screen.raw.windows.firstOrNull { it.kind == WindowKind.Dialog }
        if (SYSTEM.containsMatchIn(front?.app ?: screen.app)) return null

        val buttons = elements.filter { it.number > 0 && it.canTap && (it.role == Role.Button || it.role == Role.Icon) }
        fun first(words: Regex) = buttons.firstOrNull { words.matches(clean(it.text)) }
        // Without a window of its own only a tip or a start-up ad is recognisable: hardly anything else on the page.
        // On a full one "Got it" may be a quick answer to a message.
        if (!screen.dialogOpen) return if (elements.size <= 5) first(READ) ?: first(SKIP) else null
        first(READ)?.let { return it }
        first(LATER)?.let { return it }
        // "关闭" can also mean "turn it off", so nothing in the pop-up may ask or speak of closing.
        val texts = elements.filter { it !in buttons }
        if (texts.any { QUESTION.containsMatchIn(it.text) }) return null
        return first(SKIP) ?: first(CLOSE)
            ?: buttons.firstOrNull { it.text.isEmpty() && CLOSE_ID.containsMatchIn(idWords(it.viewId)) }
    }

    private fun words(s: String) = Regex(s, RegexOption.IGNORE_CASE)

    private val READ = words("(我)?知道了|got it")
    private val LATER = words("以后再说|下次再说|稍后再说|稍后|暂不|暂不更新|暂不开启|暂不需要|not now|later|maybe later|remind me later|no,? thanks")
    private val SKIP = words("""(跳过|跳过广告|skip|skip ad)(\s?\d\s?s?)?|\d\s?s?\s?(跳过|skip)""")
    private val CLOSE = words("关闭|关闭广告|[×✕✖]|close|dismiss")
    private val CLOSE_ID = words("(^|_)(close|dismiss)(_(btn|button|icon|iv|img))?$")
    private val QUESTION = words("[?？]|吗|关闭|停用|跳过|close|turn off|disable|skip")

    /** An alarm or a reminder. "知道了" would make it go away before the owner has seen it. */
    private val CLOCK = Regex("""(?<!\d)\d{1,2}[:：]\d{2}(?!\d)""")

    private val SYSTEM = words("permissioncontroller|packageinstaller|systemui|securitycenter|com\\.apple\\.springboard")

    /** Words of the classes above [dev.phoneagent.core.contract.Risk.Edit], and news the owner has to see. */
    private val RISKY = words(
        "支付|付款|订单|购买|转账|充值|提现|打赏|发红包|订阅|续费|(?<!打)开通|免密|余额|扣款|扣费|收费|缴费|欠费|退款|" +
            "发送|发表|发布|提交|回复|转发|分享|评论|加入|关注|呼叫|拨打|来电|" +
            "删除|移除|清空|清除|解散|退出|拉黑|卸载|注销|抹掉|重置|恢复出厂|" +
            "同意|接受|协议|隐私|条款|获取|安装|信任|允许|权限|授权|登录|登陆|密码|验证码|验证|人脸|指纹|" +
            "闹钟|响铃|失败|错误|异常|无法|不能|未保存|保存|预警|警报|警告|紧急|" +
            "\\b(pay|payment|buy|order|purchase|subscri\\w+|transfer|top up|refund|balance|charge\\w*|bill\\w*|fee|" +
            "send|sent|post|publish|submit|reply|forward|share|comment|join|follow|call|" +
            "delete|remove|erase|clear|leave|block|uninstall|reset|" +
            "agree|accept|terms|privacy|policy|cookies?|consent|install|trust|allow|permission|access|log ?in|sign ?in|password|passcode|code|verify|" +
            "alarm|timer|reminder|alert|warning|emergency|fail\\w*|error|unable|save|discard)\\b|couldn.?t|can.?t",
    )
}
