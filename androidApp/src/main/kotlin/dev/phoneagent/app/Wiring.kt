package dev.phoneagent.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import dev.phoneagent.app.control.OwnWindows
import dev.phoneagent.app.control.PhoneControl
import dev.phoneagent.app.control.PhoneControlService
import dev.phoneagent.app.shell.LiveDriver
import dev.phoneagent.app.shell.LookAndDo
import dev.phoneagent.app.shell.Parts
import dev.phoneagent.app.shell.Shell
import dev.phoneagent.core.contract.AppPorts
import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.DetailsStore
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenActions
import dev.phoneagent.core.contract.SystemClock
import dev.phoneagent.core.features.DetailsGate
import dev.phoneagent.core.features.MyDetails
import dev.phoneagent.core.features.PageNames
import dev.phoneagent.core.features.PageSuggester
import dev.phoneagent.core.features.PrivateBrain
import dev.phoneagent.core.loop.AgentRunner
import dev.phoneagent.core.model.ApiBrain
import dev.phoneagent.core.model.BrainTester
import dev.phoneagent.core.model.KnownBrains
import dev.phoneagent.core.model.brainClient
import dev.phoneagent.core.safety.DefaultGate
import dev.phoneagent.core.safety.DefaultPolicy
import dev.phoneagent.core.screen.DefaultScreenReader
import dev.phoneagent.core.screen.JunkWindows
import dev.phoneagent.core.screen.render
import dev.phoneagent.core.shortcut.BuiltInShortcuts
import dev.phoneagent.core.shortcut.FileShortcutStore
import dev.phoneagent.core.shortcut.RecordedShortcutMaker
import dev.phoneagent.core.shortcut.SavedRouteWalker
import dev.phoneagent.core.shortcut.SharedShortcutFiles
import dev.phoneagent.ui.App
import dev.phoneagent.ui.PastTasks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the parts of the app meet. Everything is made here, once. */
object Wiring {
    /** The running accessibility service, null while it is off. */
    val controlService: StateFlow<AccessibilityService?> get() = PhoneControl.running

    private lateinit var past: PastTasks

    fun controlComponent(context: Context) = ComponentName(context, PhoneControlService::class.java)

    fun connect(shell: Shell): Parts {
        val app = shell.app
        // Reading a page and thinking about it would make the pill stutter on the main thread.
        val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val lang = { shell.lang.value }

        PhoneControl.ownWindows = object : OwnWindows {
            override fun areas() = shell.overlays.areas()
            override suspend fun <T> outOfTheWay(block: suspend () -> T) = shell.overlays.outOfTheWay(block)
        }
        val driver = LiveDriver(controlService, { it as PhoneControlService }, shell.overlays, shell.scope)
        val reader = DefaultScreenReader()
        val policy = DefaultPolicy(ownIds = setOf(app.packageName), ownNames = setOf(app.getString(R.string.app_name)))

        val shortcuts = FileShortcutStore(shell.files, builtIns = { BuiltInShortcuts.all(lang()) })
        val details = MyDetails(shell.files)
        work.launch { details.load() }
        work.launch { shell.lang.collect { shortcuts.load() } }

        val brains = Brains(shell, details)
        val agent = AgentRunner(
            scope = work,
            gate = { owner -> DetailsGate(DefaultGate(driver, reader, policy, owner, SystemClock), reader, details.all::value) { withContext(Dispatchers.IO) { brains.now() } } },
            reader = reader,
            brain = { withContext(Dispatchers.IO) { brains.now() } },
            walker = SavedRouteWalker(reader, closePopUp = { s -> JunkWindows.closeButton(s)?.let { Move.Tap(it.number, target = it.text) } }),
            shortcuts = shortcuts,
            maker = RecordedShortcutMaker(),
            files = shell.files,
            clock = SystemClock,
            platform = Platform.Android,
            settings = { shell.settings.settings.value },
            lang = lang,
            apps = driver::apps,
            pages = { if (details.all.value.isEmpty()) driver.pages() else driver.pages() + PageInfo(PageNames.FILL_DETAILS, risk = Risk.Edit) },
            appVersion = { id -> versionOf(app, id) },
            hints = AppHints::of,
        )
        driver.listen(agent)
        past = PastTasks(agent, shell.scope, shell.files)

        val suggester = PageSuggester(SystemClock)
        val offered = object : ScreenActions {
            /** Only pages that this phone can open. */
            override suspend fun suggest(screen: Screen, brain: Brain, lang: Lang) =
                driver.pages().map { it.name }.toSet().let { here -> suggester.suggest(screen, brain, lang).filter { it.open.name in here } }
        }
        return Parts(
            agent = agent,
            shortcuts = shortcuts,
            details = details,
            shortcutFiles = SharedShortcutFiles(policyRisk = { policy.risk(it) }),
            lookAndDo = LookAndDo(agent.gate, reader, offered, brains::now, lang, shell::words),
            draft = agent::draft,
            knownBrains = { KnownBrains.list(lang()) },
            testBrain = { setup, key -> BrainTester(brains.http, lang).test(setup, key) },
            offerUnfinished = agent::offerUnfinished,
        )
    }

    private fun versionOf(context: Context, id: String): String = try {
        context.packageManager.getPackageInfo(id, 0).versionName.orEmpty()
    } catch (_: PackageManager.NameNotFoundException) {
        ""
    }

    @Composable
    fun Screens(ports: AppPorts) = App(ports, past)
}

/** The chosen model. Kept between steps, because a brain remembers what it was billed for. */
private class Brains(private val shell: Shell, private val details: DetailsStore) {
    val http = brainClient()
    private var last: Triple<BrainSetup, String?, Brain>? = null

    @Synchronized
    fun now(): Brain? {
        val settings = shell.settings.settings.value
        val setup = settings.brains.firstOrNull { it.id == settings.brainId } ?: return null
        val key = shell.settings.keyFor(setup)
        if (setup.needsKey && key == null) return null
        last?.let { (s, k, brain) -> if (s == setup && k == key) return brain }
        val brain = PrivateBrain(ApiBrain(setup, key, http, ::render) { shell.lang.value }, details.all::value)
        return brain.also { last = Triple(setup, key, it) }
    }
}
