package app.tappir.shell

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RuntimeShader
import android.graphics.SweepGradient
import android.os.Build
import android.os.PowerManager
import android.view.Choreographer
import android.view.Gravity
import android.view.RoundedCorner
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.annotation.RequiresApi
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.Ending
import app.tappir.core.contract.Phase
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** What the light around the screen tells. The colours follow the mark: amber is ours, and red stays with Stop. */
enum class GlowMood(internal val colors: IntArray, internal val speed: Float, internal val breath: Float, internal val strength: Float) {
    /** It hears you. The light swells with the voice. */
    Listening(intArrayOf(0xFF18CFE0.toInt(), 0xFF3D8BFF.toInt(), 0xFF7A5CFF.toInt(), 0xFF2EDDA6.toInt()), 0.16f, 0f, 1f),
    /** It has the phone. */
    Working(intArrayOf(0xFFFFA62B.toInt(), 0xFFFF4D79.toInt(), 0xFF7A5CFF.toInt(), 0xFF18CFE0.toInt()), 0.10f, 0.12f, 0.92f),
    /** It waits for you: one colour, slow, nothing moves around. */
    Waiting(intArrayOf(0xFFFFA62B.toInt(), 0xFFFFC05C.toInt(), 0xFFFFA62B.toInt(), 0xFFFFC05C.toInt()), 0.02f, 0.45f, 0.85f),
    /** Once around in green, then gone. */
    Done(intArrayOf(0xFF1FD18F.toInt(), 0xFF6BE3A0.toInt(), 0xFF1FD18F.toInt(), 0xFFA8F5CF.toInt()), 0.5f, 0f, 1f),
}

/** Null: no light. */
fun glowOf(state: AgentState, hearing: Boolean = false): GlowMood? = when {
    hearing -> GlowMood.Listening
    state.phase == Phase.Thinking || state.phase == Phase.Acting || state.phase == Phase.Checking -> GlowMood.Working
    state.phase == Phase.Asking || state.phase == Phase.HandedOver || state.phase == Phase.Paused -> GlowMood.Waiting
    state.phase == Phase.Finished && (state.ending as? Ending.Done)?.certain == true -> GlowMood.Done
    else -> null
}

/**
 * The light along the edges of the display while Tappir has the phone. Four narrow windows, never one large one: some
 * makers switch an accessibility service off when it covers the screen. They take no touches, so a finger and the
 * agent's own gestures go straight through. Main thread only.
 */
class Glow(private val host: AccessibilityService) {
    private val manager = host.getSystemService(WindowManager::class.java)
    private val density = host.resources.displayMetrics.density
    /** Read from other threads too, so it is replaced and never changed. */
    @Volatile private var strips = emptyList<Strip>()
    private val light = Light()
    private var asked: GlowMood? = null
    private var mood: GlowMood? = null
    private var last = 0L
    private val clock = Choreographer.getInstance()
    private val tick = Choreographer.FrameCallback(::frame)
    private val goOut = Runnable { if (mood == GlowMood.Done) turnTo(null) }

    /** 0..1, how loud the voice is right now. */
    var level = 0f

    /** Without motion the light still stands there: owners who switched animations off, and a phone that saves power. */
    private val still get() = !ValueAnimator.areAnimatorsEnabled() || host.getSystemService(PowerManager::class.java).isPowerSaveMode

    fun show(next: GlowMood?) {
        if (next == asked) return
        asked = next
        // The last round belongs to a light that is there. Nobody needs it an hour later, back from another screen.
        if (next != GlowMood.Done || strips.isNotEmpty()) turnTo(next)
    }

    private fun turnTo(next: GlowMood?) {
        mood = next
        if (next != null && strips.isEmpty()) strips = open()
        if (strips.isEmpty()) return
        clock.removeFrameCallback(tick)
        strips.first().removeCallbacks(goOut)
        if (next == GlowMood.Done) strips.first().postDelayed(goOut, DONE_MS)
        if (!still) {
            last = 0
            clock.postFrameCallback(tick)
        } else if (next == null) {
            putAway()
        } else {
            light.jump(next)
            strips.forEach(View::invalidate)
        }
    }

