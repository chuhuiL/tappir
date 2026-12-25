package app.tappir.ui

import app.tappir.core.contract.Agent
import app.tappir.core.contract.AppPorts
import app.tappir.core.contract.Brain
import app.tappir.core.contract.BrainFailure
import app.tappir.core.contract.BrainSetup
import app.tappir.core.contract.DetailsStore
import app.tappir.core.contract.ImportCheck
import app.tappir.core.contract.Lang
import app.tappir.core.contract.Move
import app.tappir.core.contract.PageInfo
import app.tappir.core.contract.PhoneDriver
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Risk
import app.tappir.core.contract.SaveDraft
import app.tappir.core.contract.Settings
import app.tappir.core.contract.SettingsStore
import app.tappir.core.contract.SetupStep
import app.tappir.core.contract.SetupStepId
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.ShortcutStore
import app.tappir.core.contract.SystemClock
import app.tappir.core.contract.TextFiles
import app.tappir.core.features.DetailsGate
import app.tappir.core.features.MyDetails
import app.tappir.core.features.PageNames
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** What the iPhone brings along. Swift implements it: ios/App/Shell/PhoneHost.swift. */
interface IosHost {
    val driver: PhoneDriver
    val textFiles: TextFiles
    /** True once the phone can be controlled: paired, or the practice phone. */
    val ready: Boolean
    val chinese: Boolean
    /** The app must never operate its own screens. */
    val bundleId: String
    val appName: String
    fun hasKey(brainId: String): Boolean
    fun key(brainId: String): String?
    /** Null removes it. False when the Keychain refused. */
    fun putKey(brainId: String, key: String?): Boolean
    fun openSetup(step: SetupStepId)
    fun share(text: String, name: String)
    suspend fun pickText(): String?
}

/** Builds the app out of its parts. Kept for as long as the app lives. */
class IosShell(private val host: IosHost) {
    private val scope: CoroutineScope = MainScope()
    private val files = host.textFiles
    private val settings = IosSettings(files, host, scope)
    private val lang: StateFlow<Lang> = settings.settings
        .map { it.lang ?: phoneLang() }.stateIn(scope, SharingStarted.Eagerly, phoneLang())
    private val store = FileShortcutStore(files, builtIns = { BuiltInShortcuts.all(lang.value) })
    private val http = brainClient()
    private val details = MyDetails(files)

    val shortcuts: ShortcutStore get() = store
    private val policy = DefaultPolicy(setOf(host.bundleId), setOf(host.appName, "Tappir", "小貘"))
    private val runner = runner(scope, host.driver, files, store, policy, details, { settings.settings.value }, { lang.value }) { brain() }
    val agent: Agent get() = runner

    val ports: AppPorts = ports()
    /** What was done recently. The screens and Siri share it. */
    val past = PastTasks(runner, scope, files)

    init {
        scope.launch { details.load() }
        scope.launch { lang.collect { store.load() } }
    }

    /** The app came to the front: offer to go on with a task that was cut off. */
    fun cameToFront() = runner.offerUnfinished()

    private fun phoneLang() = if (host.chinese) Lang.Zh else Lang.En

    private fun brain(): Brain? {
        val now = settings.settings.value
        val setup = now.brains.firstOrNull { it.id == now.brainId } ?: return null
        if (setup.needsKey && !host.hasKey(setup.id)) return null
        return PrivateBrain(ApiBrain(setup, host.key(setup.id), http, ::render) { lang.value }, details.all::value)
    }

