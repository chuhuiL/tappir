package app.tappir.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.AppPorts
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.ImportCheck
import app.tappir.core.contract.Lang
import app.tappir.core.contract.Origin
import app.tappir.core.contract.Phase
import app.tappir.core.contract.Platform
import app.tappir.core.contract.SetupStepId
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.Trigger
import app.tappir.core.contract.Wake
import app.tappir.ui.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * The whole app. [past] keeps the recent tasks and the running time; pass one that lives as long as the process,
 * or both are forgotten with the window.
 */
@Composable
fun App(ports: AppPorts, past: PastTasks = rememberPastTasks(ports)) = AppScreens(ports, past, isSystemInDarkTheme(), FontFamily.Default)

@Composable
private fun rememberPastTasks(ports: AppPorts): PastTasks {
    val scope = rememberCoroutineScope()
    return remember(ports) { PastTasks(ports.agent, scope) }
}

@Composable
internal fun AppScreens(ports: AppPorts, past: PastTasks, dark: Boolean, font: FontFamily) {
    val lang by ports.lang.collectAsState()
    val settings by ports.settings.settings.collectAsState()
    LaunchedEffect(Unit) { GlassCare.tryOut() }
    AppTheme(lang, dark, font, chosen = settings.lang != null) { CompositionLocalProvider(LocalNotices provides remember { Notices() }) { Scenes(ports, past) } }
}

/** What fills the window. The agent and the first run come before anything the owner has opened. */
private sealed interface Scene {
    data object FirstRun : Scene
    data object Running : Scene
    data object Finished : Scene
    data object Saving : Scene
    data object Home : Scene
    data object Settings : Scene
    data object Brain : Scene
    data object Details : Scene
    data class Open(val id: String) : Scene
    data class Edit(val id: String) : Scene
    data class Import(val check: ImportCheck.Ok) : Scene
}