    /** Where the light is, in display pixels. Any thread. */
    fun areas(): List<Rect> = strips.map { it.area }

    val views: List<View> get() = strips

    fun close() {
        asked = null
        mood = null
        putAway()
    }

    private fun putAway() {
        clock.removeFrameCallback(tick)
        for (strip in strips) {
            try {
                manager.removeViewImmediate(strip)
            } catch (_: IllegalArgumentException) {
                // The service has gone, and its windows with it.
            }
        }
        strips = emptyList()
        light.jump(null)
    }

    private fun frame(nanos: Long) {
        val now = nanos / 1_000_000
        light.move(mood, level, if (last == 0L) 0f else (now - last) / 1000f)
        last = now
        strips.forEach(View::invalidate)
        if (mood == null && light.gone) return putAway()
        // A slow light looks smooth at 30 pictures a second, for half the work.
        clock.postFrameCallbackDelayed(tick, FRAME_MS)
    }

    @SuppressLint("RtlHardcoded") // Edges of the glass, whatever way the language reads.
    private fun open(): List<Strip> {
        val full = manager.maximumWindowMetrics.bounds
        val (w, h) = full.width() to full.height()
        val side = (SIDE_DP * density).toInt()
        val end = (END_DP * density).toInt()
        light.fit(w, h, radius(), density)
        return listOf(Rect(0, 0, w, end), Rect(0, h - end, w, h), Rect(0, end, side, h - end), Rect(w - side, end, w, h - end)).mapNotNull { area ->
            val view = Strip(host, area, light)
            val place = LayoutParams(
                area.width(), area.height(), area.left, area.top, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
                title = "${host.packageName} glow"
            }
            try {
                manager.addView(view, place)
                view
            } catch (_: WindowManager.BadTokenException) {
                null // The service is going away. Then there is nothing to show either.
            }
        }
    }

    private fun radius(): Float {
        if (Build.VERSION.SDK_INT < 31) return 0f
        val insets = manager.maximumWindowMetrics.windowInsets
        return listOf(RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT, RoundedCorner.POSITION_BOTTOM_LEFT, RoundedCorner.POSITION_BOTTOM_RIGHT)
            .maxOf { insets.getRoundedCorner(it)?.radius ?: 0 }.toFloat()
    }

    /** One edge of the picture that all four share. */
    @SuppressLint("ViewConstructor")
    private class Strip(context: Context, val area: Rect, private val light: Light) : View(context) {
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        override fun onDraw(canvas: Canvas) {
            canvas.translate(-area.left.toFloat(), -area.top.toFloat())
            light.draw(canvas, area)
        }
    }

    private companion object {
        const val SIDE_DP = 28
        /** Taller than the sides, so that the bend of a round corner fits in. */
        const val END_DP = 36
        const val DONE_MS = 1_100L
        const val FRAME_MS = 20L
    }
}

/** The state of the light, and how it is painted. Everything moves towards its mood instead of jumping there. */
internal class Light {
    private var w = 1f
    private var h = 1f
    private var radius = 0f
    private var dp = 1f
    private val now = FloatArray(12)
    private var turn = 0f
    private var time = 0f
    private var loud = 0f
    private var strength = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shader = if (Build.VERSION.SDK_INT >= 33) RuntimeShader(AGSL) else null

    val gone get() = strength < 0.01f

    fun fit(width: Int, height: Int, radius: Float, density: Float) { w = width.toFloat(); h = height.toFloat(); this.radius = radius; dp = density }

    fun jump(mood: GlowMood?) {
        strength = mood?.strength ?: 0f
        loud = 0f
        mood?.let { m -> for (i in now.indices) now[i] = channel(m, i) }
    }

    fun move(mood: GlowMood?, level: Float, seconds: Float) {
        if (gone && mood != null) for (i in now.indices) now[i] = channel(mood, i)
        fun near(from: Float, to: Float, tau: Float) = to + (from - to) * exp(-seconds / tau)
        time += seconds
        turn = (turn + seconds * (mood?.speed ?: 0.1f)) % 1f
        loud = near(loud, if (mood == GlowMood.Listening) level.coerceIn(0f, 1f) else 0f, 0.09f)
        val breath = mood?.breath ?: 0f
        val wanted = (mood?.strength ?: 0f) * (1f - breath * (0.5f + 0.5f * sin(time * 2f * PI.toFloat() / BREATH_S)))
        strength = near(strength, wanted, if (mood == null) 0.18f else 0.25f)
        if (mood != null) for (i in now.indices) now[i] = near(now[i], channel(mood, i), 0.3f)
    }

