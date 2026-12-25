package app.tappir.shell

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.PowerManager
import android.view.Choreographer
import android.view.View
import android.widget.TextView
import kotlin.math.min

/** The colours that flow in the light around the screen, in the orb and along the edge of the pill: one light, three places. */
fun colorsOf(tone: Tone): IntArray = when (tone) {
    Tone.Busy -> GlowMood.Working.colors
    Tone.Waiting, Tone.Unsure -> GlowMood.Waiting.colors
    Tone.Good -> GlowMood.Done.colors
    Tone.Bad -> intArrayOf(0xFFFF6E7F.toInt(), 0xFFC23A52.toInt(), 0xFFFF9FA8.toInt(), 0xFF8A2A45.toInt())
    Tone.Still -> intArrayOf(0xFFE3EAFB.toInt(), 0xFF8493C4.toInt(), 0xFFC4D0F0.toInt(), 0xFF5D6C9E.toInt())
}

/** Owners who switched animations off, and a phone that saves power, get the same light standing still. */
fun Context.standsStill() = !ValueAnimator.areAnimatorsEnabled() || getSystemService(PowerManager::class.java).isPowerSaveMode

/** Calls [move] about 30 times a second with the seconds since the start, while its view is on a window and [on]. */
class Beat(private val view: View, private val move: (Float) -> Unit) : View.OnAttachStateChangeListener {
    private val clock = Choreographer.getInstance()
    private val tick = Choreographer.FrameCallback(::frame)
    private var begun = 0L
    var on = false
        set(value) {
            field = value
            restart()
        }

    init { view.addOnAttachStateChangeListener(this) }

    override fun onViewAttachedToWindow(v: View) = restart()
    override fun onViewDetachedFromWindow(v: View) = clock.removeFrameCallback(tick)

    private fun restart() {
        clock.removeFrameCallback(tick)
        if (on && view.isAttachedToWindow && !view.context.standsStill()) clock.postFrameCallback(tick)
    }

    private fun frame(nanos: Long) {
        if (begun == 0L) begun = nanos
        move((nanos - begun) / 1e9f)
        clock.postFrameCallbackDelayed(tick, 20)
    }
}

/**
 * What all our windows over other apps are made of: dark glass, in light and in dark mode, so that nobody takes them for
 * a part of the app below. With [light] a thin line of these colours runs along the edge.
 */
class Glass(private val radius: Float, private val dp: Float, private val light: IntArray? = null) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val turned = Matrix()
    private var sweep: SweepGradient? = null
    private var highlight: LinearGradient? = null

    /** Once around is 1. */
    var turn = 0f
        set(value) {
            field = value
            invalidateSelf()
        }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        val (top, bottom) = bounds.top.toFloat() to bounds.bottom.toFloat()
        fill.shader = LinearGradient(0f, top, 0f, bottom, TOP, BOTTOM, Shader.TileMode.CLAMP)
        highlight = LinearGradient(0f, top, 0f, bottom, 0x38FFFFFF, 0x12FFFFFF, Shader.TileMode.CLAMP)
        sweep = light?.let { SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(), it + it[0], null) }
    }

    override fun draw(canvas: Canvas) {
        val r = min(radius, bounds.height() / 2f)
        fun outline(width: Float, alpha: Int) {
            edge.strokeWidth = width
            edge.alpha = alpha
            val half = width / 2
            canvas.drawRoundRect(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half, r - half, r - half, edge)
        }
        canvas.drawRoundRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), r, r, fill)
        edge.shader = highlight
        outline(dp, 255)
        val colors = sweep ?: return
        turned.setRotate(turn * 360f, bounds.exactCenterX(), bounds.exactCenterY())
        colors.setLocalMatrix(turned)
        edge.shader = colors
        outline(1.25f * dp, 190)
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, min(radius, bounds.height() / 2f))
    override fun setAlpha(alpha: Int) { fill.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { fill.colorFilter = filter }
    @Deprecated("Android asks for it")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val TOP = 0xFF1A2858.toInt()
        const val BOTTOM = 0xFF0A1232.toInt()
    }
}

