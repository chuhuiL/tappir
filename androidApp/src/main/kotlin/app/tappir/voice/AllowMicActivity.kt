package app.tappir.voice

import android.Manifest.permission.RECORD_AUDIO
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import app.tappir.R
import app.tappir.shell
import app.tappir.shell.Sheet
import app.tappir.shell.appInfo
import app.tappir.shell.openFirst
import kotlinx.coroutines.CompletableDeferred

/** Asks for the microphone, over whatever app is in front. Says first what happens with the sound. Not exported. */
class AllowMicActivity : Sheet() {
    private var askedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The settings page has already explained it.
        if (intent.getBooleanExtra(EXPLAINED, false)) { if (savedInstanceState == null) askAndroid() }
        else show(cards.explain(R.string.voice_allow_title, R.string.voice_allow_text, R.string.voice_allow_no, R.string.voice_allow_yes, ::finish, ::askAndroid))
    }

    private fun askAndroid() {
        askedAt = SystemClock.uptimeMillis()
        requestPermissions(arrayOf(RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        val granted = results.firstOrNull() == PackageManager.PERMISSION_GRANTED
        // After the second no Android answers at once and shows nothing. Then only the settings page helps.
        if (!granted && SystemClock.uptimeMillis() - askedAt < 400) {
            shell.starter.tell(R.string.voice_allow_in_settings)
            openFirst(listOf(appInfo(this)))
        }
        finish()
        if (granted && intent.getBooleanExtra(LISTEN, false)) shell.voice?.listen()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) waiting?.complete(Unit)
    }

    companion object {
        private const val LISTEN = "listen"
        private const val EXPLAINED = "explained"
        private var waiting: CompletableDeferred<Unit>? = null

        fun intent(context: Context, thenListen: Boolean): Intent =
            Intent(context, AllowMicActivity::class.java).putExtra(LISTEN, thenListen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Android's own dialog only. Comes back when the owner has answered. */
        suspend fun ask(context: Context) {
            val answer = CompletableDeferred<Unit>().also { waiting = it }
            context.startActivity(intent(context, thenListen = false).putExtra(EXPLAINED, true))
            answer.await()
        }
    }
}
