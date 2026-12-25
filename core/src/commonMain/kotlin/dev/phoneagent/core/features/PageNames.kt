package dev.phoneagent.core.features

import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.Risk

/**
 * The pages a phone can open directly. The name is the same in every language, because models, shortcuts and
 * drivers all use it. A driver offers only the pages its phone really has, see PhoneDriver.pages().
 *
 * Opening a page never saves, sends or calls anything. The owner presses the last button.
 */
object PageNames {
    data class Entry(val name: String, val values: List<String>, val risk: Risk, val zh: String, val en: String) {
        val info: PageInfo get() = PageInfo(name, values, risk)
        fun about(lang: Lang) = if (lang == Lang.Zh) zh else en
    }

    /** title, start, end, place, note. Start and end are local date-times such as 2026-12-31T19:30. */
    const val NEW_EVENT = "日历/新建"
    /** hour 0-23, minute, label, days. Days are numbers with commas, 1 is Monday: "1,2,3,4,5". None: once. */
    const val NEW_ALARM = "时钟/新建闹钟"
    const val TIMER = "时钟/计时器"
    const val NEW_CONTACT = "通讯录/新建"
    const val DIAL = "电话/拨号"
    const val FIND_PLACE = "地图/搜索"
    const val NEW_MESSAGE = "信息/写短信"
    const val WEB = "浏览器/打开"
    const val COPY = "剪贴板/复制"
    /** The panel with the switches for Wi-Fi, Do Not Disturb, torch and so on. Not on the iPhone. */
    const val QUICK_SETTINGS = "系统/快捷开关"
    const val NOTIFICATIONS = "系统/通知栏"
    /** Not a page: [DetailsGate] fills the form in front with the owner's saved details. Offered only when there are any. */
    const val FILL_DETAILS = "我的资料/填进眼前的表单"

    val all: List<Entry> = listOf(
        form(NEW_EVENT, "新建日程，内容先填好", "A new calendar entry, already filled in", "title", "start", "end", "place", "note"),
        form(NEW_ALARM, "新建闹钟，时间先选好", "A new alarm with the time set", "hour", "minute", "label", "days"),
        form(TIMER, "计时器，时长先填好", "A timer with the length set", "seconds", "label"),
        form(NEW_CONTACT, "新建联系人，姓名和号码先填好", "A new contact, already filled in", "name", "phone", "email"),
        form(DIAL, "拨号盘，号码先输好，不会拨出", "The dialer with the number entered. It doesn't call", "number"),
        form(NEW_MESSAGE, "写短信，收件人和内容先填好，不会发出", "A text message, already written. It isn't sent", "number", "text"),
        form(COPY, "把文字放进剪贴板", "Puts text on the clipboard", "text"),
        look(FIND_PLACE, "在地图里搜一个地方", "Finds a place on the map", "query"),
        look(WEB, "在浏览器里打开网址", "Opens a web address in the browser", "url"),
        look("相机/拍照", "打开相机", "The camera"),
        look("设置/显示", "屏幕亮度、字体和显示", "Brightness, fonts and display"),
        look("设置/深色主题", "打开或关闭深色主题", "Dark theme on or off"),
        look("设置/文字大小", "调大调小文字和显示内容", "Size of text and everything else"),
        look("设置/夜间护眼", "晚上让屏幕变暖", "Warmer screen colours at night"),
        look("设置/蓝牙", "蓝牙开关和已配对的设备", "Bluetooth and paired devices"),
        look("设置/WLAN", "无线网络", "Wi-Fi networks"),
        look("设置/飞行模式", "飞行模式开关", "Airplane mode"),
        look("设置/声音", "音量、铃声和振动", "Volume, ringtone and vibration"),
        look("设置/勿扰", "勿扰模式", "Do Not Disturb"),
        look("设置/省电", "省电模式", "Battery saver"),
        look("设置/位置", "定位开关和使用位置的应用", "Location, and which apps use it"),
        look("设置/日期", "日期、时间和时区", "Date, time and time zone"),
        look("设置/语言", "手机的语言", "Language of the phone"),
        look("设置/存储", "还剩多少空间", "How much space is left"),
        look(QUICK_SETTINGS, "下拉的快捷开关：勿扰、手电筒、省电、热点等", "The pull-down switches: Do Not Disturb, torch, battery saver, hotspot"),
        look(NOTIFICATIONS, "下拉的通知栏", "The notifications"),
        look("设置/关于手机", "型号、系统版本和手机信息", "Model, system version and phone details"),
    )

    private val byName = all.associateBy { it.name }

    fun find(name: String): Entry? = byName[name]

    /** Values that are null or blank are left out. */
    fun open(name: String, vararg values: Pair<String, String?>): Move.OpenPage =
        Move.OpenPage(name, values.mapNotNull { (key, value) -> value?.takeIf { it.isNotBlank() }?.let { key to it } }.toMap())

    private fun form(name: String, zh: String, en: String, vararg values: String) = Entry(name, values.toList(), Risk.Edit, zh, en)
    private fun look(name: String, zh: String, en: String, vararg values: String) = Entry(name, values.toList(), Risk.Look, zh, en)
}