/** Survives a rotation. A half-checked import does not: it has to be opened again. */
private val pathSaver = listSaver<SnapshotStateList<Scene>, String>(
    save = { path ->
        path.takeWhile { it !is Scene.Import }.map {
            when (it) {
                Scene.Settings -> "settings"
                Scene.Brain -> "brain"
                Scene.Details -> "details"
                is Scene.Open -> "open:${it.id}"
                is Scene.Edit -> "edit:${it.id}"
                else -> "home"
            }
        }
    },
    restore = { names ->
        mutableStateListOf<Scene>().apply {
            for (name in names) add(
                when {
                    name == "settings" -> Scene.Settings
                    name == "brain" -> Scene.Brain
                    name == "details" -> Scene.Details
                    name.startsWith("open:") -> Scene.Open(name.drop(5))
                    name.startsWith("edit:") -> Scene.Edit(name.drop(5))
                    else -> Scene.Home
                },
            )
        }
    },
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Scenes(ports: AppPorts, past: PastTasks) {
    val state by ports.agent.state.collectAsState()
    val settings by ports.settings.settings.collectAsState()
    val setup by ports.setup.collectAsState()
    val shortcuts by ports.shortcuts.all.collectAsState()
    val details by ports.details.all.collectAsState()
    val pastTasks by past.all.collectAsState()
    val began by past.beganAtMs.collectAsState()
    val voice = ports.voice
    val hearing by remember(voice) { voice?.hearing ?: MutableStateFlow(Hearing.Off) }.collectAsState()
    val notices = LocalNotices.current
    val scope = rememberCoroutineScope()

    val path = rememberSaveable(saver = pathSaver) { mutableStateListOf(Scene.Home) }
    var said by rememberSaveable { mutableStateOf("") }
    var saving by rememberSaveable { mutableStateOf(false) }

    // What was started here last, so that "do it again" repeats the shortcut and not only its words.
    var lastRun by remember { mutableStateOf<LastRun?>(null) }

    fun open(scene: Scene) {
        // A finished task covers everything else until it is put away.
        if (state.phase == Phase.Finished) ports.agent.dismiss()
        path.add(scene)
    }
    fun back() { if (path.size > 1) path.removeAt(path.lastIndex) }
    fun home() { while (path.size > 1) path.removeAt(path.lastIndex) }
    fun store(onFail: () -> Unit = {}, work: suspend () -> Unit) = scope.store(notices, onFail, work)
    fun say(text: String, action: String? = null, onAction: () -> Unit = {}) = notices.show(Notice(text, action, onAction))

    val brain = settings.brains.firstOrNull { it.id == settings.brainId }
    val toDo = setup.filter { it.needed && !it.done }.map { it.id }
    val missing = toDo.firstOrNull()
    fun fix(step: SetupStepId) = if (step == SetupStepId.Brain) open(Scene.Brain) else ports.openSetup(step)
    fun start(text: String) {
        when {
            missing != null -> fix(missing)
            brain == null -> open(Scene.Brain)
            else -> { said = ""; home(); lastRun = null; ports.agent.start(text) }
        }
    }
    fun speak() {
        when {
            missing != null -> fix(missing)
            brain == null -> open(Scene.Brain)
            else -> voice?.listen()
        }
    }
    fun run(shortcut: Shortcut, values: Map<String, String>) {
        // A saved route may do without a model, never without the rest.
        val first = toDo.firstOrNull { it != SetupStepId.Brain }
        if (first != null) return fix(first)
        home()
        ports.agent.runShortcut(shortcut.id, values)
        lastRun = LastRun(shortcut, values, ports.agent.state.value.taskId)
    }
    fun again() {
        // Tasks also start outside the app. Then the words are all there is to repeat.
        val run = lastRun?.takeIf { it.taskId != null && it.taskId == state.taskId || it.words == state.said } ?: return start(state.said)
        run(run.shortcut, run.values)
    }

    /** Saves it, and takes the icon back out when the home screen did not accept it. Null when all went well. */
    suspend fun keep(shortcut: Shortcut, before: Shortcut?): String? {
        ports.shortcuts.save(shortcut)
        val newIcon = Trigger.Icon in shortcut.triggers && before?.triggers?.contains(Trigger.Icon) != true
        if (!newIcon || ports.platform != Platform.Android || ports.pin(shortcut)) return null
        ports.shortcuts.save(shortcut.copy(triggers = shortcut.triggers - Trigger.Icon))
        return getString(Res.string.start_icon_no)
    }

    val scene = when {
        state.phase == Phase.Finished -> if (saving) Scene.Saving else Scene.Finished
        state.phase != Phase.Idle -> Scene.Running
        !settings.setupDone -> Scene.FirstRun
        else -> path.last()
    }
    LaunchedEffect(state.phase) { if (state.phase != Phase.Finished) saving = false }
    // Its successor wants one more library and a state object of its own, and does nothing more for a plain "back".
    @Suppress("DEPRECATION")
    BackHandler(scene == Scene.Saving || scene == Scene.Finished || (scene == path.last() && path.size > 1)) {
        when (scene) {
            Scene.Saving -> saving = false
            Scene.Finished -> ports.agent.dismiss()
            else -> back()
        }
    }

    val travel = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.roundToPx() }
    AnimatedContent(
        scene,
        // The new page comes in over the old one, so nothing flashes through in between.
        transitionSpec = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { if (targetState == Scene.Running || targetState == Scene.Saving) 0 else travel } togetherWith ExitTransition.KeepUntilTransitionsFinished },
    ) { here ->
        when (here) {
            Scene.FirstRun -> FirstRun(ports)

            Scene.Running -> RunningScreen(state, began, past::nowMs, ports.agent::reply, ports.agent::stop)

            Scene.Finished -> {
                val end = remembered(state.takeIf { it.phase == Phase.Finished }) ?: state
                val task = pastTasks.firstOrNull { it.said == end.said && it.result == end.ending?.text }
                FinishedScreen(end, task, onSave = { saving = true }, onAgain = ::again, onClose = ports.agent::dismiss)
            }

            Scene.Saving -> {
                val draft = remember { ports.draft() }
                if (draft == null) saving = false
                else SaveScreen(draft, ports.platform, { saving = false }) { shortcut, onFail ->
                    store(onFail) {
                        val trouble = keep(shortcut, null)
                        home()
                        ports.agent.dismiss()
                        say(trouble ?: getString(Res.string.save_done, shortcut.name))
                    }
                }
            }

            Scene.Home -> HomeScreen(
                said, { said = it }, shortcuts, pastTasks, brain, missing,
                onStart = ::start,
                // Something to fill in, or the first run of a stranger's file: look at it before it starts.
                onTap = { s -> if (s.blanks.any { it.asked } || s.isUntried()) open(Scene.Open(s.id)) else run(s, emptyMap()) },
                onOpen = { open(Scene.Open(it.id)) },
                onImport = {
                    scope.launch {
                        when (val check = ports.pickImport()) {
                            is ImportCheck.Ok -> open(Scene.Import(check))
                            is ImportCheck.Bad -> say(getString(Res.string.import_bad, check.why))
                            null -> {}
                        }
                    }
                },
                onSettings = { open(Scene.Settings) },
                onPickBrain = { open(Scene.Brain) },
                onSetup = ::fix,
                onClearPast = {
                    val gone = pastTasks
                    past.clear()
                    scope.launch { say(getString(Res.string.recent_cleared), getString(Res.string.undo)) { past.putBack(gone) } }
                },
                onSpeak = if (voice == null) null else ::speak,
            )

            is Scene.Open -> {
                val shortcut = remembered(shortcuts.firstOrNull { it.id == here.id })
                if (shortcut != null) ShortcutScreen(
                    shortcut, ports.platform, ::back,
                    onRun = { run(shortcut, it) },
                    onEdit = { open(Scene.Edit(shortcut.id)) },
                    onShare = { ports.share(shortcut); scope.launch { say(getString(Res.string.share_note)) } },
                    onTriggers = { new -> store { keep(shortcut.copy(triggers = new), shortcut)?.let { say(it) } } },
                    onDelete = {
                        store {
                            ports.shortcuts.delete(shortcut.id)
                            home()
                            say(getString(Res.string.deleted, shortcut.name), getString(Res.string.undo)) { store { ports.shortcuts.save(shortcut) } }
                        }
                    },
                )
            }

            is Scene.Edit -> {
                val shortcut = remembered(shortcuts.firstOrNull { it.id == here.id })
                if (shortcut != null) EditScreen(shortcut, ports.platform, ::back) { new, onFail ->
                    store(onFail) { val trouble = keep(new, shortcut); back(); trouble?.let { say(it) } }
                }
            }

            is Scene.Import -> ImportScreen(
                here.check,
                onKeep = { onFail ->
                    store(onFail) {
                        val shortcut = here.check.shortcut.adopted(shortcuts) { "shared-${past.nowMs()}" }
                        ports.shortcuts.save(shortcut)
                        home()
                        say(getString(Res.string.import_kept, shortcut.name))
                    }
                },
                onLeave = ::back,
            )

            Scene.Settings -> SettingsScreen(
                settings, setup, ports.platform, ::back,
                onChange = { change -> store { ports.settings.update(change) } },
                onBrain = { open(Scene.Brain) }, onDetails = { open(Scene.Details) }, onSetup = ports::openSetup,
                hearing = hearing.takeIf { voice != null },
                onWake = { wake ->
                    // Off needs nothing. For the others Android has to agree as well.
                    store { if (wake == Wake.Off || voice?.allow() == true) ports.settings.update { it.copy(wake = wake) } else say(getString(Res.string.wake_not_allowed)) }
                },
            )

            Scene.Brain -> Brain(ports, title = "", onBack = ::back, onDone = ::back)

            Scene.Details -> DetailsScreen(
                details, newId = { "detail-${past.nowMs()}" }, ::back,
                onSave = { store { ports.details.save(it) } },
                onDelete = { detail ->
                    store {
                        ports.details.delete(detail.id)
                        say(getString(Res.string.deleted, detail.label), getString(Res.string.undo)) { store { ports.details.save(detail) } }
                    }
                },
            )
        }
    }
    // Never over a running task: Stop and its questions lie there.
    val busy = state.phase != Phase.Idle && state.phase != Phase.Finished
    if (voice != null) HearingDesk(if (busy) Hearing.Off else hearing, voice::go, voice::cancel)
}

