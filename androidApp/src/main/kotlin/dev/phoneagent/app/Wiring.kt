package dev.phoneagent.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.Composable
import dev.phoneagent.app.shell.LiveDriver
import dev.phoneagent.app.shell.LookAndDo
import dev.phoneagent.app.shell.Parts
import dev.phoneagent.app.shell.Shell
import dev.phoneagent.core.contract.AppPorts
import dev.phoneagent.ui.App
import kotlinx.coroutines.flow.StateFlow

/**
 * Where the parts of the app meet. Everything named Fake… and StandIn… is temporary: replace it here with the real
 * part, then delete Fakes.kt and the stand-in service in src/debug/AndroidManifest.xml. No other file has to change.
 */
object Wiring {
    /** The running accessibility service, null while it is off. */
    val controlService: StateFlow<AccessibilityService?> get() = StandInService.running

    fun controlComponent(context: Context) = ComponentName(context, StandInService::class.java)

    fun connect(shell: Shell): Parts {
        // The gate gets this driver and nothing else: it follows the service when it restarts and moves the pill away.
        val driver = LiveDriver(controlService, { FakeDriver(it, shell.overlays) }, shell.overlays, shell.scope)
        val gate = FakeGate(driver)
        val shortcuts = FakeShortcuts()
        return Parts(
            agent = FakeAgent(shell.scope, gate),
            shortcuts = shortcuts,
            details = FakeDetails(),
            shortcutFiles = FakeShortcutFiles,
            lookAndDo = LookAndDo(gate, FakeReader, FakeScreenActions, { FakeBrain }, { shell.lang.value }, shell::words),
            draft = { null },
            knownBrains = emptyList(),
            testBrain = { _, _ -> null },
        )
    }

    @Composable
    @Suppress("UNUSED_PARAMETER")
    fun Screens(ports: AppPorts) = App()
}
