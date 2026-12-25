package app.tappir

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import app.tappir.control.OwnWindows
import app.tappir.control.PhoneControl
import app.tappir.control.PhoneControlService
import app.tappir.shell.LiveDriver
import app.tappir.shell.LookAndDo
import app.tappir.shell.Parts
import app.tappir.shell.Shell
import app.tappir.shell.speaking
import app.tappir.core.contract.AppPorts
import app.tappir.core.contract.Brain
import app.tappir.core.contract.BrainSetup
import app.tappir.core.contract.DetailsStore
import app.tappir.core.contract.Lang
import app.tappir.core.contract.Move
import app.tappir.core.contract.PageInfo
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Risk
import app.tappir.core.contract.Screen
import app.tappir.core.contract.ScreenActions
import app.tappir.core.contract.SystemClock
import app.tappir.core.features.DetailsGate
import app.tappir.core.features.MyDetails
import app.tappir.core.features.PageNames
import app.tappir.core.features.PageSuggester
import app.tappir.core.features.PrivateBrain
import app.tappir.core.loop.AgentRunner
import app.tappir.core.model.ApiBrain
import app.tappir.core.model.BrainTester
import app.tappir.core.model.KnownBrains
import app.tappir.core.model.brainClient
import app.tappir.core.safety.DefaultGate
import app.tappir.core.safety.DefaultPolicy
import app.tappir.core.screen.DefaultScreenReader
import app.tappir.core.screen.JunkWindows
import app.tappir.core.screen.render
import app.tappir.core.shortcut.BuiltInShortcuts
import app.tappir.core.shortcut.FileShortcutStore
import app.tappir.core.shortcut.RecordedShortcutMaker
import app.tappir.core.shortcut.SavedRouteWalker
import app.tappir.core.shortcut.SharedShortcutFiles
import app.tappir.ui.App
import app.tappir.ui.PastTasks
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
            override fun lights() = shell.overlays.lights()
            override suspend fun <T> outOfTheWay(block: suspend () -> T) = shell.overlays.outOfTheWay(block)
        }
        val driver = LiveDriver(controlService, { it as PhoneControlService }, shell.overlays, shell.scope)
        val reader = DefaultScreenReader()
        val policy = DefaultPolicy(ownIds = setOf(app.packageName), ownNames = Lang.entries.map { app.speaking(it).getString(R.string.app_name) }.toSet())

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
