package app.tappir.shell

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.app.StatusBarManager
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock as UpTime
import app.tappir.R
import app.tappir.Wiring
import app.tappir.core.contract.Agent
import app.tappir.core.contract.Lang
import app.tappir.core.contract.Phase
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.SystemClock
import app.tappir.core.contract.Trigger
import app.tappir.voice.Voice
import app.tappir.voice.speechEngine
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Creates every part of the app once and connects them. Lives as long as the process. */
class Shell(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val files = FolderFiles(File(app.filesDir, "text"))
    val settings = PhoneSettings(files, Keys(app))

    private val phoneLang = MutableStateFlow(readPhoneLang())
    /** The language chosen in the app, or that of the phone. */
    val lang: StateFlow<Lang> = combine(settings.settings, phoneLang) { s, phone -> s.lang ?: phone }
        .stateIn(scope, SharingStarted.Eagerly, settings.settings.value.lang ?: phoneLang.value)

    val overlays = Overlays(app, Wiring.controlService, lang, settings.settings, scope)
    private val parts = Wiring.connect(this)
    val agent: Agent = parts.agent
    val lookAndDo = parts.lookAndDo
    val shortcuts = parts.shortcuts
    val offerUnfinished = parts.offerUnfinished

    val notices = Notices(app) { lang.value }
    val icons = HomeIcons(app) { lang.value }
    val starter = Starter(app, agent, shortcuts, { controlOn }, { icons.newest() }, { lang.value })
    val schedule = Schedule(app, agent, shortcuts, starter, overlays, notices)
    val exchange = FileExchange(app, scope, parts.shortcutFiles) { lang.value }
    val setup = Setup(app, Wiring.controlComponent(app), { controlOn }, { settings.settings.value }, settings::hasKey, { lang.value })
    /** Null in a build without the voice models. */
    val voice: Voice? = speechEngine(app)?.let { Voice(app, it, settings, scope, agent, starter, overlays, notices) { controlOn } }
    val ports = Ports(this, parts)

    val controlOn: Boolean get() = Wiring.controlService.value != null

    val hand = OwnerHand()
    fun ownerIsThere(): Boolean = hand.isThere(UpTime.uptimeMillis()) || app.assistedOwner()

    fun words(id: Int): String = app.speaking(lang.value).getString(id)

    /** After the constructor, because everything here looks at the finished object. */
    fun start() {
        overlays.connect(agent, starter, lookAndDo, voice)
        voice?.start(Wiring.controlService)
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                phoneLang.value = readPhoneLang()
                overlays.rebuild()
            }
            @Deprecated("Required by the interface")
            override fun onLowMemory() = Unit
        })
        scope.launch {
            Wiring.controlService.collect {
                setup.refresh()
                noticeQuestion() // The card went away together with the service.
            }
        }
        scope.launch { merge(settings.settings, settings.keyChanges).collect { setup.refresh() } }
        scope.launch { shortcuts.all.collect { shortcutsChanged(it) } }
        scope.launch { schedule.wake() }
        scope.launch { agent.state.distinctUntilChangedBy { it.phase }.collect { phaseChanged(it.phase) } }
        scope.launch { combine(agent.state, Wiring.controlService) { s, service -> service to s.phase.handsOn }.distinctUntilChanged().collect { (service, on) -> keyboard(service, on) } }
    }

    private fun shortcutsChanged(all: List<Shortcut>) {
        val before = known
        known = all
        icons.update(all, SystemClock.nowMs())
        scope.launch { schedule.update(all) }
        // The owner just gave a shortcut to the tile: offer to put the tile where it can be seen.
        val had = before?.any { Trigger.Tile in it.triggers } ?: return
        if (!had && all.any { Trigger.Tile in it.triggers }) offerTile()
    }

    private var known: List<Shortcut>? = null
    private var worked = false

    private fun phaseChanged(phase: Phase) {
        if (phase.working && !worked) TaskService.start(app)
        val state = agent.state.value
        noticeQuestion()
        // The pill shows the result, unless it can't be seen.
        if (phase == Phase.Finished && worked && !overlays.ownScreen.value && (!overlays.canShow || overlays.locked)) notices.result(state)
        worked = phase.working
    }

    /**
     * We type without the keyboard. When it slides up a second after a page has opened, it covers the very row that was
     * just chosen. The owner gets it back with every question, and Android brings it back when the service ends.
     */
    private fun keyboard(service: AccessibilityService?, handsOn: Boolean) {
        service?.softKeyboardController?.showMode = if (handsOn) AccessibilityService.SHOW_MODE_HIDDEN else AccessibilityService.SHOW_MODE_AUTO
    }

    /** A notification takes the place of the card when that can't be shown. */
    private fun noticeQuestion() {
        val state = agent.state.value
        val needsOwner = state.phase == Phase.Asking || state.phase == Phase.HandedOver
        if (needsOwner && !overlays.canShow && !overlays.ownScreen.value) notices.question(state) else notices.clearQuestion()
    }

    private fun offerTile() {
        if (Build.VERSION.SDK_INT < 33 || !overlays.ownScreen.value) return
        app.getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(app, Tile::class.java), app.getString(R.string.app_name), Icon.createWithResource(app, R.drawable.shell_ic_mark), {}, {},
        )
    }

    private fun readPhoneLang() = if (Resources.getSystem().configuration.locales[0].language == "zh") Lang.Zh else Lang.En
}