/** [taskId] is null when the agent had not said yet which task it is. */
private class LastRun(val shortcut: Shortcut, val values: Map<String, String>, val taskId: String?) {
    val words = fill(shortcut.sentence, shortcut.blanks.associate { it.name to (values[it.name] ?: it.usual) })
}

/** Keeps something the owner changed. That can fail, on a full phone for example: it costs the change then, not the app. */
private fun CoroutineScope.store(notices: Notices, onFail: () -> Unit = {}, work: suspend () -> Unit): Unit {
    launch {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onFail()
            notices.show(Notice(getString(Res.string.not_stored)))
        }
    }
}

/** The last value that was there: a page that is on its way out must not go blank first. */
@Composable
private fun <T : Any> remembered(value: T?): T? {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST")
    return last[0] as T?
}

/** A stranger's file starts nothing by itself and never takes the place of a shortcut that is already here. */
internal fun Shortcut.adopted(here: List<Shortcut>, newId: () -> String): Shortcut =
    copy(id = if (here.any { it.id == id }) newId() else id, origin = Origin.Imported, triggers = emptyList())

private fun Shortcut.isUntried() = origin == Origin.Imported && routes.none { it.lastGoodMs > 0 }

@Composable
private fun Brain(
    ports: AppPorts, title: String, onBack: (() -> Unit)?, onDone: () -> Unit, onLater: (() -> Unit)? = null,
    progress: String = "", actions: @Composable RowScope.() -> Unit = {},
) {
    val settings by ports.settings.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val notices = LocalNotices.current
    var used by remember { mutableStateOf(false) } // A quick second tap must not go back twice.
    BrainScreen(
        settings, remember(ports) { ports.knownBrains() }, ports.settings::hasKey, ports::testBrain,
        onUse = { setup, key ->
            if (used) return@BrainScreen
            used = true
            scope.store(notices, onFail = { used = false }) {
                if (key != null) ports.settings.setKey(setup.id, key)
                ports.settings.update { s -> s.copy(brains = s.brains.filter { it.id != setup.id } + setup, brainId = setup.id) }
                onDone()
            }
        },
        onForgetKey = { scope.store(notices) { ports.settings.setKey(it, null) } },
        title, onBack, progress, actions, onLater,
    )
}

