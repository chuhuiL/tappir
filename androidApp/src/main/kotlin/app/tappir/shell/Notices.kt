package app.tappir.shell

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import app.tappir.MainActivity
import app.tappir.R
import app.tappir.shell
import app.tappir.voice.VoiceOffReceiver
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.Deaf
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.Lang

/**
 * Every notification. An app with notification access can press the buttons of any notification, so there is no
 * "yes" in here: a question only opens our own screen. Stop is the one button, because stopping is always safe.
 */
class Notices(private val app: Context, private val lang: () -> Lang) {
    private val manager = app.getSystemService(NotificationManager::class.java)

    fun working(state: AgentState): Notification {
        val c = words()
        return base(c, WORKING, R.string.shell_channel_working, NotificationManager.IMPORTANCE_LOW)
            .setContentTitle(statusLine(state, c::getString))
            .setContentText(state.said)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openApp())
            // At once, not after the ten seconds that Android waits by default.
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .addAction(Notification.Action.Builder(null, c.getString(R.string.shell_stop), stop()).build())
            .setPublicVersion(
                base(c, WORKING, R.string.shell_channel_working, NotificationManager.IMPORTANCE_LOW)
                    .setContentTitle(c.getString(R.string.shell_working_locked)).build(),
            )
            .build()
    }

    /** Used only when no card can be shown over other apps. */
    fun question(state: AgentState) {
        val c = words()
        val asks = state.question?.let { c.getString(R.string.shell_may_i, it.action) } ?: state.openQuestion?.text ?: state.handOver ?: return
        post(
            QUESTION,
            base(c, QUESTIONS, R.string.shell_channel_questions, NotificationManager.IMPORTANCE_HIGH)
                .setContentTitle(statusLine(state, c::getString))
                .setContentText(plain(asks))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build(),
        )
    }

    fun clearQuestion() = manager.cancel(QUESTION)

    fun result(state: AgentState) {
        val c = words()
        val text = state.ending?.text.orEmpty()
        post(
            RESULT,
            base(c, RESULTS, R.string.shell_channel_results, NotificationManager.IMPORTANCE_DEFAULT)
                .setContentTitle(statusLine(state, c::getString))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build(),
        )
    }

    /** A planned shortcut whose time came while the phone was locked, busy or off. A tap runs it. */
    fun due(id: String, name: String, time: String) {
        val c = words()
        post(
            DUE + id.hashCode(),
            base(c, RESULTS, R.string.shell_channel_results, NotificationManager.IMPORTANCE_DEFAULT)
                .setContentTitle(c.getString(R.string.shell_due_title, name))
                .setContentText(c.getString(R.string.shell_due_text, time))
                .setContentIntent(PendingIntent.getActivity(app, id.hashCode(), AskActivity.forShortcut(app, id), FIXED))
                .setAutoCancel(true)
                .build(),
        )
    }

    private var toldAbout: Hearing? = null

    /** For as long as the owner wants to be heard. It says what is true at this moment, also when nothing gets through. */
    fun listeningNote(hearing: Hearing?): Notification {
        val c = words()
        toldAbout = hearing
        val text = when (hearing) {
            is Hearing.NoMicrophone -> if (hearing.why == Deaf.NeedsTap) R.string.voice_note_tap else R.string.voice_note_taken
            null, Hearing.Off -> R.string.voice_note_resting
            else -> R.string.voice_note_private
        }
        return base(c, LISTENS, R.string.voice_channel, NotificationManager.IMPORTANCE_LOW)
            .setContentTitle(c.getString(if (hearing is Hearing.NoMicrophone) R.string.voice_note_deaf else R.string.voice_note_title))
            .setContentText(c.getString(text))
            .setStyle(Notification.BigTextStyle().bigText(c.getString(text)))
            .setOngoing(true)
            .setContentIntent(openApp())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .addAction(Notification.Action.Builder(null, c.getString(R.string.voice_note_off), PendingIntent.getBroadcast(app, 1, Intent(app, VoiceOffReceiver::class.java), FIXED)).build())
            .build()
    }

    /** The note belongs to the service and changes with it. Without a service there is one only when a tap is needed. */
    fun listening(hearing: Hearing) {
        val needsTap = hearing == Hearing.NoMicrophone(Deaf.NeedsTap)
        val there = manager.activeNotifications.any { it.id == LISTENING }
        if ((there || needsTap) && kindOf(hearing) != kindOf(toldAbout)) post(LISTENING, listeningNote(hearing))
    }

    /** What the note tells apart. The words that are being heard are not among it. */
    private fun kindOf(hearing: Hearing?): Any? = if (hearing is Hearing.NoMicrophone) hearing.why else hearing == null || hearing == Hearing.Off

    fun clearListening() {
        toldAbout = null
        manager.cancel(LISTENING)
    }

    /** Somebody called while the phone was locked. */
    fun unlockFirst() {
        val c = words()
        post(
            UNLOCK,
            base(c, QUESTIONS, R.string.shell_channel_questions, NotificationManager.IMPORTANCE_HIGH)
                .setContentTitle(c.getString(R.string.voice_unlock_title))
                .setContentText(c.getString(R.string.voice_unlock_text))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setTimeoutAfter(10_000)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun words() = app.speaking(lang())

    private fun base(c: Context, channel: String, name: Int, importance: Int): Notification.Builder {
        // Creating a channel again only updates its name, which is what a change of language needs.
        manager.createNotificationChannel(NotificationChannel(channel, c.getString(name), importance).apply { setShowBadge(channel != WORKING) })
        return Notification.Builder(app, channel)
            .setSmallIcon(R.drawable.shell_ic_mark)
            .setColor(app.getColor(R.color.shell_brand))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
    }

    private fun post(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) manager.notify(id, notification)
    }

    private fun openApp() = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), FIXED)

    private fun stop() = PendingIntent.getBroadcast(app, 0, Intent(app, StopReceiver::class.java), FIXED)

    companion object {
        const val TASK = 1
        const val LISTENING = 4
        private const val UNLOCK = 5
        private const val QUESTION = 2
        private const val RESULT = 3
        private const val DUE = 1_000
        private const val WORKING = "working"
        private const val QUESTIONS = "questions"
        private const val RESULTS = "results"
        private const val LISTENS = "listening"
        private const val FIXED = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}

/** The Stop button of the notification. */
class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = context.shell.agent.stop()
}
