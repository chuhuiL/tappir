package app.tappir.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.Origin
import app.tappir.core.contract.Shortcut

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

    val Next = stroke("M9 6 L15 12 L9 18", mirrored = true)
    val Warning = stroke("M10.3 4 Q12 1 13.7 4 L22 18 Q23 20.5 20 20.5 H4 Q1 20.5 2 18 Z M12 9 V13 M12 16.5 v.2")
    val Lock = stroke("M7 10 V7 A5 5 0 0 1 17 7 V10 M6 10 H18 Q20 10 20 12 V19 Q20 21 18 21 H6 Q4 21 4 19 V12 Q4 10 6 10 M12 14 V17")
    val Alarm = symbol("M5 15 A9 9 0 1 0 23 15 A9 9 0 1 0 5 15 M14 10 V15 L17 17 M3 7 L7 3 M21 3 L25 7 M8 22 L6 25 M20 22 L22 25")
    val Message = symbol("M25 13 C25 19 20 23 14 23 Q12 23 10 22 L4 25 L5.5 19 C4 17.5 3 15 3 13 A11 10 0 1 1 25 13 Z M9 13 H9.2 M14 13 H14.2 M19 13 H19.2")
    val Moon = symbol("M24.5 16 A10.8 10.8 0 1 1 12 3.5 A9.2 9.2 0 0 0 24.5 16 Z")
    private val House = symbol("M2 13 L12.6 3.6 Q14 2.4 15.4 3.6 L26 13 M5 11 V22 Q5 24 7 24 H11 V17 Q11 16 12 16 H16 Q17 16 17 17 V24 H21 Q23 24 23 22 V11")
    private val Glasses = symbol("M2 17 L5.5 7 Q6.3 5 8 6 M26 17 L22.5 7 Q21.7 5 20 6 M2 18 A5 5 0 1 0 12 18 A5 5 0 1 0 2 18 M16 18 A5 5 0 1 0 26 18 A5 5 0 1 0 16 18 M12 17 Q14 15 16 17")
    private val Quiet = symbol("M4 3 L25 24 M10 5 Q14 2 18 6 Q21 8 21 14 L22 16 M7 9 C6 17 2 17 4 20 H20 M11 23 Q14 26 17 23")
    private val Sound = symbol("M3 11 H8 L15 5 V23 L8 17 H3 Z M19 10 Q23 14 19 18 M22 6 Q29 14 22 22")
    private val Direction = symbol("M3 13 L24 4 L15 25 L12 16 Z")
    private val Battery = symbol("M9 7 H5 Q2 7 2 10 V18 Q2 21 5 21 H9 M17 7 H20 Q23 7 23 10 V18 Q23 21 20 21 H17 M26 12 V16 M15 4 L9 15 H16 L11 24")
    private val Timer = symbol("M4 16 A10 10 0 1 0 24 16 A10 10 0 1 0 4 16 M11 2 H17 M14 2 V6 M21 9 L24 6 M14 16 L18 12")

    class Tile(val symbol: ImageVector, val fill: Color, val ink: Color)

    fun tile(shortcut: Shortcut, dark: Boolean): Tile? {
        if (shortcut.origin != Origin.BuiltIn) return null
        fun tile(icon: ImageVector, day: Long, night: Long, ink: Long, light: Long) =
            Tile(icon, Color(if (dark) night else day), Color(if (dark) light else ink))
        return when (shortcut.id) {
            "builtin-safe-arrival" -> tile(House, 0xFFE7EFFF, 0xFF172C50, 0xFF2056DC, 0xFF93BEFF)
            "builtin-bedtime" -> tile(Moon, 0xFFEFEBFC, 0xFF282442, 0xFF6844C4, 0xFFC2ADFF)
            "builtin-meeting" -> tile(Quiet, 0xFFE0F3F1, 0xFF143535, 0xFF00796F, 0xFF71E3D3)
            "builtin-for-parents" -> tile(Glasses, 0xFFFAEEE1, 0xFF382B21, 0xFFAB520B, 0xFFFFBC77)
            "builtin-going-out" -> tile(Direction, 0xFFE6F1FB, 0xFF172F43, 0xFF146AAB, 0xFF80D1FF)
            "builtin-save-battery" -> tile(Battery, 0xFFE4F4E7, 0xFF173528, 0xFF14744B, 0xFF8AE0AF)
            "builtin-timer" -> tile(Timer, 0xFFFFE9E6, 0xFF432728, 0xFFB13D32, 0xFFFFAB99)
            "builtin-back-to-normal" -> tile(Sound, 0xFFE9EAFE, 0xFF212C4B, 0xFF4553B9, 0xFFAAB8FF)
            else -> null
        }
    }

    private fun symbol(path: String) = ImageVector.Builder(defaultWidth = 28.dp, defaultHeight = 28.dp, viewportWidth = 28f, viewportHeight = 28f)
        .addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()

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
