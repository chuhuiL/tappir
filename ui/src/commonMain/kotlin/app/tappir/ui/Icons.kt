package app.tappir.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Our own icons: 24 by 24, one stroke width, round ends. The tint comes from where they are used. */
object Icons {
    val Back = stroke("M15 5 L8 12 L15 19", mirrored = true)
    val Close = stroke("M6 6 L18 18 M18 6 L6 18")
    val Go = stroke("M12 19 V5 M6 11 L12 5 L18 11")
    val Settings = stroke("M4 8 H13 M18 8 H20 M4 16 H6 M11 16 H20 M13 8 a2.5 2.5 0 1 0 5 0 a2.5 2.5 0 1 0 -5 0 M6 16 a2.5 2.5 0 1 0 5 0 a2.5 2.5 0 1 0 -5 0")
    val More = fill("M5 10.4 a1.6 1.6 0 1 0 0.01 0 Z M12 10.4 a1.6 1.6 0 1 0 0.01 0 Z M19 10.4 a1.6 1.6 0 1 0 0.01 0 Z")
    val Plus = stroke("M12 5 V19 M5 12 H19")
    val Minus = stroke("M5 12 H19")
    val Check = stroke("M5 12.5 L10 17.5 L19 7")
    val Stop = fill("M8 6 H16 A2 2 0 0 1 18 8 V16 A2 2 0 0 1 16 18 H8 A2 2 0 0 1 6 16 V8 A2 2 0 0 1 8 6 Z")
    val Share = stroke("M12 15 V4 M7.5 8.5 L12 4 L16.5 8.5 M5 14 V18.5 A1.5 1.5 0 0 0 6.5 20 H17.5 A1.5 1.5 0 0 0 19 18.5 V14")
    val Import = stroke("M12 4 V15 M7.5 10.5 L12 15 L16.5 10.5 M5 14 V18.5 A1.5 1.5 0 0 0 6.5 20 H17.5 A1.5 1.5 0 0 0 19 18.5 V14")
    val Edit = stroke("M4.5 19.5 L5.5 15.5 L16 5 L19 8 L8.5 18.5 Z M13.5 7.5 L16.5 10.5")
    val Trash = stroke("M5 7 H19 M9.5 7 V4.5 H14.5 V7 M6.8 7 L7.8 19.5 H16.2 L17.2 7")
    val Mic = stroke("M12 3.5 a3 3 0 0 1 3 3 V11 a3 3 0 0 1 -6 0 V6.5 a3 3 0 0 1 3 -3 Z M6 11 a6 6 0 0 0 12 0 M12 17 V20.5 M9 20.5 H15")
    val Down = stroke("M6 9.5 L12 15.5 L18 9.5")
    val Home = stroke("M4.5 4.5 H10 V10 H4.5 Z M14 4.5 H19.5 V10 H14 Z M4.5 14 H10 V19.5 H4.5 Z M16.75 14 V19.5 M14 16.75 H19.5")
    val Again = stroke("M18.5 8.5 A7.5 7.5 0 1 0 19.5 12 M19 4 V8.7 H14.3")

    private fun stroke(path: String, mirrored: Boolean = false) = build(mirrored) {
        addPath(
            addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }

    private fun fill(path: String) = build(false) { addPath(addPathNodes(path), fill = SolidColor(Color.Black)) }

    private fun build(mirrored: Boolean, draw: ImageVector.Builder.() -> Unit) =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirrored)
            .apply(draw).build()
}