/** A small ball of moving light: Tappir itself. */
@SuppressLint("ViewConstructor")
class Orb(context: Context, private val colors: IntArray) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shader = if (Build.VERSION.SDK_INT >= 33) RuntimeShader(AGSL) else null
    private val turned = Matrix()

    /** Seconds. It starts somewhere in the middle, because the first moment is the one that a still phone keeps. */
    var time = 0f
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val (x, y) = width / 2f to height / 2f
        val r = min(x, y)
        val t = time + 2.4f
        if (Build.VERSION.SDK_INT >= 33 && shader != null) {
            shader.setFloatUniform("size", width.toFloat(), height.toFloat())
            shader.setFloatUniform("time", t)
            colors.forEachIndexed { i, c -> shader.setColorUniform("c$i", c) }
            paint.shader = shader
            canvas.drawPaint(paint)
            return
        }
        // Android 11 and 12: a turning ring of colours with a light in it.
        paint.shader = SweepGradient(x, y, colors + colors[0], null).apply { setLocalMatrix(turned.apply { setRotate(t * 50, x, y) }) }
        canvas.drawCircle(x, y, r * 0.84f, paint)
        paint.shader = RadialGradient(x - r * 0.25f, y - r * 0.3f, r, 0xB0FFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r * 0.84f, paint)
    }

    private companion object {
        const val AGSL = """
            uniform float2 size; uniform float time;
            layout(color) uniform half4 c0; layout(color) uniform half4 c1; layout(color) uniform half4 c2; layout(color) uniform half4 c3;
            half4 main(float2 xy) {
                float2 uv = (xy - size * 0.5) / (min(size.x, size.y) * 0.5);
                float d = length(uv) / 0.84;
                float4 far = float4(
                    distance(uv, 0.62 * float2(cos(time * 0.90), sin(time * 0.74))),
                    distance(uv, 0.62 * float2(cos(time * 0.66 + 2.1), sin(time * 0.92 + 1.6))),
                    distance(uv, 0.58 * float2(cos(time * -0.78 + 3.9), sin(time * 0.58 + 3.4))),
                    distance(uv, 0.60 * float2(cos(time * 0.52 + 5.2), sin(time * -0.84 + 5.0))));
                float4 w = exp(-far * far * 3.4);
                float3 color = (float3(c0.rgb) * w.x + float3(c1.rgb) * w.y + float3(c2.rgb) * w.z + float3(c3.rgb) * w.w) / (w.x + w.y + w.z + w.w);
                float2 lamp = uv - float2(-0.24, -0.30);
                color = mix(color, float3(1.0), 0.62 * exp(-dot(lamp, lamp) * 5.5));
                color *= 1.0 - 0.30 * smoothstep(0.55, 1.25, length(lamp));
                color += 0.16 * smoothstep(0.80, 1.0, d);
                float ball = 1.0 - smoothstep(0.96, 1.02, d);
                float halo = 0.45 * exp(-max(d - 1.0, 0.0) * 9.0) * (1.0 - smoothstep(1.05, 1.19, d)) * (1.0 - ball);
                float alpha = ball + halo;
                return half4(half3(clamp(color, 0.0, 1.0) * alpha), half(alpha));
            }
        """
    }
}

/** A gleam runs over the words while the agent works. */
class Gleam(private val words: TextView) {
    private val at = Matrix()
    private var shader: LinearGradient? = null
    private var width = 0f

    fun move(seconds: Float) {
        val wide = words.width.toFloat()
        if (wide <= 0f) return
        if (shader == null || width != wide) {
            width = wide
            val ink = words.currentTextColor
            val soft = ink and 0x00FFFFFF or 0x9E000000.toInt()
            shader = LinearGradient(0f, 0f, wide * 0.7f, 0f, intArrayOf(soft, ink, soft), null, Shader.TileMode.CLAMP)
        }
        // Then a short rest, so that it doesn't flicker.
        at.setTranslate(wide * (-0.7f + 1.7f * min(1f, seconds % 2.6f / 1.9f)), 0f)
        shader?.setLocalMatrix(at)
        words.paint.shader = shader
        words.invalidate()
    }
}
