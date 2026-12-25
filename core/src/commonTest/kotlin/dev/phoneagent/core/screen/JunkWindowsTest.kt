package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.WindowKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JunkWindowsTest {
    private fun popup(vararg texts: String, buttons: List<String>, app: String = "app", more: Sketch.() -> Unit = {}): String? {
        val sketch = Sketch(1).apply { at(0.3); texts.forEach { text(it) }; buttons.forEach { button(it) }; more() }
        val s = reader.read(raw(windows = listOf(RawWindow(1, WindowKind.Dialog, app)), sketches = arrayOf(sketch)), Lang.Zh)
        return JunkWindows.closeButton(s)?.let { it.text.ifEmpty { it.viewId } }
    }

    @Test
    fun harmlessPopUpsAreClosed() {
        assertEquals("知道了", popup("新功能：长按可以多选", buttons = listOf("知道了")))
        assertEquals("以后再说", popup("发现新版本 9.2", buttons = listOf("立即更新", "以后再说")))
        assertEquals("暂不", popup("打开通知，不错过优惠", buttons = listOf("去打开", "暂不")))
        assertEquals("Not now", popup("Rate this app", buttons = listOf("5 stars", "Not now")))
        assertEquals("×", popup("新人礼包", buttons = listOf("立即领取", "×")))
        assertEquals("iv_close", popup("新人礼包", buttons = listOf("立即领取")) { node(NodeKind.Image, left = 0.4, right = 0.6, edit = { copy(tappable = true, viewId = "iv_close") }) })
    }

    @Test
    fun anythingThatMattersStaysOpen() {
        assertNull(popup("支付失败", buttons = listOf("知道了")))
        assertNull(popup("短信发送失败，请重试", buttons = listOf("知道了")))
        assertNull(popup("确认付款 ¥38", buttons = listOf("确认付款", "×")))
        assertNull(popup("开启定位权限", buttons = listOf("暂不", "去设置")))
        assertNull(popup("Sign in to continue", buttons = listOf("Not now")))
        assertNull(popup("07:15 闹钟", buttons = listOf("稍后", "关闭")))
        assertNull(popup("要放弃编辑吗？", buttons = listOf("关闭", "继续编辑")))
        assertNull(popup("蓝牙正在使用", "关闭蓝牙会断开耳机", buttons = listOf("关闭")))
        assertNull(popup("欢迎", buttons = listOf("取消", "确定")))
        assertNull(popup("改个名字", buttons = listOf("关闭")) { field("旧名字") })
        assertNull(popup("微信", buttons = listOf("知道了"), app = "com.android.permissioncontroller"))
    }

    @Test
    fun aPageIsNotAPopUp() {
        assertNull(JunkWindows.closeButton(screen { title("写信"); button("关闭"); row("附件") }))
        assertEquals("跳过 3", JunkWindows.closeButton(screen { text("广告"); button("跳过 3", 0.8, 0.95) })?.text)
        // In a player "Skip" goes to the next song.
        assertNull(JunkWindows.closeButton(screen { listOf("Shuffle", "Back 15", "Play", "Skip 30", "Repeat").forEach { button(it) } }))
        assertNull(JunkWindows.closeButton(reader.read(Screens.popupZh.raw(), Lang.Zh)))
    }

    @Test
    fun newsForTheOwnerStayOpen() {
        assertNull(popup("14:00 周会", "304 会议室", buttons = listOf("知道了", "稍后")), "a reminder")
        assertNull(popup("07:15", "起床", buttons = listOf("稍后", "关闭")), "an alarm")
        assertNull(popup("会员将于明天自动扣费", buttons = listOf("知道了")))
        assertNull(popup("Your card will be charged tomorrow", buttons = listOf("Got it")))
        assertNull(popup("地震预警", "预计 10 秒后到达", buttons = listOf("知道了")))
        assertNull(popup("Emergency alert", buttons = listOf("Dismiss")))
        assertNull(popup("We use cookies", buttons = listOf("Got it")), "this agrees to something")
    }

    @Test
    fun aQuickAnswerIsNotAWayToCloseThePage() {
        val mail = screen { title("Lunch?"); at(0.1); text("Ann"); text("Shall we meet at noon?"); text("Yesterday"); at(0.8); button("Got it", 0.05, 0.3); button("Sounds good", 0.35, 0.6, 0.8); button("No", 0.65, 0.9, 0.8) }
        assertNull(JunkWindows.closeButton(mail))
    }
}
