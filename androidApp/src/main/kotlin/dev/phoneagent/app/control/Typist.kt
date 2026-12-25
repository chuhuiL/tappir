package dev.phoneagent.app.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.annotation.TargetApi
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.inputmethod.EditorInfo
import dev.phoneagent.core.contract.Touch
import kotlinx.coroutines.delay

/**
 * Puts text into a field and reads it back. Works for every language, because no keyboard is involved: the field is
 * told its new content, and only if it doesn't listen the text goes in the way a keyboard would send it.
 */
internal class Typist(private val service: AccessibilityService) {

    /** [field] is null in apps without a usable list; the text then goes where the cursor is. [open] taps the field. */
    suspend fun type(field: AccessibilityNodeInfo?, app: String, text: String, open: suspend () -> Boolean, go: () -> Boolean): Touch {
        if (field != null) {
            if (secret(field)) return Touch.Refused
            val elsewhere = if (field.isFocused) null else Elsewhere(cursor(app).takeIf { it != field }, editor())
            val before = content(field)
            if (!go()) return Touch.Refused
            if (!field.isFocused) field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (setText(field, text)) when (readBack(text, before) { content(field) }) {
                Landed.Yes -> return Touch.Sent
                // Cut short or rewritten: typing it again won't help. Gone: a new page took its place, with its own field.
                Landed.Changed -> return if (field.refresh()) Touch.Unsure else typeAtCursor(app, text, elsewhere, go)
                Landed.No -> Unit
            }
            if (!go()) return Touch.Refused
            if (!open()) return Touch.Unsure
            return typeAtCursor(app, text, elsewhere, go)
        }
        return typeAtCursor(app, text, null, go)
    }

    /**
     * The field that had the cursor before another one was asked for, and the keyboard's connection to it. As long as
     * the cursor or the connection is still there, typing would replace what is in the wrong field.
     */
    private class Elsewhere(val field: AccessibilityNodeInfo?, val editor: EditorInfo?)

    private suspend fun typeAtCursor(app: String, text: String, not: Elsewhere?, go: () -> Boolean): Touch {
        val end = SystemClock.uptimeMillis() + 1200
        while (SystemClock.uptimeMillis() < end) {
            val field = cursor(app)
            if (field != null && not != null && field == not.field) {
                delay(60)
                continue
            }
            if (field != null && secret(field)) return Touch.Refused
            val line = if (not?.editor != null && editor() === not.editor) null else line(app)
            if (line != null) {
                if (line.secret) return Touch.Refused
                val before = line.read()
                if (!go()) return Touch.Refused
                line.replace(text)
                return outcome(readBack(text, before) { line.read() ?: field?.let(::content) })
            }
            if (field != null && Build.VERSION.SDK_INT < 33) {
                val before = content(field)
                if (!go()) return Touch.Refused
                if (!setText(field, text)) return Touch.Refused
                return outcome(readBack(text, before) { content(field) })
            }
            delay(60)
        }
        return Touch.Refused
    }

    /** The search, send or return key, pressed through the field itself. */
    fun enter(app: String, go: () -> Boolean): Touch {
        val field = cursor(app)
        val line = line(app)
        if (field != null && secret(field) || line?.secret == true || !go()) return Touch.Refused
        // Through the connection the app hears "search" or "send", the node action only says "enter".
        if (line != null) {
            line.enter()
            return Touch.Sent
        }
        return if (field?.performAction(AccessibilityAction.ACTION_IME_ENTER.id) == true) Touch.Sent else Touch.Refused
    }

    private fun outcome(landed: Landed): Touch = when (landed) {
        Landed.Yes -> Touch.Sent
        Landed.Changed -> Touch.Unsure
        Landed.No -> Touch.Refused
    }

    /** Fields in web pages and newer apps take a moment to show their new content. */
    private suspend fun readBack(wanted: String, before: String?, read: () -> String?): Landed {
        var last: String? = before
        var same = 0
        repeat(10) {
            val now = read()
            if (landed(wanted, before, now) == Landed.Yes) return Landed.Yes
            same = if (now == last) same + 1 else 0
            last = now
            if (now != before && same == 3) return Landed.Changed
            delay(60)
        }
        return landed(wanted, before, last)
    }

    private fun setText(field: AccessibilityNodeInfo, text: String): Boolean = field.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
    )

    /** Null when the field is gone. */
    private fun content(field: AccessibilityNodeInfo): String? = when {
        !field.refresh() -> null
        field.isShowingHintText -> ""
        else -> field.text?.toString().orEmpty()
    }

    private fun secret(n: AccessibilityNodeInfo) = isSecret(
        n.isPassword, n.inputType, n.isEditable, n.viewIdResourceName.orEmpty(), n.hintText?.toString().orEmpty(), n.contentDescription?.toString().orEmpty(),
    )

    private fun cursor(app: String): AccessibilityNodeInfo? =
        service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.refresh() && it.packageName?.toString() == app && it.isEditable }

    private fun editor(): EditorInfo? = if (Build.VERSION.SDK_INT < 33) null else service.inputMethod?.currentInputEditorInfo

    /** The connection a keyboard has to the field with the cursor, if that is in [app]. Services get one since Android 13. */
    private fun line(app: String): Line? {
        if (Build.VERSION.SDK_INT < 33) return null
        val method = service.inputMethod ?: return null
        val connection = method.currentInputConnection ?: return null
        val about = method.currentInputEditorInfo ?: return null
        if (!method.currentInputStarted || about.inputType == 0 || about.packageName != app) return null
        return Line(connection, about)
    }

    @TargetApi(33)
    private class Line(private val to: InputMethod.AccessibilityInputConnection, private val about: EditorInfo) {
        val secret = isSecret(false, about.inputType, true, about.hintText?.toString().orEmpty(), about.label?.toString().orEmpty())

        fun read(): String? = to.getSurroundingText(MOST, MOST, 0)?.text?.toString()

        fun replace(text: String) {
            to.performContextMenuAction(android.R.id.selectAll)
            to.commitText(text, 1, null)
        }

        fun enter() {
            val action = about.imeOptions and EditorInfo.IME_MASK_ACTION
            val plain = action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED ||
                about.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
            if (!plain) {
                to.performEditorAction(action)
                return
            }
            val at = SystemClock.uptimeMillis()
            for (way in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) to.sendKeyEvent(KeyEvent(at, at, way, KeyEvent.KEYCODE_ENTER, 0))
        }

        private companion object {
            const val MOST = 5000
        }
    }
}