    private fun ports(): AppPorts = object : AppPorts {
        override val platform = Platform.IPhone
        override val lang = this@IosShell.lang
        override val agent: Agent = runner
        override val shortcuts: ShortcutStore = store
        override val details: DetailsStore = this@IosShell.details
        override val settings: SettingsStore = this@IosShell.settings
        override val setup: StateFlow<List<SetupStep>> = this@IosShell.settings.settings.combine(this@IosShell.settings.keys) { now, _ -> steps(now) }
            .stateIn(scope, SharingStarted.Eagerly, steps(this@IosShell.settings.settings.value))
        override fun openSetup(step: SetupStepId) = host.openSetup(step)
        override fun draft(): SaveDraft? = runner.draft()
        override fun share(shortcut: Shortcut) = host.share(sharedFiles.export(shortcut), shortcut.name)
        override suspend fun pickImport(): ImportCheck? = host.pickText()?.let { sharedFiles.check(it.take(SharedShortcutFiles.MOST_CHARS + 1), lang.value) }
        override fun pin(shortcut: Shortcut) = false
        override fun knownBrains(): List<BrainSetup> = KnownBrains.list(lang.value)
        override suspend fun testBrain(setup: BrainSetup, key: String?): BrainFailure? =
            BrainTester(http) { lang.value }.test(setup, key?.ifBlank { null } ?: host.key(setup.id))
    }

    private val sharedFiles get() = SharedShortcutFiles(policyRisk = { policy.risk(it) })

    private fun steps(now: Settings) = listOf(
        SetupStep(SetupStepId.Pairing, host.ready),
        SetupStep(SetupStepId.Brain, now.brains.any { it.id == now.brainId && (!it.needsKey || host.hasKey(it.id)) }),
    )

    companion object {
        /** The loop with a brain from Swift, for ios/Tests/LoopTests.swift. */
        fun loop(driver: PhoneDriver, brain: Brain, files: TextFiles): Agent =
            CoroutineScope(SupervisorJob() + Dispatchers.Default).let { scope ->
                runner(scope, driver, files, FileShortcutStore(files), DefaultPolicy(emptySet()), MyDetails(files), { Settings() }, { Lang.Zh }) { brain }
            }

        private fun runner(
            scope: CoroutineScope, driver: PhoneDriver, files: TextFiles, store: ShortcutStore, policy: DefaultPolicy, details: DetailsStore,
            settings: () -> Settings, lang: () -> Lang,
            brain: suspend () -> Brain?,
        ): AgentRunner {
            val reader = DefaultScreenReader()
            return AgentRunner(
                scope, { owner -> DetailsGate(DefaultGate(driver, reader, policy, owner, SystemClock), reader, details.all::value, brain) }, reader, brain,
                SavedRouteWalker(reader, closePopUp = { s -> JunkWindows.closeButton(s)?.let { Move.Tap(it.number, target = it.text) } }), store,
                RecordedShortcutMaker(), files, SystemClock, Platform.IPhone, settings, lang, driver::apps,
                pages = { if (details.all.value.isEmpty()) driver.pages() else driver.pages() + PageInfo(PageNames.FILL_DETAILS, risk = Risk.Edit) },
            ).also { driver.listen(it) }
        }
    }
}

/** settings.json, and the keys in the Keychain behind [host]. */
private class IosSettings(private val files: TextFiles, private val host: IosHost, scope: CoroutineScope) : SettingsStore {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val lock = Mutex()
    override val settings = MutableStateFlow(Settings())
    /** Grows whenever a key comes or goes. */
    val keys = MutableStateFlow(0)
    private val loaded = scope.launch {
        settings.value = files.read(FILE)?.let {
            try { json.decodeFromString(Settings.serializer(), it) } catch (_: SerializationException) { null }
        } ?: Settings()
    }

    override suspend fun update(change: (Settings) -> Settings) {
        loaded.join()
        lock.withLock {
            val next = change(settings.value)
            files.write(FILE, json.encodeToString(Settings.serializer(), next))
            val gone = settings.value.brains.map { it.id } - next.brains.map { it.id }.toSet()
            settings.value = next
            gone.forEach { host.putKey(it, null) }
        }
    }

    override suspend fun setKey(brainId: String, key: String?) {
        check(host.putKey(brainId, key)) { "The Keychain refused the key" }
        keys.value++
    }

    override fun hasKey(brainId: String) = host.hasKey(brainId)

    private companion object { const val FILE = "settings.json" }
}
