package app.tappir.shell

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.tappir.R
import kotlin.math.hypot

/**
 * The small window over other apps: Tappir itself while the agent rests, one line with Stop while it works,
 * a few lines when it needs the owner or has finished. Can be dragged anywhere along both sides.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility") // Never in a layout file; its children take the clicks.
class PillView(private val look: Look) : FingerOnly(look.context) {
    var onButton: (FaceButton) -> Unit = {}
    /** On Tappir or on the words. */
    var onTap: () -> Unit = {}
    var onDrag: (dx: Float, dy: Float) -> Unit = { _, _ -> }
    var onDrop: () -> Unit = {}

    private var shown: Face? = null
    private var line: TextView? = null
    private var more: TextView? = null
    private var moving: (Float) -> Unit = {}
    private val beat = Beat(this) { moving(it) }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    /** Null shows Tappir at rest. */
    fun show(face: Face?) {
        val old = shown
        if (childCount > 0 && old == face) return
        shown = face
        // Only the words changed: keep the views, so that nothing blinks and a finger that lies on Stop still stops.
        if (old != null && face != null && (old.detail == null) == (face.detail == null) && face.copy(title = old.title, detail = old.detail) == old) {
            line?.let { if (it.text.toString() != plain(face.title).toString()) it.change(plain(face.title)) }
            more?.text = plain(face.detail.orEmpty())
            return
        }
        more = null
        removeAllViews()
        moving = {}
        beat.on = face != null
        addView(if (face == null) dot() else if (face.detail == null && face.buttons.size == 1) bar(face) else sheet(face))
    }

    private fun dot(): View = FrameLayout(context).apply {
        background = look.glass(24)
        contentDescription = look.word(R.string.shell_ask_title)
        addView(ImageView(context).apply { setImageResource(R.drawable.shell_tappir) }, FrameLayout.LayoutParams(look.dp(38), look.dp(38), Gravity.CENTER))
        layoutParams = FrameLayout.LayoutParams(look.dp(48), look.dp(48))
        elevation = look.dp(4).toFloat()
        onPress { onTap() }
    }

    /** One line. */
    private fun bar(face: Face): View {
        val words = look.text(face.title, 15f, lines = 1).apply {
            typeface = Typeface.create(Typeface.DEFAULT, 500, false)
            letterSpacing = 0.02f
            maxWidth = (look.context.resources.displayMetrics.widthPixels * 0.5f).toInt()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            gravity = Gravity.CENTER_VERTICAL
            minHeight = look.dp(48)
            onPress { onTap() }
        }
        line = words
        val glass = look.glass(28, colorsOf(face.tone))
        val orb = orb(face.tone, 26)
        val gleam = Gleam(words).takeIf { face.tone == Tone.Busy }
        moving = { t ->
            glass.turn = t * 0.14f
            orb.time = t
            gleam?.move(t)
        }
        return look.row(orb, words, *buttons(face).toTypedArray(), gap = 9).apply {
            background = glass
            elevation = look.dp(4).toFloat()
            setPadding(look.dp(13), look.dp(2), look.dp(if (face.buttons == listOf(FaceButton.Stop)) 3 else 8), look.dp(2))
        }
    }

    private fun sheet(face: Face): View {
        val title = look.text(face.title, 16f, bold = true, lines = 2).apply { onPress { onTap() } }
        val glass = look.glass(28, colorsOf(face.tone))
        val orb = orb(face.tone, 22)
        moving = { t ->
            glass.turn = t * 0.14f
            orb.time = t
        }
        line = title
        val width = minOf(look.dp(320), (look.context.resources.displayMetrics.widthPixels * 0.86f).toInt())
        val words = look.column(
            *listOfNotNull(
                look.row(orb, title.wide(), gap = 9),
                face.detail?.let { detail -> look.scroller(look.text(detail, 15f, look.quiet).also { more = it }, 0.22f) },
            ).toTypedArray(),
            gap = 6,
        )
        // One small button fits beside the words, except with large text.
        val beside = face.buttons.size == 1 && !look.largeText
        val content = if (beside) look.row(words.wide(), buttons(face).single(), gap = 12)
        else look.column(words, look.buttons(*buttons(face).toTypedArray()), gap = 12)
        return content.apply {
            background = glass
            elevation = look.dp(5).toFloat()
            setPadding(look.dp(16), look.dp(15), look.dp(16), look.dp(16))
            layoutParams = FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT)
        }
    }

    /** The square alone is enough beside one line. Beside another button it needs its word. */
    private fun buttons(face: Face): List<View> = face.buttons.map { button ->
        if (button == FaceButton.Stop && face.buttons.size == 1) return@map look.stopButton { onButton(button) }
        val kind = when (button) {
            FaceButton.Stop -> Look.Kind.Stop
            FaceButton.DidIt, FaceButton.Save -> Look.Kind.Main
            FaceButton.Close, FaceButton.NotNow -> Look.Kind.Plain
        }
        look.button(look.word(button.label), kind) { onButton(button) }
    }

    private fun orb(tone: Tone, size: Int) = Orb(context, colorsOf(tone)).apply {
        layoutParams = LinearLayout.LayoutParams(look.dp(size), look.dp(size))
    }

    /** New words come up softly instead of jumping in. */
    private fun TextView.change(words: CharSequence) {
        text = words
        if (context.standsStill()) return
        alpha = 0.25f
        animate().alpha(1f).setDuration(220).start()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> if (!dragging && hypot(event.rawX - downX, event.rawY - downY) > slop) dragging = true
        }
        return dragging
    }

    // Reached after onInterceptTouchEvent took over, or directly when the finger is on no button.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && hypot(event.rawX - downX, event.rawY - downY) > slop) dragging = true
                if (dragging) onDrag(event.rawX - downX, event.rawY - downY)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) onDrop()
                dragging = false
            }
        }
        return true
    }
}
