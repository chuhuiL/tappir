package app.tappir.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.coroutines.coroutineContext
import kotlin.math.cos
import kotlin.math.sin

/** The ball of light that stands for Tappir at work, in the colours that also run around the screen: see Glow.kt in androidApp. */
@Composable
internal fun Orb(moving: Boolean, waiting: Boolean = false, size: Dp = 28.dp) {
    // It starts somewhere in the middle: that is what stays when animations are off.
    var time by remember { mutableFloatStateOf(2.4f) }
    LaunchedEffect(moving) {
        if (!moving || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var last = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { now -> time += (now - last) / 1e9f; last = now }
    }
    val lights = if (waiting) Amber else Blue
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        val ball = Path().apply { addOval(Rect(center, r)) }
        clipPath(ball) {
            drawRect(lights.first())
            lights.drop(1).forEachIndexed { i, color ->
                val a = time * (0.9f - i * 0.17f) * (if (i % 2 == 0) 1 else -1) + i * 2.1f
                val at = center + Offset(cos(a) * r * 0.62f, sin(a * 0.83f + i) * r * 0.62f)
                drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), at, r * 1.15f), r * 1.15f, at)
            }
            // A lamp above to the left, and a rim that catches it: that makes a ball of a disc.
            val lamp = center - Offset(r * 0.3f, r * 0.42f)
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.85f), Color.White.copy(alpha = 0f)), lamp, r * 0.75f), r * 0.75f, lamp)
            drawRect(Brush.radialGradient(0.72f to Color.White.copy(alpha = 0f), 1f to Color.White.copy(alpha = 0.34f), center = center, radius = r))
        }
    }
}

private val Blue = listOf(Color(0xFF2F6BFF), Color(0xFF22D3EE), Color(0xFF7A5CFF), Color(0xFFFF7AB8), Color(0xFF3B82F6))
private val Amber = listOf(Color(0xFFFFA62B), Color(0xFFFFD27A), Color(0xFFFF8A3D), Color(0xFFFFC05C))
