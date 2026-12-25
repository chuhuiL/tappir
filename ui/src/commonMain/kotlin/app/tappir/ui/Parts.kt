package app.tappir.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.toSize
import app.tappir.ui.resources.Res
import app.tappir.ui.resources.back
import app.tappir.ui.resources.more_below
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal val Edge = 20.dp
private val ReadingWidth = 640.dp

/** A tap with our ripple. [label] tells a screen reader what the tap does. */
@Composable
fun Modifier.tap(label: String? = null, role: Role? = Role.Button, enabled: Boolean = true, scale: Float = .98f, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val zoom by animateFloatAsState(if (pressed) scale else 1f, if (pressed) tween(80) else spring(.82f, 700f))
    val focus = palette.primary
    return graphicsLayer { scaleX = zoom; scaleY = zoom }.drawWithContent {
        drawContent()
        if (pressed) drawRect(Color.Black.copy(alpha = .05f))
        if (focused) {
            val line = 2.dp.toPx()
            val corner = minOf(14.dp.toPx(), size.minDimension / 2)
            drawRoundRect(focus, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(corner), Stroke(line))
        }
    }.clickable(source, null, enabled, label, role, onClick)
}

/** Lets the ripple of a row reach past its text on both sides, while the text stays in line with everything else. */
fun Modifier.bleed(by: Dp = 12.dp): Modifier = layout { measurable, constraints ->
    val side = by.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = 2 * side))
    layout(placeable.width - 2 * side, placeable.height) { placeable.place(-side, 0) }
}

/** A short message above the bottom controls, with at most one way back. */
class Notice(val text: String, val action: String? = null, val onAction: () -> Unit = {})

class Notices {
    var now by mutableStateOf<Notice?>(null)
        private set

    fun show(notice: Notice) { now = notice }

    fun hide(notice: Notice) { if (now === notice) now = null }
}

val LocalNotices = staticCompositionLocalOf { Notices() }

/** Leave room to scroll all the way past both moving edges, including a notice or a growing composer. */
@OptIn(ExperimentalFoundationApi::class)
private class ClearView(val top: Float, val bottom: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = containerSize - bottom
        return when {
            size > end - top -> offset - top
            offset < top -> offset - top
            offset + size > end -> offset + size - end
            else -> 0f
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Page(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    backIcon: ImageVector = Icons.Back,
    actions: (@Composable RowScope.() -> Unit)? = null,
    scroll: ScrollState = rememberScrollState(),
    paperWidth: Dp = ReadingWidth,
    bottom: (@Composable () -> Unit)? = null,
    wideBottom: Boolean = false,
    header: (@Composable RowScope.() -> Unit)? = null,
    panel: (@Composable () -> Unit)? = null,
    light: Float = .5f,
    paper: @Composable ColumnScope.() -> Unit,
) {
    // Each half of a page transition owns a source. Never capture the controls in their own glass.
    val source = rememberHazeState()
    val density = LocalDensity.current
    var top by remember { mutableStateOf(0) }
    var foot by remember { mutableStateOf(0) }
    val safe = WindowInsets.safeDrawing
    // What the controls and the system bars cover at each end, the keyboard included.
    val above = top + safe.getTop(density)
    val below = foot + safe.getBottom(density)
    val clear = remember(above, below) { ClearView(above.toFloat(), below.toFloat()) }
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) {}) {
        val margin = if (maxWidth < 360.dp) 16.dp else Edge
        // The light and the page go on behind the system bars, so that nothing ends in a hard line.
        Box(Modifier.fillMaxSize().hazeSource(source).background(tone.back).light(palette, light)) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(safe.only(WindowInsetsSides.Horizontal))) {
                if (panel != null) Box(Modifier.fillMaxSize().padding(top = with(density) { above.toDp() }, bottom = with(density) { below.toDp() }), Alignment.TopCenter) { panel() }
                else CompositionLocalProvider(LocalBringIntoViewSpec provides clear) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = margin)
                            .padding(top = with(density) { above.toDp() } + 12.dp, bottom = with(density) { below.toDp() } + 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { Column(Modifier.widthIn(max = paperWidth).fillMaxWidth(), content = paper) }
                }
            }
            // The page pales towards the controls at its end. Inside the source, so that the glass shows it as well.
            if (bottom != null && scroll.canScrollForward) Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(with(density) { below.toDp() } + 36.dp)
                    .background(Brush.verticalGradient(0f to tone.back.copy(alpha = 0f), .32f to tone.back.copy(alpha = .88f), 1f to tone.back.copy(alpha = .96f))),
            )
        }
        CompositionLocalProvider(LocalSource provides source) {
            if (scroll.value > 0) Box(Modifier.fillMaxWidth().height(with(density) { above.toDp() } + 8.dp).glass(Glass.Fade))
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(safe)) {
                val limit = (maxHeight - with(density) { top.toDp() } - 72.dp).coerceAtLeast(72.dp)
                Row(
                    Modifier.align(Alignment.TopCenter).widthIn(max = paperWidth + margin * 2).fillMaxWidth().onSizeChanged { top = it.height }.testTag("navigation")
                        .heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (header != null) header()
                    else {
                        if (onBack != null) Row(Modifier.glass()) { IconKey(backIcon, stringResource(Res.string.back), onBack) }
                        Text(
                            title.orEmpty(), Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() }, tone.text,
                            style = if (onBack == null) type.display else type.title,
                        )
                        if (actions != null) Row(Modifier.glass(), content = actions)
                    }
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).widthIn(max = ReadingWidth + 40.dp).fillMaxWidth()
                        .heightIn(max = limit).onSizeChanged { foot = it.height }.testTag("floating")
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.weight(1f, fill = false)) { NoticeBar(Modifier.fillMaxWidth()) }
                    // Keys end where the cards of the page end. The composer is wider, it floats above them.
                    if (bottom != null) Box(Modifier.fillMaxWidth().padding(horizontal = if (wideBottom) 0.dp else margin - 12.dp).pointerInput(Unit) {}) { bottom() }
                }
            }
        }
    }
}

