package dev.phoneagent.app.shell

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import dev.phoneagent.app.R
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.Shortcut

/** Saved shortcuts on the home screen, and the newest three on a long press of the app icon. */
class HomeIcons(private val app: Context, private val lang: () -> Lang) {
    private val manager = app.getSystemService(ShortcutManager::class.java)
    /** When each shortcut was first seen here. The shortcut file itself has no date. */
    private val seen = app.getSharedPreferences("shortcuts-seen", Context.MODE_PRIVATE)
    private var before: List<Shortcut> = emptyList()
    private var listed: List<Shortcut> = emptyList()

    /** False when this home screen takes no icons from apps. */
    fun pin(shortcut: Shortcut): Boolean =
        manager.isRequestPinShortcutSupported && manager.requestPinShortcut(info(shortcut), null)

    fun newest(all: List<Shortcut> = before): List<Shortcut> = newestThree(all) { seen.getLong(it, 0) }

    /** Call with every new state of the store. The first ones may be empty because the files are still being read. */
    fun update(all: List<Shortcut>, now: Long) {
        val known = seen.all
        val fresh = all.filter { it.id !in known }
        if (fresh.isNotEmpty()) {
            seen.edit().apply { fresh.forEachIndexed { i, s -> putLong(s.id, now + i) } }.apply()
            // A deleted one that came back: its old icon works again. Android refuses to pin a disabled one.
            manager.enableShortcuts(fresh.map { it.id })
        }

        // Only what disappeared before our eyes was deleted by the owner.
        val gone = before.map { it.id } - all.map { it.id }.toSet()
        if (gone.isNotEmpty()) {
            seen.edit().apply { gone.forEach { remove(it) } }.apply()
            manager.disableShortcuts(gone, app.speaking(lang()).getString(R.string.shell_gone))
        }
        val changed = all.filter { s -> before.any { it.id == s.id && (it.name != s.name || it.icon != s.icon) } }
        if (changed.isNotEmpty()) manager.updateShortcuts(changed.map { info(it) })
        before = all

        val top = newest(all)
        if (top != listed && (top.isNotEmpty() || gone.isNotEmpty())) {
            manager.setDynamicShortcuts(top.mapIndexed { i, s -> info(s, i) })
            listed = top
        }
    }

    private fun info(shortcut: Shortcut, rank: Int = 0): ShortcutInfo = ShortcutInfo.Builder(app, shortcut.id)
        .setShortLabel(shortcut.name.ifBlank { shortcut.sentence }.take(40).ifBlank { shortcut.id })
        .setIcon(Icon.createWithAdaptiveBitmap(picture(shortcut.icon)))
        .setRank(rank)
        // The activity is not exported: the home screen may start it for the owner, other apps may not.
        .setIntent(AskActivity.forShortcut(app, shortcut.id).setAction(Intent.ACTION_VIEW))
        .build()

    /** The emoji on a plain ground, in the size that every launcher mask leaves visible. */
    private fun picture(emoji: String): Bitmap {
        val side = (108 * app.resources.displayMetrics.density).toInt()
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(app.getColor(R.color.shell_icon_ground))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = side * 0.36f
        }
        val middle = side / 2f - (paint.ascent() + paint.descent()) / 2
        canvas.drawText(emoji.ifBlank { "⚡" }, side / 2f, middle, paint)
        return bitmap
    }
}

/** The owner's own come first; ready-made ones only fill up. */
fun newestThree(all: List<Shortcut>, seenAt: (String) -> Long): List<Shortcut> =
    all.sortedWith(compareBy<Shortcut> { it.origin == Origin.BuiltIn }.thenByDescending { seenAt(it.id) }).take(3)
