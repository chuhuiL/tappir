package dev.phoneagent.app.shell

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import dev.phoneagent.app.shell
import dev.phoneagent.core.contract.Agent
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutStore
import dev.phoneagent.core.contract.SystemClock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shortcuts at a time of day. One alarm is set, for the next one due. When it rings and the phone is unlocked and in use,
 * the shortcut runs after a short notice; otherwise a notification waits for the owner. Nothing ever runs on a locked phone.
 */
class Schedule(
    private val app: Context,
    private val agent: Agent,
    private val store: ShortcutStore,
    private val starter: Starter,
    private val overlays: Overlays,
    private val notices: Notices,
    private val clock: Clock = SystemClock,
) {
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val saved = app.getSharedPreferences("schedule", Context.MODE_PRIVATE)
    private val lock = Mutex()

    /** After an alarm, a restart, an update, or a change of clock or time zone. */
    suspend fun wake() {
        withTimeoutOrNull(5_000) { store.all.first { it.isNotEmpty() } }
        update(store.all.value)
    }

    /** Handles what is due and sets the next alarm. */
    suspend fun update(all: List<Shortcut>) {
        // While the files are still being read there is nothing to plan, and nothing to cancel either.
        if (all.isEmpty()) return
        val due = lock.withLock {
            val now = clock.nowMs()
            val armed = saved.getLong(ARMED, 0)
            val due = if (armed in 1..now) missed(all, armed, now, clock.zone()) else emptyList()
            arm(nextDue(all, now, clock.zone()))
            due
        }
        due.forEachIndexed { i, one -> if (i > 0 || !runNow(one)) notices.due(one.shortcut.id, one.shortcut.name, one.time.toString()) }
    }

    private suspend fun runNow(due: Due): Boolean {
        val late = clock.nowMs() - due.atMs > LATE.inWholeMilliseconds
        val inUse = app.getSystemService(PowerManager::class.java).isInteractive && !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val asks = due.shortcut.blanks.any { it.ask && it.usual.isEmpty() }
        if (late || !inUse || asks || agent.state.value.phase.working) return false
        if (!overlays.canShow) return false
        // "Not now" means no for today, not a notification on top.
        if (overlays.announce(due.shortcut.name)) starter.run(due.shortcut.id, emptyMap())
        return true
    }

    private fun arm(atMs: Long?) {
        val ring = PendingIntent.getBroadcast(app, 0, Intent(app, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        saved.edit().putLong(ARMED, atMs ?: 0).apply()
        when {
            atMs == null -> alarms.cancel(ring)
            Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms() -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, ring)
            // Without the "alarms and reminders" switch Android allows itself ten minutes.
            else -> alarms.setWindow(AlarmManager.RTC_WAKEUP, atMs, 10.minutes.inWholeMilliseconds, ring)
        }
    }

    private companion object {
        const val ARMED = "armed"
        /** A phone that slept through the time must not start an old task the moment it is unlocked. */
        val LATE = 15.minutes
    }
}

/** Our own alarm, and the system messages after which alarms have to be set again. Not exported. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val shell = context.shell
        val done = goAsync()
        // The notice before a run may outlast the time a receiver has; it goes on in the app's own scope.
        shell.scope.launch { shell.schedule.wake() }
        shell.scope.launch {
            delay(6_000)
            done.finish()
        }
    }
}
