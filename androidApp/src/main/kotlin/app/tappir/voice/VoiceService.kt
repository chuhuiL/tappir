package app.tappir.voice

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import app.tappir.core.contract.Wake
import app.tappir.shell
import app.tappir.shell.Notices
import kotlinx.coroutines.launch

/**
 * Runs as long as the owner wants to be heard: it carries the notification that says so, with its Off button, and gives
 * the app the right to use the microphone while other apps are in front.
 */
class VoiceService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = true
        val voice = shell.voice
        val note = shell.notices.listeningNote(voice?.hearing?.value)
        // Always first: Android ends the app when a service promised a notification and did not show one.
        val microphone = voice != null && voice.allowed && begin(note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (!microphone) begin(note, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        if (voice == null || shell.settings.settings.value.wake == Wake.Off) stopSelf() else voice.serviceStarted(microphone)
        // After a crash the control service comes back by itself and starts this one again.
        return START_NOT_STICKY
    }

    private fun begin(note: Notification, type: Int): Boolean = try {
        startForeground(Notices.LISTENING, note, type)
        true
    } catch (e: SecurityException) {
        // From Android 14 on a microphone service has to start while the app can be seen, or at least be allowed to be.
        Log.w("VoiceService", "Not as a microphone service: ${e.javaClass.simpleName}")
        false
    } catch (e: IllegalStateException) {
        Log.w("VoiceService", "Not now: ${e.javaClass.simpleName}")
        false
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private var running = false

        /** Does nothing when it already runs as it should. */
        fun start(context: Context, again: Boolean = false) {
            if (running && !again) return
            try {
                context.startForegroundService(Intent(context, VoiceService::class.java))
            } catch (e: IllegalStateException) {
                if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
                context.shell.voice?.serviceStarted(microphone = false)
            }
        }

        fun stop(context: Context) {
            if (running) context.stopService(Intent(context, VoiceService::class.java))
        }
    }
}

/** "Turn off" in the notification. */
class VoiceOffReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val shell = context.shell
        val done = goAsync()
        shell.scope.launch {
            shell.settings.update { it.copy(wake = Wake.Off) }
            done.finish()
        }
    }
}