/** What has to be read before a key is pressed lies on a sheet of its own, never on glass. */
@Composable
internal fun Panel(modifier: Modifier = Modifier, inside: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    val here = tone
    val shape = RoundedCornerShape(32.dp)
    CompositionLocalProvider(LocalTone provides Tone(here.card, here.card, here.text, here.soft, here.line)) {
        Column(
            modifier.fillMaxWidth().dropShadow(shape, Shadow(radius = 36.dp, color = Color(0xFF10254F).copy(alpha = .16f), offset = DpOffset(0.dp, 12.dp)))
                .background(here.card, shape).border(.5.dp, palette.edge, shape).padding(inside),
            content = content,
        )
    }
}

/** Set in a window so low that a text and its keys don't both fit: then all of it scrolls together, with this state. */
internal val LocalWholeScroll = staticCompositionLocalOf<ScrollState?> { null }

/** Text that may scroll, and under it the buttons, which are always in reach. */
@Composable
fun ActionColumn(text: (@Composable ColumnScope.() -> Unit)? = null, buttons: @Composable ColumnScope.() -> Unit) {
    if (LocalWholeScroll.current != null) return Column(Modifier.fillMaxWidth()) {
        if (text != null) { text(); Spacer(Modifier.height(18.dp)) }
        buttons()
    }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val sliver = with(LocalDensity.current) { 10.dp.roundToPx() } // Less than that can't hide a line.
    val more by remember(scroll, sliver) { derivedStateOf { scroll.maxValue != Int.MAX_VALUE && scroll.maxValue - scroll.value > sliver } }
    Column(Modifier.fillMaxWidth()) {
        if (text != null) {
            Box(Modifier.weight(1f, fill = false)) {
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 4.dp), content = text)
                // The text can end exactly at a line. Without a word nobody would know that there is more to read before a yes.
                if (more) Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(tone.back).heightIn(min = 48.dp)
                        .tap { scope.launch { scroll.animateScrollBy(scroll.viewportSize * 0.7f) } }.padding(horizontal = 4.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    Text(stringResource(Res.string.more_below), color = palette.primary, style = type.body.copy(fontWeight = type.title.fontWeight))
                    Icon(Icons.Down, null, Modifier.size(20.dp.grown()), palette.primary)
                }
            }
            Spacer(Modifier.height(18.dp))
        }
        buttons()
    }
}

@Composable
private fun NoticeBar(modifier: Modifier) {
    val notices = LocalNotices.current
    val notice = notices.now
    var last by remember { mutableStateOf(notice) }
    if (notice != null) last = notice
    val patience = LocalAccessibilityManager.current
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        // Screen reader and switch users get as long as their system settings ask for.
        val base = if (notice.action != null) 8000L else 5000L
        delay(patience?.calculateRecommendedTimeoutMillis(base, containsText = true, containsControls = notice.action != null) ?: base)
        notices.hide(notice)
    }
    AnimatedVisibility(notice != null, modifier, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        val shown = last ?: return@AnimatedVisibility
        Row(
            Modifier.fillMaxWidth().padding(bottom = 12.dp).glass(Glass.Notice).verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(shown.text, Modifier.weight(1f).padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, tone.text, style = type.body)
            // It takes a moment to leave. A second tap in that time must not undo twice.
            if (shown.action != null) TextKey(shown.action) { if (notices.now === shown) { notices.hide(shown); shown.onAction() } }
        }
    }
}

