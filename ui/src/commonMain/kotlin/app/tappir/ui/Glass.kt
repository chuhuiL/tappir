package app.tappir.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.*
import dev.chrisbanes.haze.glass.*

internal val LocalSource = staticCompositionLocalOf<HazeState?> { null }

/**
 * Bending light takes a graphics chip that can do it. So the app opens with plain surfaces, at once, and then tries the
 * glass for a few frames. Where they come too slowly, on weak phones and on emulators without a graphics card, it stays
 * plain. Nobody waits for a decoration.
 */
object GlassCare {
    /** For pictures of an emulator. */
    var always by mutableStateOf(false)
    internal var on by mutableStateOf(false)
    internal var probe by mutableIntStateOf(0)
    private var tried = false

    internal suspend fun tryOut() {
        if (tried) return
        tried = true
        repeat(3) { withFrameNanos {} }
        on = true
        val gaps = mutableListOf<Long>()
        var last = withFrameNanos { it }
        while (gaps.size < 9 && gaps.count { it > 150 } < 2) {
            probe++ // Draws the page once more, and with it everything that looks through the glass.
            withFrameNanos { gaps += (it - last) / 1_000_000; last = it }
        }
        // The first frame also builds the shaders. That is slow everywhere, and only once.
        on = gaps.count { it > 150 } < 2 && gaps.sorted()[gaps.size / 2] <= 60
    }
}

internal fun Modifier.light(p: Palette, strength: Float) = drawBehind {
    GlassCare.probe
    drawRect(Brush.verticalGradient(listOf(p.raised, p.paper.back)))
    fun spot(x: Float, y: Float, radius: Float, color: Color) {
        val centre = Offset(size.width * x, size.height * y)
        drawRect(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), centre, size.width * radius), alpha = strength)
    }
    spot(.87f, .04f, .82f, p.blue)
    spot(.08f, .92f, .70f, p.cyan)
    spot(1.05f, .76f, .50f, p.violet)
}

internal enum class Glass { Control, Composer, Notice, Fade }

@Composable
internal fun Modifier.glass(kind: Glass = Glass.Control): Modifier {
    val p = palette
    val source = LocalSource.current
    val fade = kind == Glass.Fade
    val composer = kind == Glass.Composer
    val shape = when (kind) {
        Glass.Composer -> RoundedCornerShape(34.dp)
        Glass.Notice -> RoundedCornerShape(24.dp)
        Glass.Control -> RoundedCornerShape(50)
        Glass.Fade -> RoundedCornerShape(0.dp)
    }
    val shadow = if (fade) this else dropShadow(shape, Shadow(
        radius = if (composer) 28.dp else 12.dp, offset = DpOffset(0.dp, if (composer) 8.dp else 3.dp),
        color = Color(0xFF10254F).copy(alpha = if (composer) .13f else .09f),
    ))
    if (source == null || LocalGlassAccessibilitySettings.current.reduceTransparency || !GlassCare.on && !GlassCare.always) {
        return if (fade) background(Brush.verticalGradient(listOf(p.paper.back, Color.Transparent)))
        else shadow.background(p.dense.copy(alpha = 1f), shape).border(.75.dp, p.rim, shape)
    }
    val style = remember(p, kind) {
        GlassStyle.regular.then {
            shape(shape)
            tint(if (fade) Color.Transparent else p.tint)
            // Glass lifts what is behind it towards white. On a dark page that would leave grey milk.
            if (p.dark) whitePoint(.06f)
            fallbackColor(if (fade) Color.Transparent else p.dense)
            rimHighlight(if (fade) 0f else if (p.dark) .4f else .85f, .75.dp, .45f)
            edgeOutline(if (fade) Color.Transparent else p.rim, .6.dp, .85f)
            specularIntensity(if (fade) 0f else if (composer) .10f else .12f)
            chromaMultiplier(1.35f)
            optics {
                copy(
                    refractionStrength = if (fade) 0f else .75f,
                    refractionDisplacement = if (composer) 34.dp else 24.dp,
                    blurRadius = OpticalSizeValue.Fixed(if (fade) 18.dp else if (composer) 26.dp else 16.dp),
                    progressive = if (fade) HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f) else null,
                )
            }
        }
    }
    return shadow.hazeGlass(input = HazeInput.Sources(source), style = style)
}
