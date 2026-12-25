package dev.phoneagent.app.shell

import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as Phone
import android.widget.Toast
import dev.phoneagent.app.R
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Settings
import dev.phoneagent.core.contract.SetupStep
import dev.phoneagent.core.contract.SetupStepId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What still has to be switched on, and the way to each switch. */
class Setup(
    private val app: Context,
    private val controlService: ComponentName,
    private val controlOn: () -> Boolean,
    private val settings: () -> Settings,
    private val hasKey: (String) -> Boolean,
    private val lang: () -> Lang,
) {
    /** The activity in front can show Android's own dialog. */
    var askNotifications: (() -> Unit)? = null

    private val state = MutableStateFlow(look())
    val steps = state.asStateFlow()

    private var triedControl = false

    /** Nothing tells us when these change, so call it whenever the owner comes back. */
    fun refresh() { state.value = look() }

    private fun look() = listOf(
        SetupStep(SetupStepId.Brain, done = settings().let { s -> s.brains.firstOrNull { it.id == s.brainId }?.let { !it.needsKey || hasKey(it.id) } ?: false }),
        SetupStep(SetupStepId.Control, done = controlOn()),
        SetupStep(SetupStepId.Notifications, done = app.getSystemService(NotificationManager::class.java).areNotificationsEnabled(), needed = false),
        SetupStep(SetupStepId.Background, done = unrestricted(), needed = false),
    )

    fun open(step: SetupStepId) {
        when (step) {
            SetupStepId.Control -> openControl()
            SetupStepId.Notifications -> openNotifications()
            SetupStepId.Background -> openBackground()
            // Both belong to the screens of the app itself; pairing exists on the iPhone only.
            SetupStepId.Brain, SetupStepId.Pairing -> Unit
        }
    }

    /**
     * Android refuses the accessibility switch at first when the app was installed from a downloaded file. Only after that
     * refusal does "Allow restricted settings" appear on the app's info page. So the second try leads there.
     */
    private fun openControl() {
        if (triedControl && !controlOn() && installedFromFile()) {
            hint(R.string.shell_restricted)
            app.openFirst(listOf(appInfo(app)))
            return
        }
        triedControl = true
        hint(R.string.shell_find_switch)
        val name = controlService.flattenToString()
        app.openFirst(
            listOf(
                Intent(Phone.ACTION_ACCESSIBILITY_SETTINGS)
                    // Scrolls to our row and lights it up where the settings app knows how; ignored elsewhere.
                    .putExtra(":settings:fragment_args_key", name)
                    .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", name) }),
            ),
        )
    }

    private fun installedFromFile(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val source = app.packageManager.getInstallSourceInfo(app.packageName).packageSource
        return source == PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE || source == PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE
    }

    private fun openNotifications() {
        val ask = askNotifications
        val granted = Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (ask != null && !granted) ask() else openNotificationSettings()
    }

    /** Also after Android stopped showing its dialog because the owner said no twice. */
    fun openNotificationSettings() {
        app.openFirst(listOf(Intent(Phone.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Phone.EXTRA_APP_PACKAGE, app.packageName), appInfo(app)))
    }

    @SuppressLint("BatteryLife") // The app acts for the owner while other apps are in front; that is its whole purpose.
    private fun openBackground() {
        val maker = thisMaker()
        val own = Intent(Phone.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", app.packageName, null))
        if (!unrestricted() && app.openFirst(listOf(own))) return
        maker?.let { hint(it.hint) }
        openKeepAlive(app, maker)
    }

    private fun unrestricted() = app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)

    private fun hint(words: Int) = Toast.makeText(app, app.speaking(lang()).getString(words), Toast.LENGTH_LONG).show()
}
