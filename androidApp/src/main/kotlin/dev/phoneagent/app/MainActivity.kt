package dev.phoneagent.app

import android.Manifest.permission.POST_NOTIFICATIONS
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.lifecycle.lifecycleScope
import dev.phoneagent.app.shell.assistedOwner
import dev.phoneagent.app.shell.madeByFinger
import dev.phoneagent.app.shell.working
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** The app's own screens. Every app can open it, so it never looks at the intent it was opened with. */
class MainActivity : ComponentActivity() {
    private val picker = registerForActivityResult(OpenDocument()) { shell.exchange.picked(it) }
    private var askedAt = 0L
    /** Android's dialog lies over this screen; the pill must not appear on top of it. */
    private var asking = false
    private val notifications = registerForActivityResult(RequestPermission()) { granted ->
        asking = false
        // After the second no Android answers at once and shows nothing. Then only the settings page helps.
        if (!granted && SystemClock.uptimeMillis() - askedAt < 400) shell.setup.openNotificationSettings()
        shell.setup.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Wiring.Screens(shell.ports) }
        lifecycleScope.launch {
            // Hands the phone over: the task starts from where the owner was, not from our own screen.
            shell.agent.state.distinctUntilChangedBy { it.phase.working }.drop(1).collect {
                if (it.phase.working && shell.controlOn && shell.overlays.ownScreen.value) moveTaskToBack(true)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Any file type: many file managers and chat apps don't know what a .json file is.
        shell.exchange.openPicker = { picker.launch(arrayOf("*/*")) }
        shell.setup.askNotifications = {
            if (Build.VERSION.SDK_INT >= 33) {
                askedAt = SystemClock.uptimeMillis()
                asking = true
                notifications.launch(POST_NOTIFICATIONS)
            }
        }
        shell.setup.refresh()
        shell.overlays.ownScreen.value = true
        shell.offerUnfinished()
    }

    override fun onPause() {
        if (!asking) shell.overlays.ownScreen.value = false
        super.onPause()
    }

    override fun onStop() {
        shell.overlays.ownScreen.value = false
        super.onStop()
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            shell.exchange.openPicker = null
            shell.setup.askNotifications = null
        }
        super.onDestroy()
    }

    /** While a question is open, only the owner's own finger counts here as well. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val asked = shell.agent.state.value.let { it.question != null || it.openQuestion != null || it.handOver != null }
        if (asked && !madeByFinger(event.deviceId, event.flags) && !assistedOwner()) return true
        return super.dispatchTouchEvent(event)
    }
}
