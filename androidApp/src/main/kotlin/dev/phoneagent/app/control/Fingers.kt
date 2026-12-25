package dev.phoneagent.app.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import dev.phoneagent.core.contract.Touch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The agent's finger: real gestures, and the way to lift it at once. Also notices the owner's finger.
 *
 * Both need one pixel of our own in the corner of the display. Android has no call to cancel a gesture, but a new
 * gesture ends the running one, and a tap on our own pixel does nothing else. And Android tells that pixel about
 * every touch that lands somewhere else.
 */
internal class Fingers(private val service: AccessibilityService, private val onOwnerTouch: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var running: CompletableDeferred<Boolean>? = null
    private var pixel: View? = null

    /** Main thread. */
    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded") // Not a button, and it has to sit at 0, 0 in every language.
    fun attach() {
        if (pixel != null) return
        val view = View(service)
        view.setOnTouchListener { _, event -> outside(event); true }
        val params = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSPARENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        try {
            service.getSystemService(WindowManager::class.java).addView(view, params)
            pixel = view
        } catch (_: WindowManager.BadTokenException) {
            // The service was switched off in this very moment.
        }
    }

    /** Main thread. */
    fun detach() {
        val view = pixel ?: return
        pixel = null
        try {
            service.getSystemService(WindowManager::class.java).removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // Android has already taken it away together with the service.
        }
    }

    private fun outside(event: MotionEvent) {
        if (event.actionMasked != MotionEvent.ACTION_OUTSIDE) return
        // Our own gestures, and even a click through a node, are reported here too. Only a real touchscreen has a number.
        if (event.deviceId <= 0) return
        // Android hides where a touch went, unless it went to one of our own windows, such as a stop button.
        if (event.rawX != 0f || event.rawY != 0f) return
        onOwnerTouch()
    }

    /**
     * Plays one stroke and waits until it is over. [go] is asked at the last moment, under the same lock as [lift],
     * so that no gesture can start after a stop.
     */
    suspend fun play(stroke: Stroke, ms: Long, go: () -> Boolean): Touch {
        val path = Path().apply {
            moveTo(stroke.x1.toFloat(), stroke.y1.toFloat())
            if (stroke.x1 != stroke.x2 || stroke.y1 != stroke.y2) lineTo(stroke.x2.toFloat(), stroke.y2.toFloat())
        }
        val done = CompletableDeferred<Boolean>()
        synchronized(lock) {
            if (!go()) return Touch.Refused
            if (!send(path, ms, done)) return Touch.Refused
            running = done
        }
        val landed = try {
            withTimeoutOrNull(ms + 2000) { done.await() }
        } catch (e: CancellationException) {
            // Nobody waits for this gesture any more, so nobody would lift the finger either.
            lift()
            throw e
        }
        synchronized(lock) { if (running === done) running = null }
        return if (landed == true) Touch.Sent else Touch.Unsure
    }

    /** From any thread. Call it after everything approved so far has been declared worthless. */
    fun lift() {
        synchronized(lock) {
            if (running == null) return
            running = null
            send(Path().apply { moveTo(0f, 0f) }, 1, null)
        }
    }

    private fun send(path: Path, ms: Long, done: CompletableDeferred<Boolean>?): Boolean {
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) { done?.complete(true) }
            override fun onCancelled(gesture: GestureDescription?) { done?.complete(false) }
        }
        return service.dispatchGesture(gesture, callback, main)
    }

    companion object {
        const val TAP_MS = 50L
        /** Owners can set how long a long press takes. */
        val HOLD_MS get() = ViewConfiguration.getLongPressTimeout() + 200L
        /** Slow enough that a list stops soon after the finger. A quick flick rolls past rows that nobody has seen. */
        const val SWIPE_MS = 800L
        const val DRAG_MS = 600L
    }
}
