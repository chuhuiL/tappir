package dev.phoneagent.app.shell

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile as SystemTile
import android.service.quicksettings.TileService
import dev.phoneagent.app.R
import dev.phoneagent.app.Wiring
import dev.phoneagent.app.shell
import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.Trigger
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The tile in quick settings. While a task runs it is Stop. Otherwise it runs the shortcut that was given to it,
 * or asks what to do. Only the system may bind to it.
 */
class Tile : TileService() {
    private var watching: Job? = null

    private val mine get() = shell.shortcuts.all.value.lastOrNull { Trigger.Tile in it.triggers }

    override fun onStartListening() {
        watching?.cancel()
        // After a cold start the shortcuts come a moment later than the first state.
        watching = shell.scope.launch { combine(shell.agent.state, shell.shortcuts.all) { state, _ -> state }.collect { show(it) } }
    }

    override fun onStopListening() {
        watching?.cancel()
    }

    private fun show(state: AgentState) {
        val tile = qsTile ?: return
        val shortcut = mine
        tile.state = if (state.phase.working) SystemTile.STATE_ACTIVE else SystemTile.STATE_INACTIVE
        tile.label = shortcut?.name ?: getString(R.string.app_name)
        tile.subtitle = when {
            state.phase.working -> shell.words(R.string.shell_tile_stop)
            shortcut != null -> shell.words(R.string.shell_tile_run)
            else -> shell.words(R.string.shell_ask_title)
        }
        tile.updateTile()
    }

    override fun onClick() {
        when {
            shell.agent.state.value.phase.working -> shell.agent.stop()
            isLocked -> unlockAndRun(::go)
            else -> go()
        }
    }

    private fun go() {
        val shortcut = mine
        val service = Wiring.controlService.value
        if (service != null && Build.VERSION.SDK_INT >= 31) {
            // Keeps the app that was in front in front.
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            if (shortcut != null) shell.starter.run(shortcut.id) else shell.overlays.openAsk()
        } else {
            open(if (shortcut != null) AskActivity.forShortcut(this, shortcut.id) else Intent(this, AskActivity::class.java))
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // The new form needs Android 14.
    private fun open(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }
}
