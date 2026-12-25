package app.tappir.voice

import android.Manifest.permission.RECORD_AUDIO
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.PowerManager
import app.tappir.R
import app.tappir.core.contract.Agent
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.Deaf
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.SettingsStore
import app.tappir.core.contract.VoicePort
import app.tappir.core.contract.Wake
import app.tappir.shell.Notices
import app.tappir.shell.Overlays
import app.tappir.shell.Starter
import app.tappir.shell.working
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * The app's ear: decides when the microphone is open, and what happens with what was heard. A sentence starts a task the
 * same way as a typed one, a "stop" is the Stop button, and nothing else follows from sound. Main thread only.
 *
 * The sound is never stored or sent, and what is recognised is not logged here. The finished sentence goes to [Starter.say];
 * from there on it is treated like a typed one: kept with the recent tasks and sent to the chosen model.
 */
class Voice(
    private val app: Context,
    engine: Engine,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val agent: Agent,
    private val starter: Starter,
    private val overlays: Overlays,
    private val notices: Notices,
    private val controlOn: () -> Boolean,
) : VoicePort {
    private val now = MutableStateFlow<Hearing>(Hearing.Off)
    override val hearing = now.asStateFlow()

    /** Set while our own app makes a sound. */
    val sounding = MutableStateFlow(false)

    private val writers = Writers(engine, scope)
    private val ears = Ears(engine, writers::start)
    private var ear: Ears.Ear? = null
    private val others = Others(app)
    private val talk = Talk(scope, ::around, starter::say, notices::unlockFirst) { plan() }
    private var retry: Job? = null
    private var deaf: Deaf? = null
    /** The service could not start as a microphone service. Sound may still come, through the control permission; see README. */
    private var restricted = false

    val allowed: Boolean get() = app.checkSelfPermission(RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun start(controlChanges: Flow<Any?>) {
        val screen = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = plan()
        }
        app.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        scope.launch {
            merge(settings.settings.map { it.wake }.distinctUntilChanged(), agent.state.map { it.phase.working to it.asks }.distinctUntilChanged(), overlays.typing, sounding, others.busy, controlChanges)
                .collect { plan() }
        }
    }

    private val AgentState.asks: Boolean get() = question != null || openQuestion != null

    private fun around(): Around {
        val state = agent.state.value
        return Around(
            wake = settings.settings.value.wake,
            screenOn = app.getSystemService(PowerManager::class.java).isInteractive,
            canAct = controlOn(),
            typing = overlays.typing.value,
            sounding = sounding.value,
            taken = others.busy.value,
            working = state.phase.working,
            locked = overlays.locked,
            asking = state.asks,
        )
    }

    private fun plan() {
        // First of all: from here on nothing old can start anything.
        talk.look()
        val now = around()
        val order = talk.order
        ears.order = order
        if (now.wake != Wake.Off && allowed) VoiceService.start(app)
        else {
            VoiceService.stop(app)
            notices.clearListening()
        }
        when {
            now.wake != Wake.Off && !allowed -> { close(); deaf = Deaf.NotAllowed }
            now.wake != Wake.Off && now.taken -> { close(); deaf = Deaf.Taken }
            !talk.writing && order.duty == Duty.Nothing -> close()
            ear == null -> open(Source.Mic)
        }
        writers.want(talk.writing || (order.duty != Duty.Nothing && now.screenOn && !now.locked))
        show()
    }

    fun serviceStarted(microphone: Boolean) { restricted = !microphone }

    /** The app is in front. Only from here Android lets a microphone service start, whatever stopped it before. */
    fun cameToFront() {
        if (restricted && allowed && settings.settings.value.wake != Wake.Off) VoiceService.start(app, again = true)
        plan()
    }

    override fun listen() {
        if (!allowed) return app.startActivity(AllowMicActivity.intent(app, thenListen = true))
        others.look()
        if (others.busy.value) return starter.tell(R.string.voice_taken)
        talk.speak()
    }

    override fun go() = talk.go()

    override fun cancel() = talk.cancel()

    override suspend fun allow(): Boolean {
        if (!allowed) AllowMicActivity.ask(app)
        return allowed.also { plan() }
    }

    /** Debug builds only: a file takes the place of the microphone until it has ended. */
    fun hearFrom(sound: Sound, asButton: Boolean) {
        talk.cancel()
        close()
        open(Source.Given(sound))
        if (asButton) talk.speak() else plan()
    }

    // --- the listening thread

    private sealed interface Source {
        data object Mic : Source
        class Given(val sound: Sound) : Source
    }

    private fun open(source: Source) {
        deaf = null
        lateinit var mine: Ears.Ear
        fun mainly(what: () -> Unit) { scope.launch { if (ear === mine) what() } }
        mine = ears.open(
            sound = {
                when (source) {
                    is Source.Given -> source.sound
                    Source.Mic -> Microphone(app) { silent -> mainly { deaf = if (silent) Deaf.Taken.takeUnless { restricted } ?: Deaf.NeedsTap else null; show() } }
                }
            },
            caught = { number, what -> mainly { caught(number, what) } },
            ended = { broken ->
                mainly {
                    ear = null
                    // Better said than shown as "Listening" for ever: what comes next would be another sentence.
                    val cut = talk.interrupted()
                    if (cut) starter.tell(R.string.voice_broke_off)
                    if (source is Source.Given) return@mainly plan()
                    if (broken || cut) deaf = Deaf.Failed
                    ears.order = talk.order
                    show()
                    // A phone call or a restart of the audio system can take the microphone away for good; then ask for it again.
                    retry?.cancel()
                    retry = scope.launch { delay(RETRY_MS); if (ear == null) plan() }
                }
            },
        )
        ear = mine
    }

    private fun close() {
        retry?.cancel()
        ear?.stop()
        ear = null
        deaf = null
    }

    private fun caught(number: Int, what: Caught) {
        val order = if (what is Caught.Words) null else talk.order
        talk.caught(number, what)
        when {
            order == null -> show() // Ten times a second, so nothing more than that.
            number != order.number -> Unit
            what == Caught.Stop -> if (order.duty == Duty.Stop) agent.stop()
            else -> {
                if (what == Caught.NotReady) starter.tell(R.string.voice_not_ready)
                plan()
            }
        }
    }

    private fun show() {
        val trouble = deaf
        now.value = talk.hearing ?: when {
            trouble != null -> Hearing.NoMicrophone(trouble)
            ear != null && ears.order.duty != Duty.Nothing -> Hearing.Waiting
            else -> Hearing.Off
        }
        notices.listening(now.value)
    }

    private companion object {
        const val RETRY_MS = 10_000L
    }
}
