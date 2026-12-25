package app.tappir.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * The microphone. Android does not say no when a call or another app comes first, it hands out silence; [taken] hears
 * about that. The sound goes to the caller block by block and nowhere else.
 */
@SuppressLint("MissingPermission") // Voice opens it only with the permission. Without it the constructor fails, which Voice expects.
class Microphone(context: Context, private val taken: (Boolean) -> Unit) : Sound {
    private val raw = ShortArray(BLOCK)
    private val record = AudioRecord.Builder()
        .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        // Room for the moments in which the big model catches up.
        .setBufferSizeInBytes(SPARE_SECONDS * RATE * Short.SIZE_BYTES)
        .apply { if (Build.VERSION.SDK_INT >= 31) setContext(context) }
        .build()

    private val watch = object : AudioManager.AudioRecordingCallback() {
        private var silenced = false

        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            val now = (configs.firstOrNull { it.clientAudioSessionId == record.audioSessionId } ?: return).isClientSilenced
            if (now != silenced) taken(now)
            silenced = now
        }
    }

    init {
        ours += record.audioSessionId // Before it starts, or we would take ourselves for another app.
        record.registerAudioRecordingCallback(Executor { it.run() }, watch)
        record.startRecording()
    }

    override fun next(): FloatArray? {
        var got = 0
        while (got < BLOCK) {
            val n = record.read(raw, got, BLOCK - got)
            if (n <= 0) return null // The audio system was restarted, for example.
            got += n
        }
        return FloatArray(BLOCK) { raw[it] / 32768f }
    }

    /** Ends a [next] that is waiting in another thread. */
    fun hush() {
        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
    }

    override fun close() {
        record.unregisterAudioRecordingCallback(watch)
        record.release()
    }

    companion object {
        private const val SPARE_SECONDS = 8
        /** The sessions of all recordings this app has made since it started. */
        val ours: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    }
}
