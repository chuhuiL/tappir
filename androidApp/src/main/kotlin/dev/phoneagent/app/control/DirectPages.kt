package dev.phoneagent.app.control

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.Risk
import java.time.ZoneId
import java.util.Calendar

/**
 * Pages that open in one step, already filled in. The names are fixed and in Chinese, because models and saved
 * shortcuts use them as identifiers. A page that this phone doesn't have is not offered.
 */
internal class DirectPages(private val context: Context) {
    private class Page(val info: PageInfo, val sample: Map<String, String>, val intent: (Map<String, String>) -> Intent?)

    private val pages: List<Page> = known().filter { opens(it.intent(it.sample)) }

    val infos: List<PageInfo> = pages.map { it.info } + COPY + PANELS.keys.map(::PageInfo)

    fun isCopy(name: String) = name == COPY.name

    /** The number for performGlobalAction, or null for every other page. */
    fun panel(name: String): Int? = PANELS[name]

    fun copy(values: Map<String, String>): Boolean {
        val text = values["text"].orEmpty()
        if (text.isEmpty()) return false
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
        return true
    }

    /** Null when the page is unknown or a value makes no sense. Opening it half filled would only look right. */
    fun intent(name: String, values: Map<String, String>): Intent? =
        pages.firstOrNull { it.info.name == name }?.intent?.invoke(values.filterValues { it.isNotBlank() })

    /** The app that will show the page, or null when the owner has to choose one first. */
    fun appOf(intent: Intent): String? =
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            ?.takeIf { it != "android" }

    private fun opens(intent: Intent?): Boolean {
        val found = context.packageManager.resolveActivity(intent ?: return false, PackageManager.MATCH_DEFAULT_ONLY)
        val activity = found?.activityInfo ?: return false
        return activity.exported && activity.permission.let {
            it == null || context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun known(): List<Page> = listOf(
        Page(
            PageInfo("日历/新建", listOf("title", "start", "end", "place", "note"), Risk.Edit),
            mapOf("title" to "x"),
        ) { v ->
            val zone = ZoneId.systemDefault()
            val start = v["start"]?.let { PageValues.moment(it, zone) ?: return@Page null }
            val end = v["end"]?.let { PageValues.end(it, start, zone) ?: return@Page null }
            Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.dir/event").apply {
                v["title"]?.let { putExtra(CalendarContract.Events.TITLE, it) }
                v["place"]?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
                v["note"]?.let { putExtra(CalendarContract.Events.DESCRIPTION, it) }
                if (start != null) {
                    // An hour is what every calendar app would suggest. All-day events are counted in UTC and end the day after.
                    val until = end?.at?.takeIf { it > start.at } ?: if (start.allDay) start.at else start.at.plusHours(1)
                    val at = if (start.allDay) ZoneId.of("UTC") else zone
                    val last = if (start.allDay) until.toLocalDate().plusDays(1).atStartOfDay() else until
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.at.atZone(at).toInstant().toEpochMilli())
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, last.atZone(at).toInstant().toEpochMilli())
                    putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, start.allDay)
                }
            }
        },
        Page(
            PageInfo("时钟/新建闹钟", listOf("hour", "minute", "label", "days"), Risk.Edit),
            mapOf("hour" to "7"),
        ) { v ->
            val hour = PageValues.number(v["hour"], 0..23) ?: return@Page null
            val minute = PageValues.number(v["minute"] ?: "0", 0..59) ?: return@Page null
            val days = PageValues.days(v["days"].orEmpty()) ?: return@Page null
            // The clock decides what "show it first" means. Google's saves the alarm and starts the timer at once and then
            // shows it, so these two pages change something. That is why they are Risk.Edit and not Risk.Look.
            Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                v["label"]?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
                // Calendar counts from Sunday = 1.
                if (days.isNotEmpty()) putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days.map { it.value % 7 + Calendar.SUNDAY }))
            }
        },
        Page(PageInfo("时钟/计时器", listOf("seconds", "label"), Risk.Edit), mapOf("seconds" to "60")) { v ->
            val seconds = PageValues.number(v["seconds"], 1..86_400) ?: return@Page null
            Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                v["label"]?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            }
        },
        Page(PageInfo("通讯录/新建", listOf("name", "phone", "email"), Risk.Edit), emptyMap()) { v ->
            Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE).apply {
                v["name"]?.let { putExtra(ContactsContract.Intents.Insert.NAME, it) }
                v["phone"]?.let { putExtra(ContactsContract.Intents.Insert.PHONE, it) }
                v["email"]?.let { putExtra(ContactsContract.Intents.Insert.EMAIL, it) }
            }
        },
        Page(PageInfo("电话/拨号", listOf("number"), Risk.Edit), emptyMap()) { v ->
            val number = v["number"]?.let { PageValues.phoneNumber(it) ?: return@Page null }.orEmpty()
            Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
        },
        Page(PageInfo("信息/写短信", listOf("number", "text"), Risk.Edit), emptyMap()) { v ->
            val number = v["number"]?.let { PageValues.phoneNumber(it) ?: return@Page null }.orEmpty()
            val text = v["text"]
            // Google's app reads the text from the address (RFC 5724), older ones from the extra.
            val body = if (text == null) "" else "?body=" + Uri.encode(text)
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number, "+,;") + body)).putExtra("sms_body", text)
        },
        Page(PageInfo("地图/搜索", listOf("query")), mapOf("query" to "x")) { v ->
            v["query"]?.let { Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(it))) }
        },
        Page(PageInfo("浏览器/打开", listOf("url")), mapOf("url" to "https://example.com")) { v ->
            val url = v["url"]?.let { PageValues.webAddress(it) } ?: return@Page null
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(browser())
        },
    ) + SETTINGS.map { (name, action) -> Page(PageInfo("设置/$name"), emptyMap()) { Intent(action) } }

    /** The owner's browser. Without this, a link can land in whatever app has claimed the address. */
    private fun browser(): String? = appOf(Intent(Intent.ACTION_VIEW, Uri.parse("https://")).addCategory(Intent.CATEGORY_BROWSABLE))

    private companion object {
        val COPY = PageInfo("剪贴板/复制", listOf("text"), Risk.Edit)

        /**
         * Android 16 hides some buttons in Settings from us and drops our touches on them, "turn on now" for Do Not
         * Disturb among them. The same switches stand in the quick settings, and those may be used.
         */
        val PANELS = mapOf(
            "系统/快捷开关" to AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,
            "系统/通知栏" to AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
        )

        /** Some of these are not in the public list of actions and differ between makers; [opens] sorts that out. */
        val SETTINGS = listOf(
            "显示" to Settings.ACTION_DISPLAY_SETTINGS,
            "深色主题" to "android.settings.DARK_THEME_SETTINGS",
            "夜间护眼" to "android.settings.NIGHT_DISPLAY_SETTINGS",
            "文字大小" to "android.settings.TEXT_READING_SETTINGS",
            "蓝牙" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "WLAN" to Settings.ACTION_WIFI_SETTINGS,
            "飞行模式" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
            "声音" to Settings.ACTION_SOUND_SETTINGS,
            "勿扰" to "android.settings.ZEN_MODE_SETTINGS",
            "省电" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
            "位置" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "日期" to Settings.ACTION_DATE_SETTINGS,
            "语言" to Settings.ACTION_LOCALE_SETTINGS,
            "存储" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            "关于手机" to Settings.ACTION_DEVICE_INFO_SETTINGS,
        )
    }
}
