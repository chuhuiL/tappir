package dev.phoneagent.ui

import dev.phoneagent.core.contract.Agent
import dev.phoneagent.core.contract.AppPorts
import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.DetailsStore
import dev.phoneagent.core.contract.ImportCheck
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.PhoneDriver
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.SaveDraft
import dev.phoneagent.core.contract.Settings
import dev.phoneagent.core.contract.SettingsStore
import dev.phoneagent.core.contract.SetupStep
import dev.phoneagent.core.contract.SetupStepId
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.ShortcutStore
import dev.phoneagent.core.contract.SystemClock
import dev.phoneagent.core.contract.TextFiles
import dev.phoneagent.core.features.DetailsGate
import dev.phoneagent.core.features.MyDetails
import dev.phoneagent.core.features.PageNames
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
    private val policy = DefaultPolicy(setOf(host.bundleId), setOf(host.appName))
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
