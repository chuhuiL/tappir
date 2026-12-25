package app.tappir.shell

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.widget.LinearLayout
import app.tappir.R
import app.tappir.core.contract.Hearing

/** The small card while the owner speaks: the words as they come, how loud it is, and one big way out. */
class HearingCard(private val look: Look, card: (Array<out View?>) -> View, go: () -> Unit, cancel: () -> Unit) {
    private val title = look.text(look.word(R.string.voice_listening), 15f, look.quiet, bold = true)
    private val words = look.text("", 20f).apply { minHeight = look.dp(56) }
    private val sheet = look.scroller(words, 0.3f).apply { isFocusable = false } // Or Android draws a grey box around it.
    private val bar = Loudness()
    private val out = look.button(look.word(R.string.voice_cancel), Look.Kind.Plain, cancel)
    private val ask = look.buttons(look.button(look.word(R.string.voice_not_you), Look.Kind.Plain, cancel), look.button(look.word(R.string.shell_go), Look.Kind.Main, go))
        .apply { visibility = View.GONE }
    val view: View = card(arrayOf(look.row(title.wide(), bar, gap = 12), sheet, out, ask))

    fun show(now: Hearing) {
        when (now) {
            is Hearing.Listening -> {
                title.text = look.word(R.string.voice_listening)
                words.text = plain(now.text.ifEmpty { look.word(R.string.voice_say) })
                words.setTextColor(if (now.text.isEmpty()) look.quiet else look.ink)
                bar.visibility = View.VISIBLE
                bar.level = now.level
            }
            is Hearing.Heard -> {
                title.text = look.word(if (now.sure) R.string.voice_heard else R.string.voice_unsure)
                out.visibility = if (now.sure) View.VISIBLE else View.GONE
                ask.visibility = if (now.sure) View.GONE else View.VISIBLE
                words.text = plain(now.said)
                words.setTextColor(look.ink)
                bar.visibility = View.INVISIBLE
            }
            else -> Unit
        }
        // The newest words stay in sight.
        sheet.post { sheet.scrollTo(0, words.height) }
    }

    /** Five bars that follow the voice. */
    private inner class Loudness : View(look.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.accent }
        var level = 0f
            set(value) { field = value; invalidate() }

        init { layoutParams = LinearLayout.LayoutParams(look.dp(44), look.dp(24)) }

        override fun onDraw(canvas: Canvas) {
            val wide = width / 9f
            SHAPE.forEachIndexed { i, share ->
                val high = maxOf(wide, height * level * share)
                val left = i * 2 * wide
                canvas.drawRoundRect(left, (height - high) / 2, left + wide, (height + high) / 2, wide / 2, wide / 2, paint)
            }
        }
    }

    private companion object {
        val SHAPE = floatArrayOf(0.5f, 0.8f, 1f, 0.7f, 0.45f)
    }
}
