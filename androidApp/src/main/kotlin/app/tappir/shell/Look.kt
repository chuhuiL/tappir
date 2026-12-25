package app.tappir.shell

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.tappir.R
import app.tappir.core.contract.Lang
import java.util.Locale

/**
 * Without the signs that turn the reading direction. With them a page can make "0008 3100 831" look like "138 0013 8000",
 * and the owner would say yes to another number than the one that is used.
 */
fun plain(text: CharSequence): CharSequence =
    text.filterNot { it == '\u061C' || it == '\u200E' || it == '\u200F' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }

/** The same context, but its texts are in the language chosen in the app. */
fun Context.speaking(lang: Lang): Context = createConfigurationContext(
    Configuration(resources.configuration).apply { setLocale(if (lang == Lang.Zh) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH) },
)

/**
 * Colours and building blocks of the small windows and sheets. Plain views, not Compose: these windows have no activity
 * around them, must be there at once, and need the raw touch events.
 */
class Look(val context: Context) {
    // The same in light and in dark mode, see [Glass]. The colours are those of the dark half of the app's own screens.
    val field = 0xFF1E2C54.toInt()
    val ink = 0xFFF2F5FF.toInt()
    val quiet = 0xFFA9B7CF.toInt()
    val accent = 0xFF8CBAFF.toInt()
    val onAccent = 0xFF081632.toInt()
    val stop = 0xFFFFABAF.toInt()
    val stopField = 0xFF26345C.toInt()

    fun glass(radius: Int, light: IntArray? = null) = context.resources.displayMetrics.density.let { Glass(radius * it, it, light) }

    /** Round, with the square that every player has. The whole 48 dp take the finger. */
    fun stopButton(action: () -> Unit) = ImageButton(context, null, 0, 0).apply {
        setImageResource(R.drawable.shell_ic_stop)
        setColorFilter(stop)
        contentDescription = word(R.string.shell_stop)
        background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), box(stopField, 24), null), dp(5))
        scaleType = ImageView.ScaleType.CENTER
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        onPress(action)
    }

    /** Then things stand below each other that otherwise share a line. */
    val largeText = context.resources.configuration.fontScale >= 1.3f

    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun word(id: Int): String = context.getString(id)

    fun box(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun text(words: CharSequence, size: Float, color: Int = ink, bold: Boolean = false, lines: Int = Int.MAX_VALUE) =
        TextView(context).apply {
            text = plain(words)
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, 600, false)
            if (lines != Int.MAX_VALUE) {
                maxLines = lines
                ellipsize = TextUtils.TruncateAt.END
            }
        }

    enum class Kind { Main, Stop, Plain }

    /** At least 48 dp high, also with the largest text. */
    fun button(words: CharSequence, kind: Kind, action: () -> Unit) = Button(context, null, 0, 0).apply {
        val (fill, letters) = when (kind) {
            Kind.Main -> accent to onAccent
            Kind.Stop -> stopField to stop
            Kind.Plain -> field to ink
        }
        text = plain(words)
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        setTextColor(letters)
        gravity = Gravity.CENTER
        minWidth = dp(52)
        minHeight = dp(48)
        // A little lower than what takes the finger.
        background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(letters and 0x00FFFFFF or 0x33000000), box(fill, 24), null), 0, dp(3), 0, dp(3))
        setPadding(dp(17), dp(6), dp(17), dp(6))
        isClickable = true
        isFocusable = true
        onPress(action)
    }

    fun column(vararg children: View, gap: Int = 0) = stack(LinearLayout.VERTICAL, children.asList(), gap)

    fun row(vararg children: View, gap: Int = 0) = stack(LinearLayout.HORIZONTAL, children.asList(), gap).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun stack(direction: Int, children: List<View>, gap: Int) = LinearLayout(context).apply {
        orientation = direction
        children.forEachIndexed { i, child ->
            val size = child.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(if (direction == LinearLayout.VERTICAL) -1 else WRAP_CONTENT, WRAP_CONTENT)
            if (i > 0) if (direction == LinearLayout.VERTICAL) size.topMargin = dp(gap) else size.marginStart = dp(gap)
            addView(child, size)
        }
    }

    /** Two buttons side by side, or one above the other when the text is too large for that. */
    fun buttons(vararg buttons: View): View = object : LinearLayout(context) {
        private var stacked: Boolean? = null

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val room = MeasureSpec.getSize(widthSpec) - dp(10) * (childCount - 1)
            var widest = 0
            for (i in 0 until childCount) {
                val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                getChildAt(i).measure(free, free)
                widest = maxOf(widest, getChildAt(i).measuredWidth)
            }
            arrange(widest * childCount > room)
            super.onMeasure(widthSpec, heightSpec)
        }

        private fun arrange(high: Boolean) {
            if (stacked == high) return
            stacked = high
            orientation = if (high) VERTICAL else HORIZONTAL
            for (i in 0 until childCount) {
                getChildAt(i).layoutParams = if (high) LinearLayout.LayoutParams(-1, WRAP_CONTENT).apply { if (i > 0) topMargin = dp(8) }
                else LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(10) }
            }
        }
    }.apply { buttons.forEach { addView(it) } }

    /** Side by side, and on to the next line when a line is full. */
    fun flow(views: List<View>): View = object : ViewGroup(context) {
        private val gap = dp(8)

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val width = MeasureSpec.getSize(widthSpec)
            measureChildren(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(width, walk(width) { _, _, _ -> })
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            walk(right - left) { child, x, y -> child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight) }
        }

        /** Returns the height. */
        private fun walk(width: Int, place: (View, Int, Int) -> Unit): Int {
            var x = 0
            var y = 0
            var line = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (x > 0 && x + child.measuredWidth > width) {
                    x = 0
                    y += line + gap
                    line = 0
                }
                place(child, x, y)
                x += child.measuredWidth + gap
                line = maxOf(line, child.measuredHeight)
            }
            return y + line
        }
    }.apply { views.forEach { addView(it) } }

    /** Scrolls once its content is higher than [share] of the display. */
    fun scroller(content: View, share: Float) = object : ScrollView(context) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val most = (context.resources.displayMetrics.heightPixels * share).toInt()
            val room = MeasureSpec.getSize(heightSpec).takeIf { MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED } ?: most
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(minOf(most, room), MeasureSpec.AT_MOST))
        }
    }.apply {
        isVerticalFadingEdgeEnabled = true
        addView(content)
    }
}

/** Takes the rest of the row. */
fun <T : View> T.wide(): T = apply { layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
