package dev.phoneagent.app.shell

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.accessibilityservice.AccessibilityServiceInfo
import android.widget.FrameLayout

/**
 * Was this touch made by a person? Only a touch screen, mouse or keyboard has a device number above zero.
 * Touches made by an accessibility service (ours too) have -1, touches sent over adb or a mirroring tool 0 or -1.
 * A touch that reached us through another app's window does not count either: the owner may not have seen what is below.
 *
 * The flag "comes from accessibility" is not used: Android 14 and 15 also set it on real fingers while a service
 * like ours is on, and then nobody could answer any more.
 */
fun madeByFinger(deviceId: Int, flags: Int): Boolean = deviceId > 0 && flags and COVERED == 0

private const val COVERED = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED

/** TalkBack and Switch Access press for the owner. Their presses are fine; those of other services are not. */
fun Context.assistedOwner(): Boolean {
    val manager = getSystemService(AccessibilityManager::class.java)
    if (manager.isTouchExplorationEnabled) return true
    if (Build.VERSION.SDK_INT < 31) return false
    return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { it.isAccessibilityTool }
}

/** Lets only the owner's own touches through to what is inside. */
open class FingerOnly(context: Context) : FrameLayout(context) {
    /** Touches that began earlier are dropped, so a finger already on its way can't answer a question nobody has read. */
    var aliveFrom = 0L
    var onRefused: () -> Unit = {}
    /** A touch outside this window. Android does not say where. */
    var onOutside: () -> Unit = {}

    /** Call when the content was replaced by something the owner has to read first. */
    fun rest(ms: Long) { aliveFrom = SystemClock.uptimeMillis() + ms }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutside()
            return false
        }
        val mine = madeByFinger(event.deviceId, event.flags) || context.assistedOwner()
        if (mine && event.downTime >= aliveFrom) return super.dispatchTouchEvent(event)
        if (!mine && event.actionMasked == MotionEvent.ACTION_DOWN) onRefused()
        return true
    }
}

/**
 * When the owner's own hand was last on one of the app's screens. Those are drawn by shared code that can't tell a finger
 * from a press by another app, so whoever takes a yes from there asks here first.
 */
class OwnerHand {
    private var down = false
    private var at = -RECENT_MS

    fun touch(action: Int, deviceId: Int, flags: Int, now: Long) {
        if (!madeByFinger(deviceId, flags)) return
        down = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
        at = now
    }

    /** Only real keyboards have a device number above zero. */
    fun key(deviceId: Int, now: Long) { if (deviceId > 0) at = now }

    fun isThere(now: Long): Boolean = down || now - at < RECENT_MS

    private companion object {
        /** From the finger leaving the glass to the button telling the app. */
        const val RECENT_MS = 1_000L
    }
}

/** A click that a service without the owner can't make. */
fun View.onPress(action: () -> Unit) {
    setOnClickListener { action() }
    defaultFocusHighlightEnabled = false // A grey square around round things.
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean =
            if (action == AccessibilityNodeInfo.ACTION_CLICK && !host.context.assistedOwner()) false
            else super.performAccessibilityAction(host, action, args)
    }
}
