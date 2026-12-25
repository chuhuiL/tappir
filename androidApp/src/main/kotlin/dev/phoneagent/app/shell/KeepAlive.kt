// From DSH-Android, app/src/main/java/io/github/jackwener/dsh/feature/settings/RomKeepAlive.kt, revision f826020a4c927929e5b93594d925d886f879c418, Apache-2.0. Shortened to the settings pages and changed.
package dev.phoneagent.app.shell

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.phoneagent.app.R

/** Phone makers whose systems end background apps, with the page where the owner can stop that. */
enum class Maker(val hint: Int, private vararg val names: String) {
    Xiaomi(R.string.shell_keep_xiaomi, "xiaomi", "redmi", "poco"),
    Honor(R.string.shell_keep_huawei, "honor"),
    Huawei(R.string.shell_keep_huawei, "huawei"),
    Oppo(R.string.shell_keep_oppo, "oppo", "oneplus", "realme"),
    Vivo(R.string.shell_keep_vivo, "vivo", "iqoo"),
    Samsung(R.string.shell_keep_samsung, "samsung"),
    ;

    companion object {
        fun of(manufacturer: String, brand: String): Maker? {
            val name = "$manufacturer $brand".lowercase()
            return entries.firstOrNull { maker -> maker.names.any { it in name } }
        }
    }
}

private fun huawei(manager: String) = listOf(
    "$manager/$manager.startupmgr.ui.StartupNormalAppListActivity",
    "$manager/$manager.appcontrol.activity.StartupAppControlActivity",
    "$manager/$manager.optimize.process.ProtectActivity",
)

/** "package/activity", best first. These pages are not documented; each may be missing, and then the next one is tried. */
internal fun pagesOf(maker: Maker): List<String> = when (maker) {
    Maker.Xiaomi -> listOf("com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity")
    Maker.Huawei -> huawei("com.huawei.systemmanager")
    Maker.Honor -> huawei("com.hihonor.systemmanager") + huawei("com.huawei.systemmanager")
    Maker.Oppo -> listOf(
        "com.oneplus.security/com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
        "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oppo.safe/com.oppo.safe.permission.startup.StartupAppListActivity",
    )
    Maker.Vivo -> listOf(
        "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
        "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
    )
    Maker.Samsung -> listOf("com.samsung.android.lool", "com.samsung.android.sm_cn", "com.samsung.android.sm")
        .map { "$it/com.samsung.android.sm.ui.battery.BatteryActivity" }
}

/** Opens the first page that exists, at worst the app's own info page. */
fun openKeepAlive(context: Context, maker: Maker?) {
    val pages = maker?.let(::pagesOf).orEmpty().map { Intent().setComponent(ComponentName.unflattenFromString(it)) }
    context.openFirst(pages + appInfo(context))
}

fun appInfo(context: Context): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

fun Context.openFirst(pages: List<Intent>): Boolean = pages.any { page ->
    try {
        // Without CLEAR_TASK an open settings app may only come to the front, on whatever page it was.
        startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false // The maker keeps this page to itself.
    }
}

fun thisMaker(): Maker? = Maker.of(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty())
