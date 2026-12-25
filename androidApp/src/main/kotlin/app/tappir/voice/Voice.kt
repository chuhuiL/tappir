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
 * No sound and no text is stored, logged or sent from here. The finished sentence goes to [Starter.say] and that is all.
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
    /** The owner is saying a sentence right now. */
    private var writing = false
    private var confirming: Job? = null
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
            merge(settings.settings.map { it.wake }.distinctUntilChanged(), agent.state.map { it.phase.working }.distinctUntilChanged(), overlays.typing, sounding, others.busy, controlChanges)
                .collect { plan() }
        }
    }

    private fun plan() {
        val wake = settings.settings.value.wake
        val screenOn = app.getSystemService(PowerManager::class.java).isInteractive
        val working = agent.state.value.phase.working
        val taken = others.busy.value
        if (working || overlays.locked || taken) forget()
        val duty = Around(wake, screenOn, controlOn(), overlays.typing.value, sounding.value, taken, working).duty

        if (wake != Wake.Off && allowed) VoiceService.start(app)
        else {
            VoiceService.stop(app)
            notices.clearListening()
        }
        ears.duty = duty
        val needed = writing || duty != Duty.Nothing
        when {
            wake != Wake.Off && !allowed -> { close(); deaf = Deaf.NotAllowed }
            wake != Wake.Off && taken -> { close(); deaf = Deaf.Taken }
            !needed -> close()
            ear == null -> open(Source.Mic)
        }
        writers.want(writing || (duty != Duty.Nothing && screenOn && !overlays.locked))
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
        if (agent.state.value.phase.working) return
        others.look()
        if (others.busy.value) return starter.tell(R.string.voice_taken)
        forget()
        writing = true
        now.value = Hearing.Listening()
        ears.order { it.write() }
        plan()
    }

    override fun go() {
        val said = (now.value as? Hearing.Heard)?.said ?: return
        forget()
        starter.say(said)
        plan()
    }

    override fun cancel() {
        forget()
        plan()
    }

    private fun forget() {
        confirming?.cancel()
        confirming = null
        if (writing) ears.order { it.cancel() }
        writing = false
        if (now.value is Hearing.Listening || now.value is Hearing.Heard) now.value = Hearing.Off
    }

    override suspend fun allow(): Boolean {
        if (!allowed) AllowMicActivity.ask(app)
        return allowed.also { plan() }
    }

    /** Debug builds only: a file takes the place of the microphone until it has ended. */
    fun hearFrom(sound: Sound, asButton: Boolean) {
        forget()
        close()
        if (asButton) {
            writing = true
            now.value = Hearing.Listening()
            ears.order { it.write() }
        }
        open(Source.Given(sound))
        plan()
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
            caught = { mainly { caught(it) } },
            ended = { broken ->
                mainly {
                    ear = null
                    if (source is Source.Given) return@mainly plan()
                    if (broken) { deaf = Deaf.Failed; forget() }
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

    private fun caught(what: Caught) {
        when (what) {
            Caught.Name -> when {
                // Nothing starts on a locked phone, and nothing is shown there: whoever speaks may not be the owner.
                overlays.locked -> { ears.order { it.cancel() }; notices.unlockFirst() }
                // The sentence before it is about to start.
                confirming != null -> ears.order { it.cancel() }
                else -> { writing = true; now.value = Hearing.Listening() }
            }
            is Caught.Words -> if (writing) now.value = Hearing.Listening(what.text, what.level)
            is Caught.Said -> if (writing) {
                writing = false
                now.value = Hearing.Heard(what.text, what.sure)
                confirming = scope.launch {
                    delay(if (what.sure) CONFIRM_MS else ASK_MS)
                    if (what.sure) go() else cancel()
                }
            }
            Caught.Nobody -> if (writing) { writing = false; now.value = Hearing.Off; plan() }
            Caught.Stop -> if (agent.state.value.phase.working) agent.stop()
        }
    }

    private fun show() {
        val trouble = deaf
        now.value = when {
            now.value is Hearing.Heard -> return
            trouble != null -> Hearing.NoMicrophone(trouble)
            writing -> return
            ear != null && ears.duty != Duty.Nothing -> Hearing.Waiting
            else -> Hearing.Off
        }
        notices.listening(now.value)
    }

    private companion object {
        const val CONFIRM_MS = 1_500L
        const val ASK_MS = 8_000L
        const val RETRY_MS = 10_000L
    }
}
