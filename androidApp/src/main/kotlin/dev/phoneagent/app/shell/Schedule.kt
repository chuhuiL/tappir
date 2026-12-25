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

    /** When the app starts, and after an alarm, a restart, an update, or a change of clock or time zone. */
    suspend fun wake() {
        withTimeoutOrNull(5_000) { store.all.first { isRead(it) } }
        update(store.all.value, waited = true)
    }

    /**
     * Handles what is due and sets the next alarm. While the files are still being read, the store may be empty or hold
     * only the ready-made shortcuts. Then nothing is done, or the time that rang would be ticked off without its shortcut.
     */
    suspend fun update(all: List<Shortcut>, waited: Boolean = false) {
        val due = lock.withLock {
            val now = clock.nowMs()
            val armed = saved.getLong(ARMED, 0)
            val rang = armed in 1..now
            if (!waited && (all.isEmpty() || (rang && !isRead(all)))) return
            val due = if (rang) missed(all, armed, now, clock.zone()) else emptyList()
            arm(nextDue(all, now, clock.zone()), all)
            due
        }
        due.forEachIndexed { i, one -> if (i > 0 || !runNow(one)) notices.due(one.shortcut.id, one.shortcut.name, one.time.toString()) }
    }

    /** The shortcuts for which the alarm was set are all there. */
    private fun isRead(all: List<Shortcut>): Boolean =
        all.isNotEmpty() && all.map { it.id }.containsAll(saved.getStringSet(ARMED_FOR, null).orEmpty())

    private suspend fun runNow(due: Due): Boolean {
        if (!mayRun(due)) return false
        // "Not now" means no for today, not a notification on top.
        if (!overlays.announce(due.shortcut.name)) return true
        // During the notice the owner may have locked the phone, started something else or begun to type.
        if (!mayRun(due)) return false
        starter.run(due.shortcut.id, emptyMap())
        return true
    }

    private fun mayRun(due: Due): Boolean {
        val late = clock.nowMs() - due.atMs > LATE.inWholeMilliseconds
        val inUse = app.getSystemService(PowerManager::class.java).isInteractive && !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val asks = due.shortcut.blanks.any { it.usual.isBlank() }
        return !late && inUse && !asks && !agent.state.value.phase.working && overlays.canShow && !overlays.ownerIsBusy
    }

    private fun arm(atMs: Long?, all: List<Shortcut>) {
        val ring = PendingIntent.getBroadcast(app, 0, Intent(app, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val whose = if (atMs == null) emptySet() else missed(all, atMs, atMs, clock.zone()).map { it.shortcut.id }.toSet()
        saved.edit().putLong(ARMED, atMs ?: 0).putStringSet(ARMED_FOR, whose).apply()
        when {
            atMs == null -> alarms.cancel(ring)
            Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms() -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, ring)
            // Without the permission for exact alarms Android allows itself ten minutes.
            else -> alarms.setWindow(AlarmManager.RTC_WAKEUP, atMs, 10.minutes.inWholeMilliseconds, ring)
        }
    }

    private companion object {
        const val ARMED = "armed"
        const val ARMED_FOR = "armed-for"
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
        val waking = shell.scope.launch { shell.schedule.wake() }
        shell.scope.launch {
            // No longer than needed: until then every other broadcast to this app waits, the notification's Stop as well.
            withTimeoutOrNull(6_000) { waking.join() }
            done.finish()
        }
    }
}
