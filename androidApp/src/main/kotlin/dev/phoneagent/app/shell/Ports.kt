package dev.phoneagent.app.shell

import dev.phoneagent.app.R
import dev.phoneagent.core.contract.Agent
import dev.phoneagent.core.contract.AppPorts
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.DetailsStore
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.SaveDraft
import dev.phoneagent.core.contract.SetupStepId
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutFiles
import dev.phoneagent.core.contract.ShortcutStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the other parts of the app deliver to the shell. Built in Wiring.kt. */
class Parts(
    val agent: Agent,
    val shortcuts: ShortcutStore,
    val details: DetailsStore,
    val shortcutFiles: ShortcutFiles,
    val lookAndDo: LookAndDo,
    /** From the task that just finished. */
    val draft: () -> SaveDraft?,
    /** In the language that is chosen now. */
    val knownBrains: () -> List<BrainSetup>,
    val testBrain: suspend (BrainSetup, key: String?) -> BrainFailure?,
    /** The app came to the front: ask whether to go on with a task that a crash or a lock cut off. */
    val offerUnfinished: () -> Unit = {},
)

/** The app as the shared screens see it. */
class Ports(private val shell: Shell, private val parts: Parts) : AppPorts {
    override val platform = Platform.Android
    override val lang = shell.lang
    override val agent = parts.agent
    override val shortcuts = parts.shortcuts
    override val details = parts.details
    override val settings = shell.settings
    override val setup get() = shell.setup.steps

    override fun openSetup(step: SetupStepId) = shell.setup.open(step)
    override fun draft() = parts.draft()
    override fun share(shortcut: Shortcut) = shell.exchange.share(shortcut)
    override suspend fun pickImport() = shell.exchange.pickImport()
    override fun pin(shortcut: Shortcut) = shell.icons.pin(shortcut)
    override fun knownBrains() = parts.knownBrains()

    override suspend fun testBrain(setup: BrainSetup, key: String?): BrainFailure? {
        if (!safeToSendKey(setup.baseUrl)) return BrainFailure(BrainFailure.Kind.Other, shell.words(R.string.shell_needs_https))
        // Without a new key the saved one is tested. The screens never see it.
        return parts.testBrain(setup, key?.ifBlank { null } ?: withContext(Dispatchers.IO) { shell.settings.keyFor(setup) })
    }
}
