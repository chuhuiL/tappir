package dev.phoneagent.app.shell

import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.phoneagent.app.MainActivity
import dev.phoneagent.app.R
import dev.phoneagent.core.contract.Agent
import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A blank that is never asked for and has no usual value has to be asked for as well: there is nothing to use. */
val Blank.asked: Boolean get() = ask || usual.isBlank()

/**
 * The one way in for the pill, the tile, icons, the schedule and the share sheet. It is called by code in this app only:
 * nothing that another app can reach (an exported activity, a link, a broadcast) may call it without a press by the owner.
 */
class Starter(
    private val app: Context,
    private val agent: Agent,
    private val shortcuts: ShortcutStore,
    private val controlOn: () -> Boolean,
    private val latest: () -> List<Shortcut>,
    private val lang: () -> Lang,
) {
    fun newest(): List<Shortcut> = latest()

    fun say(said: String) {
        if (ready()) agent.start(said)
    }

    /** Asks for missing blanks first. */
    fun run(id: String) {
        val shortcut = shortcuts.get(id) ?: return tell(R.string.shell_gone)
        if (shortcut.blanks.any { it.asked }) app.startActivity(AskActivity.forShortcut(app, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else run(id, emptyMap())
    }

    fun run(id: String, values: Map<String, String>) {
        if (ready()) agent.runShortcut(id, values)
    }

    /** After a cold start the saved shortcuts may still be on their way from the disk. */
    suspend fun find(id: String): Shortcut? =
        withTimeoutOrNull(3_000) { shortcuts.all.first { all -> all.any { it.id == id } } }?.first { it.id == id }

    fun openApp() {
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun tell(words: Int) = Toast.makeText(app, app.speaking(lang()).getString(words), Toast.LENGTH_LONG).show()

    private fun ready(): Boolean {
        if (controlOn()) return true
        tell(R.string.shell_control_off)
        openApp()
        return false
    }
}