enum class Weight { Main, Plain, Stop, Danger }

/** Main is highlighted: at most one on a screen. Stop is the only red thing in the app. */
@Composable
fun BigKey(
    text: String, modifier: Modifier = Modifier, weight: Weight = Weight.Main, icon: ImageVector? = null, enabled: Boolean = true, small: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    onClick: () -> Unit,
) {
    val back by animateColorAsState(when (weight) { Weight.Main -> palette.primary; Weight.Plain -> palette.field; Weight.Stop -> palette.stop; Weight.Danger -> palette.destructive })
    val front = when (weight) { Weight.Main -> palette.onPrimary; Weight.Plain -> tone.text; Weight.Stop -> palette.onStop; Weight.Danger -> palette.onPrimary }
    Row(
        modifier.heightIn(min = if (small) 48.dp else 54.dp).alpha(if (enabled) 1f else 0.5f).clip(CircleShape).background(back).tap(enabled = enabled, scale = if (weight == Weight.Stop) 1f else .97f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = if (small) 6.dp else 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp.grown()), front); Spacer(Modifier.width(10.dp)) }
        Text(text, color = front, style = type.title, textAlign = TextAlign.Center, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

/** Two answers next to each other, the safe one left. Where the words of one don't fit, they stand on top of each other. */
@Composable
fun TwoKeys(left: @Composable (Modifier) -> Unit, right: @Composable (Modifier) -> Unit) = Layout({ left(Modifier); right(Modifier) }) { keys, limits ->
    val gap = 10.dp.roundToPx()
    val room = limits.maxWidth - gap
    val (a, b) = keys.map { it.maxIntrinsicWidth(Constraints.Infinity) }
    // A little more for the main key, unless the other one needs it.
    val first = (room / 2.35f).toInt().coerceIn(minOf(a, room), maxOf(minOf(a, room), room - b))
    if (a + b <= room) {
        val height = maxOf(keys[0].minIntrinsicHeight(first), keys[1].minIntrinsicHeight(room - first)).coerceAtMost(limits.maxHeight)
        val one = keys[0].measure(Constraints.fixed(first, height))
        val two = keys[1].measure(Constraints.fixed(room - first, height))
        layout(limits.maxWidth, height) { one.placeRelative(0, 0); two.placeRelative(first + gap, 0) }
    } else {
        val wide = Constraints(minWidth = limits.maxWidth, maxWidth = limits.maxWidth)
        val main = keys[1].measure(wide)
        val safe = keys[0].measure(wide)
        layout(limits.maxWidth, main.height + gap + safe.height) { main.placeRelative(0, 0); safe.placeRelative(0, main.height + gap) }
    }
}

@Composable
fun TextKey(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) = Row(
    modifier.bleed().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).tap(onClick = onClick).padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
) {
    if (icon != null) { Icon(icon, null, Modifier.size(20.dp.grown()), tone.text); Spacer(Modifier.width(10.dp)) }
    Text(text, color = tone.text, style = type.body.copy(fontWeight = type.title.fontWeight))
}

/** Words in a glass bar that already has its shape. */
@Composable
fun PlainKey(text: String, onClick: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).tap(onClick = onClick).padding(horizontal = 18.dp), Alignment.Center) { Text(text, color = tone.text, style = type.title) }

/** For what may be done, beside or below the one main key. */
@Composable
fun GlassKey(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.glass().heightIn(min = 50.dp).clip(CircleShape).tap(scale = .97f, onClick = onClick).padding(horizontal = 26.dp, vertical = 8.dp), Alignment.Center) {
        Text(text, color = tone.text, style = type.title, textAlign = TextAlign.Center)
    }

@Composable
fun IconKey(icon: ImageVector, label: String, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).tap(scale = .94f, onClick = onClick).semantics { contentDescription = label }, Alignment.Center,
) { Icon(icon, null, Modifier.size(24.dp.grown()), tone.text) }

/** An icon in front of a text of one or more lines, in the middle of its first line. */
@Composable
internal fun LineStart(style: TextStyle, content: @Composable () -> Unit) =
    Box(Modifier.height(with(LocalDensity.current) { style.lineHeight.toDp() }), Alignment.Center) { content() }

/** The owner's emoji. A file from someone else can hold any text in its place; that must not push the name away. */
@Composable
internal fun ShortcutIcon(icon: String, size: Dp, modifier: Modifier = Modifier) =
    Text(icon, modifier.widthIn(max = size * 1.6f).clearAndSetSemantics {}, tone.text, style = type.emoji(size), maxLines = 1, softWrap = false)

/** Icons follow the text size part of the way. */
@Composable
internal fun Dp.grown(): Dp = this * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)

