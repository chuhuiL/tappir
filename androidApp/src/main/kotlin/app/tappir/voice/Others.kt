package app.tappir.voice

import android.content.Context
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * True while somebody else needs the microphone: a phone call, a video call, an app that records. Android would let us
 * listen on, because an accessibility service may. We don't: a call is nobody's business, and two apps at one microphone
 * can spoil the other one's sound.
 */
class Others(app: Context) {
    private val audio = app.getSystemService(AudioManager::class.java)
    private val state = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = state

    init {
        audio.registerAudioRecordingCallback(
            object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) = look(configs)
            },
            Handler(Looper.getMainLooper()),
        )
        // Before Android 12 nobody tells about the start of a call; then the look before every opening has to do.
        if (Build.VERSION.SDK_INT >= 31) audio.addOnModeChangedListener(app.mainExecutor) { look() }
    }

    fun look(recording: List<AudioRecordingConfiguration> = audio.activeRecordingConfigurations) {
        state.value = audio.mode != AudioManager.MODE_NORMAL || recording.any { it.clientAudioSessionId !in Microphone.ours && it.clientAudioSource != HOTWORD }
    }

    private companion object {
        /** MediaRecorder.AudioSource.HOTWORD, not public: the phone's own assistant waiting for its name. */
        const val HOTWORD = 1999
    }
}