/** Shows only the steps that are needed and still open. When none is left, the first run is over. */
@Composable
private fun FirstRun(ports: AppPorts) {
    val setup by ports.setup.collectAsState()
    val scope = rememberCoroutineScope()
    val notices = LocalNotices.current
    var passed by rememberSaveable { mutableStateOf(listOf<String>()) }
    val open = setup.filter { it.needed && !it.done && it.id.name !in passed }.map { it.id }
    val total = rememberSaveable(setup.isEmpty()) { open.size }
    LaunchedEffect(setup.isEmpty(), open.isEmpty(), passed) {
        // No steps at all: most likely they are not known yet.
        if (setup.isEmpty()) delay(3000)
        if (open.isEmpty()) scope.store(notices) { ports.settings.update { it.copy(setupDone = true) } }
    }
    val step = remembered(open.firstOrNull()) ?: return
    val progress = if (total > 1) "${(total - open.size + 1).coerceIn(1, total)} / $total" else ""
    val actions: @Composable RowScope.() -> Unit = {
        val other = if (LocalLang.current == Lang.Zh) Lang.En else Lang.Zh
        PlainKey(stringResource(Res.string.other_language)) { scope.store(notices) { ports.settings.update { it.copy(lang = other) } } }
    }
    val pass = { passed = passed + step.name }
    AnimatedContent(step, transitionSpec = { fadeIn(tween(200)) togetherWith ExitTransition.KeepUntilTransitionsFinished }) { here ->
        if (here == SetupStepId.Brain) Brain(ports, stringResource(Res.string.app_name), onBack = null, onDone = pass, onLater = pass, progress, actions)
        else SetupPage(here, ports.platform, progress, actions, onOpen = { ports.openSetup(here) }, onLater = pass)
    }
}