@Composable
fun SectionTitle(text: String, first: Boolean = false) =
    Text(text, Modifier.padding(top = if (first) 0.dp else 28.dp, bottom = 12.dp).semantics { heading() }, tone.text, style = type.line)

@Composable
fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier, tone.soft, style = type.small)

/** A row that switches something on and off. The whole row is the switch. */
@Composable
fun SwitchRow(text: String, on: Boolean, note: String? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier.bleed().fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
        .toggleable(on, remember { MutableInteractionSource() }, null, role = Role.Switch, onValueChange = onChange).padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(text, color = tone.text, style = type.body)
        if (note != null) Note(note)
    }
    Spacer(Modifier.width(16.dp))
    Knob(on)
}

/** The thumb tells the state by its place, not only by the colour. */
@Composable
internal fun Knob(on: Boolean) {
    val at by animateDpAsState(if (on) 24.dp else 3.dp, spring(.8f, 700f))
    val back by animateColorAsState(if (on) palette.primary else palette.off, tween(180))
    Box(Modifier.size(width = 62.dp, height = 30.dp).background(back, CircleShape), Alignment.CenterStart) {
        Box(Modifier.offset(at).size(width = 35.dp, height = 24.dp).shadow(3.dp, CircleShape).background(if (on) palette.thumbOn else Color.White, CircleShape))
    }
}

/** A row that opens or does something. */
@Composable
fun ActionRow(text: String, note: String? = null, icon: ImageVector? = null, end: String? = null, arrow: Boolean = false, onClick: () -> Unit) = Row(
    Modifier.bleed().fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).tap(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val below = LocalDensity.current.fontScale > 1.3f
    if (icon != null) { Icon(icon, null, Modifier.size(22.dp), tone.text); Spacer(Modifier.width(14.dp)) }
    Column(Modifier.weight(1f)) {
        Text(text, color = tone.text, style = type.body)
        if (note != null) Note(note)
        if (end != null && below) Note(end)
    }
    // In large type the value has no room beside the name.
    if (end != null && !below) Text(end, Modifier.padding(start = 12.dp).widthIn(max = 190.dp), tone.soft, style = type.body, textAlign = TextAlign.End)
    if (arrow) Icon(Icons.Next, null, Modifier.padding(start = 6.dp).size(18.dp), tone.soft.copy(alpha = .7f))
}

/** A title that unfolds what is under it. */
@Composable
fun Fold(title: String, open: Boolean, onOpen: (Boolean) -> Unit, value: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(180))
    Row(
        Modifier.bleed().fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).tap { onOpen(!open) }
            .semantics { if (open) collapse { onOpen(false); true } else expand { onOpen(true); true } }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), tone.text, style = type.body)
        if (value != null) Note(value, Modifier.padding(end = 6.dp))
        Icon(Icons.Down, null, Modifier.rotate(turn), tone.soft)
    }
    AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) { Column(content = content) }
}

/** One line to type into, with its name above. */
@Composable
fun Field(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    hint: String = "",
    style: TextStyle = type.body,
    options: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    show: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true,
    showLabel: Boolean = true,
    onChange: (String) -> Unit,
) = Column(modifier.fillMaxWidth()) {
    if (showLabel && label.isNotEmpty()) Note(label, Modifier.padding(bottom = 6.dp).clearAndSetSemantics {})
    BasicTextField(
        value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label.ifEmpty { hint } },
        textStyle = style.copy(color = tone.text), cursorBrush = SolidColor(palette.primary), keyboardOptions = options, keyboardActions = actions,
        visualTransformation = show, singleLine = singleLine,
        decorationBox = { inner ->
            Box(Modifier.clip(RoundedCornerShape(16.dp)).background(palette.field).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), Alignment.CenterStart) {
                if (value.isEmpty() && hint.isNotEmpty()) Text(hint, Modifier.clearAndSetSemantics {}, tone.soft, style = style)
                inner()
            }
        },
    )
}

/** Things that belong together, on a white card. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(tone.card).border(.5.dp, palette.edge, RoundedCornerShape(22.dp)).padding(horizontal = 16.dp, vertical = 16.dp), content = content)

/** Inside a [Card]: fields and keys get the paper colour, so that they stand out from the card. */
@Composable
fun Inset(content: @Composable () -> Unit) {
    val here = tone
    CompositionLocalProvider(LocalTone provides Tone(here.back, here.back, here.text, here.soft, here.line), content = content)
}

@Composable
internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(tone.card).border(.5.dp, palette.edge, shape).padding(horizontal = 16.dp), content = content)
}

@Composable
internal fun Rule() = Spacer(Modifier.fillMaxWidth().height(.5.dp).background(tone.line))
