package dev.phoneagent.app.shell

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.phoneagent.app.R
import kotlin.math.hypot

/**
 * The small window over other apps: a dot while the agent rests, one line with Stop while it works,
 * a few lines when it needs the owner or has finished. Can be dragged anywhere along both sides.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility") // Never in a layout file; its children take the clicks.
class PillView(private val look: Look) : FingerOnly(look.context) {
    var onButton: (FaceButton) -> Unit = {}
    /** On the dot or on the words. */
    var onTap: () -> Unit = {}
    var onDrag: (dx: Float, dy: Float) -> Unit = { _, _ -> }
    var onDrop: () -> Unit = {}

    private var shown: Face? = null
    private var line: TextView? = null
    private var more: TextView? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    /** Null shows the resting dot. */
    fun show(face: Face?) {
        val old = shown
        if (childCount > 0 && old == face) return
        shown = face
        // Only the words changed: keep the views, so that nothing blinks and a finger that lies on Stop still stops.
        if (old != null && face != null && (old.detail == null) == (face.detail == null) && face.copy(title = old.title, detail = old.detail) == old) {
            line?.text = plain(face.title)
            more?.text = plain(face.detail.orEmpty())
            return
        }
        more = null
        removeAllViews()
        addView(if (face == null) dot() else if (face.detail == null && face.buttons.size == 1) bar(face) else sheet(face))
    }

    private fun dot(): View = ImageView(context).apply {
        setImageResource(R.drawable.shell_ic_mark)
        setColorFilter(look.onAccent)
        background = look.box(look.accent, 24)
        contentDescription = look.word(R.string.shell_ask_title)
        val edge = look.dp(11)
        setPadding(edge, edge, edge, edge)
        layoutParams = FrameLayout.LayoutParams(look.dp(48), look.dp(48))
        alpha = 0.9f
        elevation = look.dp(4).toFloat()
        onPress { onTap() }
    }

    /** One line. */
    private fun bar(face: Face): View {
        val words = look.text(face.title, 15f, bold = true, lines = 1).apply {
            maxWidth = (look.context.resources.displayMetrics.widthPixels * 0.5f).toInt()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            gravity = Gravity.CENTER_VERTICAL
            minHeight = look.dp(48)
            onPress { onTap() }
        }
        line = words
        return look.row(light(face.tone), words, *buttons(face).toTypedArray(), gap = 10).apply {
            background = look.box(look.surface, 28, look.outline)
            elevation = look.dp(4).toFloat()
            setPadding(look.dp(16), look.dp(4), look.dp(4), look.dp(4))
        }
    }

    private fun sheet(face: Face): View {
        val title = look.text(face.title, 16f, bold = true, lines = 2).apply { onPress { onTap() } }
        line = title
        val width = minOf(look.dp(320), (look.context.resources.displayMetrics.widthPixels * 0.86f).toInt())
        val words = look.column(
            *listOfNotNull(
                look.row(light(face.tone), title.wide(), gap = 10),
                face.detail?.let { detail -> look.scroller(look.text(detail, 15f, look.ink).also { more = it }, 0.22f) },
            ).toTypedArray(),
            gap = 6,
        )
        // One small button fits beside the words, except with large text.
        val beside = face.buttons.size == 1 && !look.largeText
        val content = if (beside) look.row(words.wide(), buttons(face).single(), gap = 12)
        else look.column(words, look.buttons(*buttons(face).toTypedArray()), gap = 12)
        return content.apply {
            background = look.box(look.surface, 24, look.outline)
            elevation = look.dp(4).toFloat()
            setPadding(look.dp(16), look.dp(12), look.dp(12), look.dp(12))
            layoutParams = FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun buttons(face: Face) = face.buttons.map { button ->
        val kind = when (button) {
            FaceButton.Stop -> Look.Kind.Stop
            FaceButton.DidIt, FaceButton.Save -> Look.Kind.Main
            FaceButton.Close, FaceButton.NotNow -> Look.Kind.Plain
        }
        look.button(look.word(button.label), kind) { onButton(button) }
    }

    private fun light(tone: Tone) = View(context).apply {
        background = look.box(look.tone(tone), 5)
        layoutParams = LinearLayout.LayoutParams(look.dp(10), look.dp(10))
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
