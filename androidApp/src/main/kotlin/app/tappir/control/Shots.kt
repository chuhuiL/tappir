// Parts from OpenPhoneUse, app/src/main/java/com/phoneuse/service/AccessibilityDeviceController.kt, revision c178889af0, MIT. Changed.
package app.tappir.control

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Display as AndroidDisplay
import app.tappir.core.contract.Picture
import app.tappir.core.contract.WindowKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

internal class Shot(val picture: Picture, val outline: Outline)

/** Takes pictures of the display as often as Android allows, and without our own floating windows on them. */
internal class Shots(private val service: AccessibilityService) {
    private val pace = ShotPace(Build.VERSION.SDK_INT)
    private val turn = Mutex()

    suspend fun take(display: Display): Bitmap? = turn.withLock {
        val aside = PhoneControl.ownWindows
        val ours = display.ours + aside?.run { areas() + lights() }.orEmpty().map { it.area() }
        when {
            // Android 14 can photograph single windows, so nothing has to flicker on the screen. But it doesn't list the
            // page behind a dialog, so there our windows have to go for a moment.
            Build.VERSION.SDK_INT >= 34 && (display.hasWholePage || aside == null) -> whole()?.also { cover(it, ours, display) }
            aside != null -> aside.outOfTheWay { whole() }
            else -> whole()?.also { cover(it, ours, display) }
        }
    }

    private suspend fun whole(): Bitmap? {
        repeat(3) {
            delay(pace.waitMs(SystemClock.uptimeMillis()))
            val asked = SystemClock.uptimeMillis()
            val result = ask { service.takeScreenshot(AndroidDisplay.DEFAULT_DISPLAY, EXECUTOR, it) }
            // A call that came too soon doesn't count for the next one. Any other does, also when it failed.
            if (result.error != AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                pace.taken(asked)
                return result.bitmap
            }
            delay(pace.gapMs / 4)
        }
        return null
    }

    /** The app doesn't allow pictures of this window: a bank, a payment, a password page. */
    suspend fun isForbidden(window: Int): Boolean = Build.VERSION.SDK_INT >= 34 &&
        ask { service.takeScreenshotOfWindow(window, EXECUTOR, it) }.let { answer ->
            answer.bitmap?.recycle()
            answer.error == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
        }

    /** Puts what is behind our windows in their place; grey where Android won't show it. */
    private suspend fun cover(whole: Bitmap, ours: List<Area>, display: Display) {
        val areas = ours.map { it.cutTo(display.area) }.filter { it.size > 1 }
        if (areas.isEmpty()) return
        val canvas = Canvas(whole)
        val grey = Paint().apply { color = Color.LTGRAY }
        for (a in areas) canvas.drawRect(a.rect(), grey)
        if (Build.VERSION.SDK_INT < 34) return
        val asked = SystemClock.uptimeMillis()
        // All at once: one after the other they would double the time of a look.
        val behind = coroutineScope {
            display.panes.asReversed().filter { it.info.type != Display.OVERLAY && it.raw.kind != WindowKind.Ours }.mapNotNull { p ->
                val hit = areas.map { it.cutTo(p.area) }.filter { !it.isEmpty }
                if (hit.isEmpty()) null else Triple(p, hit, async { ask { service.takeScreenshotOfWindow(p.raw.id, EXECUTOR, it) }.bitmap })
            }
        }
        // Each window has its own clock. The next look must wait for that one as well, or this place stays grey.
        if (behind.isNotEmpty()) pace.taken(asked)
        for ((p, hit, shot) in behind) {
            val window = shot.await() ?: continue
            val inside = p.area.inPicture(window.width, window.height, isKeyboard = p.raw.kind == WindowKind.Keyboard)
            if (inside != null) for (a in hit) {
                val from = Rect(a.left - p.area.left, a.top - p.area.top, a.right - p.area.left, a.bottom - p.area.top)
                from.offset(inside.left, inside.top)
                canvas.drawBitmap(window, from, a.rect(), null)
            }
            window.recycle()
        }
    }

    private class Answer(val bitmap: Bitmap?, val error: Int = 0)

    private suspend fun ask(call: (AccessibilityService.TakeScreenshotCallback) -> Unit): Answer =
        withTimeoutOrNull(3000) {
            suspendCancellableCoroutine { wait ->
                call(object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(shot: AccessibilityService.ScreenshotResult) {
                        val copy = shot.hardwareBuffer.use { buffer ->
                            Bitmap.wrapHardwareBuffer(buffer, shot.colorSpace)?.let { hard ->
                                hard.copy(Bitmap.Config.ARGB_8888, true).also { hard.recycle() }
                            }
                        }
                        if (wait.isActive) wait.resume(Answer(copy, if (copy == null) -1 else 0)) else copy?.recycle()
                    }

                    override fun onFailure(code: Int) {
                        if (wait.isActive) wait.resume(Answer(null, code))
                    }
                })
            }
        } ?: Answer(null, -1)

    /** Uses up [whole]. [secrets] are painted over: a password that the owner has made visible is still a password. */
    fun encode(whole: Bitmap, secrets: List<Area>): Shot {
        val black = Paint().apply { color = Color.DKGRAY }
        for (a in secrets) Canvas(whole).drawRect(a.rect(), black)
        val scale = minOf(1.0, LONGEST_SIDE.toDouble() / maxOf(whole.width, whole.height))
        val small = Bitmap.createScaledBitmap(whole, (whole.width * scale).toInt(), (whole.height * scale).toInt(), true)
        val jpeg = ByteArrayOutputStream(256 * 1024).also { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        val picture = Picture(jpeg, small.width, small.height)
        val height = maxOf(1, Outline.WIDTH * small.height / small.width)
        val tiny = Bitmap.createScaledBitmap(small, Outline.WIDTH, height, true)
        val pixels = IntArray(tiny.width * tiny.height).also { tiny.getPixels(it, 0, tiny.width, 0, 0, tiny.width, tiny.height) }
        val grey = ByteArray(pixels.size) { i ->
            pixels[i].let { ((Color.red(it) * 3 + Color.green(it) * 6 + Color.blue(it)) / 10).toByte() }
        }
        val outline = Outline(tiny.width, tiny.height, grey)
        if (tiny !== small) tiny.recycle()
        if (small !== whole) small.recycle()
        whole.recycle()
        return Shot(picture, outline)
    }

    private companion object {
        /** More than any model reads today. Whoever sends the picture makes it smaller. */
        const val LONGEST_SIDE = 1600
        val EXECUTOR = Dispatchers.Default.asExecutor()
    }
}

internal fun Area.rect() = Rect(left, top, right, bottom)
