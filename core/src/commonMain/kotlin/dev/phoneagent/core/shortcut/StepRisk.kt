package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.RouteStep

/**
 * What a saved step is likely to do, read from its words alone, because there is no screen yet. It keeps a shared
 * file honest about itself. It doesn't replace the policy, which judges every step again on the real screen.
 */
internal object StepRisk {
    private class Words(val risk: Risk, zh: String, en: String) {
        val chinese = zh.split(' ').filter { it.isNotEmpty() }
        val english = en.split(' ').filter { it.isNotEmpty() }.map { it.replace('_', ' ') }

        fun isIn(text: String) = chinese.any { it in text } || english.any { places(text, it).isNotEmpty() }
    }

    private val inside = listOf(
        Words(Risk.Never, "恢复出厂 抹掉 清除所有数据 格式化", "factory_reset erase_all_data erase_all_content erase_iphone"),
        Words(Risk.OwnerOnly, "付款 支付 转账 充值 提现 下单 验证码 输入密码 锁屏密码", "pay_now payment transfer_money checkout place_order buy_now verification_code passcode"),
        Words(Risk.Serious, "清空 全部删除 删除全部 永久删除 彻底删除 共享位置 共享我的位置 注销", "delete_all clear_all delete_forever permanently share_location share_my_location delete_account"),
        Words(Risk.ReachOut, "发送 发布 发表 提交 拨打 呼叫 打电话 回复 评论 删除 移除 转发 分享 邀请 预约 预订 关注", "send post publish submit call dial reply comment delete remove forward share invite book follow"),
    )
    /** Only when they are the whole label: "允许" is a permission, "允许横屏" is a setting. */
    private val whole = listOf(
        Words(Risk.OwnerOnly, "允许 始终允许 仅在使用中允许 仅在使用该应用时允许 安装 登录 立即登录", "allow allow_all_the_time while_using_the_app only_while_using_the_app install log_in login sign_in"),
        Words(Risk.Serious, "同意 我同意 接受 同意并继续", "agree i_agree accept accept_all agree_and_continue"),
    )
    /** "Text Anna" writes to somebody, "set text to the largest" doesn't. */
    private val writes = Regex("(?:发|写|回).{0,3}(?:短信|消息|信息|微信|邮件|朋友圈)|(?:^|\\b(?:and|then|to|please) )(?:text|message|email) ", RegexOption.IGNORE_CASE)
    private val notPaying = listOf("支付宝", "支付方式", "微信支付分")

    /** [text] is a sentence or a goal. It only raises what is shown, so a wrong guess does no harm. */
    fun ofWords(text: String): Risk {
        val t = notPaying.fold(plainText(text)) { s, w -> s.replace(w, "") }
        return inside.firstOrNull { it.isIn(t) }?.risk ?: if (writes.containsMatchIn(t)) Risk.ReachOut else Risk.Look
    }

    fun of(steps: List<RouteStep>, index: Int): Risk {
        val step = steps[index]
        // Without a label the id has to say it: "send_button" is a send too.
        val label = step.selector?.let { s -> s.text.ifBlank { s.viewId.substringAfterLast('/').replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[_.:-]"), " ") } }.orEmpty()
        val words = notPaying.fold(plainText(label)) { s, w -> s.replace(w, "") }.trim()
        return when (val m = step.move) {
            is Move.Tap, is Move.Hold -> {
                val said = inside.firstOrNull { it.isIn(words) }?.risk
                    ?: whole.firstOrNull { w -> w.chinese.any { it == words } || w.english.any { it.equals(words, ignoreCase = true) } }?.risk
                    ?: Risk.Look
                val role = step.selector?.role
                when {
                    // "回复通知音" as a switch only changes a setting.
                    role == Role.Toggle || role == Role.Slider || role == Role.Radio -> if (said >= Risk.OwnerOnly) said else Risk.Edit
                    role == Role.Input || role == Role.Tab -> Risk.Look
                    else -> said
                }
            }
            is Move.Type -> if (isSearch(step)) Risk.Look else Risk.Edit
            // The keyboard's key sends in a chat and searches in a search field.
            Move.Enter -> if (steps.take(index).lastOrNull { it.move is Move.Type }?.let(::isSearch) == true) Risk.Look else Risk.ReachOut
            is Move.OpenPage -> if (m.values.isEmpty()) Risk.Look else Risk.Edit
            is Move.Drag -> Risk.Edit
            else -> Risk.Look
        }
    }

    fun isSearch(step: RouteStep): Boolean = step.selector?.let { Fields.isSearch("${it.text} ${it.near} ${it.viewId}") } == true
}
