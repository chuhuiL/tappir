// Parts from OpenPhoneUse, app/src/main/java/com/phoneuse/service/PhoneUseAccessibilityService.kt, revision c178889af0, MIT. Changed.
package dev.phoneagent.app.control

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import dev.phoneagent.app.R
import dev.phoneagent.core.contract.Approved
import dev.phoneagent.core.contract.PhoneDriver
import dev.phoneagent.core.contract.PhoneListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** What the owner switches on under Accessibility. Get it from [PhoneControl.instance]. */
class PhoneControlService : AccessibilityService(), PhoneDriver {
    private val phone by lazy { AndroidPhone(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var on = false

    override val platform get() = phone.platform
    override suspend fun look(withPicture: Boolean) = phone.look(withPicture)
    override suspend fun act(approved: Approved) = phone.act(approved)
    override suspend fun awaitRest(quietMs: Long, limitMs: Long) = phone.awaitRest(quietMs, limitMs)
    override fun stop() = phone.stop()
    override fun apps() = phone.apps()
    override fun pages() = phone.pages()
    override fun listen(listener: PhoneListener?) = phone.listen(listener)

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            phone.stop()
            phone.listener?.phoneLocked()
        }
    }

    private val appsChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshApps()
    }

    override fun onServiceConnected() {
        if (!on) {
            on = true
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
            registerReceiver(
                appsChanged,
                IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addDataScheme("package")
                },
            )
            registerReceiver(appsChanged, IntentFilter(Intent.ACTION_LOCALE_CHANGED))
            refreshApps()
        }
        phone.fingers.attach()
        ignoreNoise()
        PhoneControl.connect(this)
    }

    /** Looking up every name takes a while, so it is done before anybody asks. */
    private fun refreshApps() {
        scope.launch { phone.installed.refresh() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val type = event.eventType
        if (type == RestWatch.WINDOWS_CHANGED || type == RestWatch.STATE_CHANGED) ignoreNoise()
        if (event.packageName?.toString() == packageName) return
        phone.rest.event(type, event.windowId, event.className?.toString().orEmpty())
    }

    /** The clock in the status bar and the keyboard's suggestions say nothing about the page. */
    private fun ignoreNoise() {
        val screen = resources.displayMetrics.let { it.widthPixels.toLong() * it.heightPixels }
        phone.rest.ignored = windows.filter { w ->
            val r = Rect().also(w::getBoundsInScreen)
            when (w.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> false
                AccessibilityWindowInfo.TYPE_SYSTEM -> r.width().toLong() * r.height() * 4 < screen
                else -> true
            }
        }.map { it.id }.toSet()
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        end()
        return false
    }

    override fun onDestroy() {
        end()
        scope.cancel()
        super.onDestroy()
    }

    private fun end() {
        if (!on) return
        on = false
        phone.stop()
        phone.fingers.detach()
        unregisterReceiver(screenOff)
        unregisterReceiver(appsChanged)
        PhoneControl.disconnect(this)
        phone.listener?.controlLost(getString(R.string.control_lost))
    }
}
