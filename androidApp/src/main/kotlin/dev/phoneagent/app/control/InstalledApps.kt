package dev.phoneagent.app.control

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import dev.phoneagent.core.contract.AppInfo
import java.text.Normalizer
import java.util.Locale

/**
 * An installed app and the everyday names of what it is the phone's own choice for: the camera, the clock. [icons] has
 * the class behind each name if the app has several icons, as on phones where 电话 and 联系人 are one app.
 */
internal class NamedApp(val info: AppInfo, val jobs: Set<String> = emptySet(), val icons: Map<String, String> = emptyMap())

/** Every app with an icon, by all the names a person might use for it. */
internal class InstalledApps(private val context: Context) {
    @Volatile private var known: List<NamedApp>? = null

    fun all(): List<AppInfo> = apps().map { it.info }

    fun find(name: String): AppInfo? = findApp(name, apps())

    /** Starts [app] with the icon that is called [name], or else with its first one. */
    fun open(app: AppInfo, name: String): Intent? {
        val icon = apps().firstOrNull { it.info.id == app.id }?.icons?.get(plainName(name))
            ?: return context.packageManager.getLaunchIntentForPackage(app.id)
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(app.id, icon)
    }

    fun name(id: String): String = known?.firstOrNull { it.info.id == id }?.info?.name ?: try {
        val pm = context.packageManager
        pm.getApplicationInfo(id, 0).loadLabel(pm).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        id
    }

    private fun apps() = known ?: refresh()

    /** Takes a second or so on a full phone, because every app is asked for its name in two languages. */
    @Synchronized fun refresh(): List<NamedApp> {
        val pm = context.packageManager
        val jobs = jobs(pm)
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .groupBy { it.activityInfo.packageName }
            .map { (id, icons) ->
                val named = icons.map { icon ->
                    val label = icon.activityInfo.labelRes.takeIf { it != 0 } ?: icon.activityInfo.applicationInfo.labelRes
                    icon.activityInfo.name to listOf(icon.loadLabel(pm).toString().trim()) +
                        listOf(Locale.SIMPLIFIED_CHINESE, Locale.ENGLISH).mapNotNull { nameIn(it, id, label) }
                }
                val name = named.first().second.first()
                val own = jobs[id].orEmpty()
                val others = (named.flatMap { it.second } + own + otherAppNames[id].orEmpty())
                    .filter { plainName(it) != plainName(name) }.distinctBy { plainName(it) }
                val classes = if (icons.size < 2) emptyMap()
                else named.asReversed().flatMap { (c, names) -> names.map { plainName(it) to c } }.toMap()
                NamedApp(AppInfo(id, name, others), own, classes)
            }
            .sortedBy { it.info.name }
            .also { known = it }
    }

    private fun nameIn(locale: Locale, id: String, label: Int): String? = try {
        val there = Configuration(context.resources.configuration).apply { setLocale(locale) }
        context.createPackageContext(id, 0).createConfigurationContext(there).getString(label).trim().ifEmpty { null }
    } catch (_: Exception) {
        null // No label resource, or the app is being updated right now.
    }

    /** Which app the phone uses for what. Works on every maker's phone without knowing its package names. */
    private fun jobs(pm: PackageManager): Map<String, Set<String>> {
        fun app(kind: String) = Intent(Intent.ACTION_MAIN).addCategory(kind)
        return listOf(
            Intent(AlarmClock.ACTION_SHOW_ALARMS) to setOf("时钟", "闹钟", "计时器", "Clock", "Alarm"),
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:")) to setOf("电话", "拨号", "Phone"),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")) to setOf("信息", "短信", "Messages"),
            app(Intent.CATEGORY_APP_CONTACTS) to setOf("通讯录", "联系人", "Contacts"),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA) to setOf("相机", "照相机", "Camera"),
            app(Intent.CATEGORY_APP_GALLERY) to setOf("相册", "图库", "照片", "Photos", "Gallery"),
            app(Intent.CATEGORY_APP_CALENDAR) to setOf("日历", "Calendar"),
            app(Intent.CATEGORY_APP_CALCULATOR) to setOf("计算器", "Calculator"),
            app(Intent.CATEGORY_APP_EMAIL) to setOf("邮件", "邮箱", "Mail", "Email"),
            app(Intent.CATEGORY_APP_MAPS) to setOf("地图", "Maps"),
            app(Intent.CATEGORY_APP_MUSIC) to setOf("音乐", "Music"),
            app(Intent.CATEGORY_APP_MARKET) to setOf("应用商店", "App store"),
            app(Intent.CATEGORY_APP_FILES) to setOf("文件", "文件管理", "Files"),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://")) to setOf("浏览器", "Browser"),
            Intent(Settings.ACTION_SETTINGS) to setOf("设置", "系统设置", "Settings"),
        ).mapNotNull { (intent, names) ->
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.let { it to names }
        }.groupBy({ it.first }, { it.second }).mapValues { (_, names) -> names.flatten().toSet() }
    }
}

/**
 * The one app that [name] means. The name under the icon wins, then the phone's own app for that job, then nicknames,
 * then a part of a name. Two that fit equally well: null, because opening the wrong app is worse than none.
 */
internal fun findApp(name: String, apps: List<NamedApp>): AppInfo? {
    apps.firstOrNull { it.info.id == name.trim() }?.let { return it.info }
    val wanted = plainName(name).ifEmpty { return null }
    fun NamedApp.does() = jobs.any { plainName(it) == wanted }
    // "百度" must not open 百度地图 only because 百度 itself is missing.
    val partOk = wanted.length >= 2 && otherAppNames.values.none { names -> names.any { plainName(it) == wanted } }
    val steps = sequenceOf<(NamedApp) -> Boolean>(
        { plainName(it.info.name) == wanted },
        { it.does() },
        { app -> app.info.otherNames.any { plainName(it) == wanted } },
        { app -> partOk && (app.info.otherNames + app.info.name).any { wanted in plainName(it) } },
    )
    val fits = steps.map { step -> apps.filter(step) }.firstOrNull { it.isNotEmpty() } ?: return null
    return (fits.singleOrNull() ?: fits.singleOrNull { it.does() })?.info
}

/** "Google  Chrome" and "googlechrome", "ＱＱ" and "qq" are the same name. */
internal fun plainName(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        .let { if (it.length >= 5) it.removeSuffix("app") else it }
