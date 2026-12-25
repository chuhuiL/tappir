package dev.phoneagent.app.shell

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import dev.phoneagent.app.shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/** Lives exactly as long as a task runs: keeps the phone from ending the app halfway and carries the notification with Stop. */
class TaskService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val shell = shell
        val notification = shell.notices.working(shell.agent.state.value)
        // Always first: Android ends the app when a service promised a notification and did not show one.
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notices.TASK, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(Notices.TASK, notification)
        if (!watching) {
            watching = true
            scope.launch {
                shell.agent.state.takeWhile { it.phase.working }.distinctUntilChangedBy { it.phase to it.now }.collect {
                    getSystemService(NotificationManager::class.java).notify(Notices.TASK, shell.notices.working(it))
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        // A task that died with the app is not started again behind the owner's back.
        return START_NOT_STICKY
    }

    override fun onDestroy() = scope.cancel()

    companion object {
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, TaskService::class.java))
            } catch (e: IllegalStateException) {
                // Not allowed from the background. The task goes on: the accessibility service keeps the app alive as well.
                if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
                Log.w("TaskService", "Runs without a notification", e)
            }
        }
    }
}