    private fun channel(m: GlowMood, i: Int): Float = m.colors[i / 3].let { c -> when (i % 3) { 0 -> Color.red(c); 1 -> Color.green(c); else -> Color.blue(c) } } / 255f

    fun draw(canvas: Canvas, area: Rect) {
        if (strength <= 0f) return
        if (Build.VERSION.SDK_INT >= 33) withShader(canvas, area) else withStrokes(canvas)
    }

    @RequiresApi(33)
    private fun withShader(canvas: Canvas, area: Rect) {
        val s = shader ?: return
        s.setFloatUniform("size", w, h)
        s.setFloatUniform("radius", radius)
        s.setFloatUniform("dp", dp)
        s.setFloatUniform("turn", turn)
        s.setFloatUniform("time", time)
        s.setFloatUniform("loud", loud)
        s.setFloatUniform("strength", strength)
        for (k in 0..3) s.setFloatUniform("c$k", now[k * 3], now[k * 3 + 1], now[k * 3 + 2])
        paint.shader = s
        canvas.drawRect(area, paint)
    }

    /** Android 11 and 12: the same colours in a few soft lines. */
    private fun withStrokes(canvas: Canvas) {
        val colors = IntArray(5) { i -> (i % 4).let { Color.rgb(now[it * 3], now[it * 3 + 1], now[it * 3 + 2]) } }
        paint.shader = SweepGradient(w / 2, h / 2, colors, null).apply { setLocalMatrix(Matrix().apply { setRotate(turn * 360f, w / 2, h / 2) }) }
        paint.style = Paint.Style.STROKE
        for ((width, alpha) in listOf(44f to 0.14f, 28f to 0.22f, 14f to 0.36f, 5f to 0.8f)) {
            paint.strokeWidth = width * dp * (1f + 0.5f * loud)
            paint.alpha = (255 * alpha * strength).toInt()
            canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
        }
    }

    private companion object {
        const val BREATH_S = 2.6f

        /** d: how far inside the glass. a: how far around it. Both decide the colour, only d the brightness. */
        const val AGSL = """
            uniform float2 size; uniform float radius; uniform float dp; uniform float turn; uniform float time;
            uniform float loud; uniform float strength;
            uniform float3 c0; uniform float3 c1; uniform float3 c2; uniform float3 c3;
            float3 around(float x) {
                float p = fract(x) * 4.0;
                float3 a = mix(c0, c1, smoothstep(0.0, 1.0, p));
                a = mix(a, c2, smoothstep(1.0, 2.0, p));
                a = mix(a, c3, smoothstep(2.0, 3.0, p));
                return mix(a, c0, smoothstep(3.0, 4.0, p));
            }
            half4 main(float2 xy) {
                float2 half_ = size * 0.5;
                float2 q = abs(xy - half_) - half_ + radius;
                float d = max(radius - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0), 0.0);
                float2 n = (xy - half_) / half_;
                float a = atan(n.y, n.x) / 6.2831853;
                float wave = 0.5 + 0.25 * sin(a * 18.849556 + time * 1.7) + 0.25 * sin(a * 31.415927 - time * 2.3);
                float wide = dp * (4.5 + 5.0 * wave + 6.0 * loud * (0.6 + 0.4 * wave));
                float soft = exp(-d / wide);
                float line = 1.0 - smoothstep(0.6 * dp, 2.4 * dp, d);
                float end = 1.0 - smoothstep(16.0 * dp, 27.0 * dp, d);
                float light = clamp(soft * 0.95 + line * 0.5, 0.0, 1.0) * end * strength;
                float3 color = around(a + turn + d / (90.0 * dp));
                color = mix(color, float3(1.0), line * 0.15);
                return half4(half3(color * light), half(light));
            }
        """
    }
}
