package dev.phoneagent.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.ripple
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import dev.phoneagent.ui.resources.Res
import dev.phoneagent.ui.resources.back
import dev.phoneagent.ui.resources.more_below
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal val Edge = 24.dp
private val ReadingWidth = 640.dp

/** A tap with our ripple. [label] tells a screen reader what the tap does. */
@Composable
fun Modifier.tap(label: String? = null, role: Role? = Role.Button, enabled: Boolean = true, onClick: () -> Unit): Modifier =
    clickable(remember { MutableInteractionSource() }, ripple(), enabled, label, role, onClick)

/** Lets the ripple of a row reach past its text on both sides, while the text stays in line with everything else. */
fun Modifier.bleed(by: Dp = 12.dp): Modifier = layout { measurable, constraints ->
    val side = by.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = 2 * side))
    layout(placeable.width - 2 * side, placeable.height) { placeable.place(-side, 0) }
}

/** A short message above the desk, with at most one way back. */
class Notice(val text: String, val action: String? = null, val onAction: () -> Unit = {})

class Notices {
    var now by mutableStateOf<Notice?>(null)
        private set

    fun show(notice: Notice) { now = notice }

    fun hide(notice: Notice) { if (now === notice) now = null }
}

val LocalNotices = staticCompositionLocalOf { Notices() }

/**
 * Paper above, desk below. On a phone lying on its side the desk stands next to the paper, so that both keep their height.
 * [paper] scrolls. The desk never takes more than about two thirds of the height; its own text scrolls then.
 */
@Composable
fun Page(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    backIcon: ImageVector = Icons.Back,
    actions: @Composable RowScope.() -> Unit = {},
    scroll: ScrollState = rememberScrollState(),
    paperWidth: Dp = ReadingWidth,
    desk: (@Composable () -> Unit)? = null,
    paper: @Composable ColumnScope.() -> Unit,
) {
    // The empty handler keeps taps from falling through to the page underneath while this one fades in.
    BoxWithConstraints(Modifier.fillMaxSize().background(tone.back).pointerInput(Unit) {}) {
        // A phone lying on its side has no height to give away. A tablet has. The keyboard must not count here:
        // if it moved the desk, the field on it would lose the keyboard again.
        val wide = maxWidth >= 560.dp && maxHeight < 560.dp
        val deskLimit = (maxHeight - with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }) * 0.7f
        val sheet: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start + if (wide) WindowInsetsSides.Bottom else WindowInsetsSides.End))) {
                Box(Modifier.fillMaxWidth(), Alignment.TopCenter) { TopBar(Modifier.widthIn(max = paperWidth + Edge * 2), title, onBack, backIcon, actions) }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = Edge).padding(top = 8.dp, bottom = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(Modifier.widthIn(max = paperWidth).fillMaxWidth(), content = paper)
                    if (desk == null) Spacer(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)))
                }
                Box(Modifier.fillMaxWidth(), Alignment.Center) { NoticeBar(Modifier.widthIn(max = ReadingWidth)) }
            }
        }
        if (desk == null) sheet(Modifier.fillMaxSize().imePadding())
        else if (wide) Row(Modifier.fillMaxSize().imePadding()) {
            sheet(Modifier.weight(1f).fillMaxHeight())
            Desk(Modifier.width(380.dp).fillMaxHeight(), RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp), true, paperWidth, desk)
        } else Column(Modifier.fillMaxSize().imePadding()) {
            sheet(Modifier.weight(1f).fillMaxWidth())
            Desk(Modifier.fillMaxWidth().heightIn(max = deskLimit), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), false, paperWidth, desk)
        }
    }
}

@Composable
private fun Desk(modifier: Modifier, shape: RoundedCornerShape, wide: Boolean, paperWidth: Dp, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTone provides palette.desk) {
        Box(
            modifier.clip(shape).background(tone.back)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End + if (wide) WindowInsetsSides.Top else WindowInsetsSides.Start))
                .padding(horizontal = 20.dp, vertical = 20.dp)
                .animateContentSize(tween(220)),
            contentAlignment = Alignment.BottomCenter,
        ) { Box(Modifier.widthIn(max = paperWidth + 8.dp).fillMaxWidth()) { content() } } // Keys stand 4 dp out on each side.
    }
}

/** Text that may scroll, and under it the buttons, which are always in reach. */
@Composable
fun DeskColumn(text: (@Composable ColumnScope.() -> Unit)? = null, buttons: @Composable ColumnScope.() -> Unit) {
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
                    Text(stringResource(Res.string.more_below), color = palette.mark, style = type.body.copy(fontWeight = type.title.fontWeight))
                    Icon(Icons.Down, null, Modifier.size(20.dp.grown()), palette.mark)
                }
            }
            Spacer(Modifier.height(18.dp))
        }
        buttons()
    }
}

@Composable
private fun TopBar(modifier: Modifier, title: String?, onBack: (() -> Unit)?, backIcon: ImageVector, actions: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = if (onBack == null) Edge else 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconKey(backIcon, stringResource(Res.string.back), onBack)
        Text(title.orEmpty(), Modifier.weight(1f).padding(horizontal = if (onBack == null) 0.dp else 4.dp).semantics { heading() }, tone.text, style = type.title)
        actions()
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
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp).clip(RoundedCornerShape(16.dp)).background(tone.card)
                .padding(horizontal = 18.dp).heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(shown.text, Modifier.weight(1f).padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, tone.text, style = type.body)
            // It takes a moment to leave. A second tap in that time must not undo twice.
            if (shown.action != null) TextKey(shown.action) { if (notices.now === shown) { notices.hide(shown); shown.onAction() } }
        }
    }
}

enum class Weight { Main, Plain, Stop }

/** Main is highlighted: at most one on a screen. Stop is the only red thing in the app. */
@Composable
fun BigKey(
    text: String, modifier: Modifier = Modifier, weight: Weight = Weight.Main, icon: ImageVector? = null, enabled: Boolean = true, small: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    onClick: () -> Unit,
) {
    val back by animateColorAsState(when (weight) { Weight.Main -> palette.mark; Weight.Plain -> tone.card; Weight.Stop -> palette.stop })
    val front = when (weight) { Weight.Main -> palette.onMark; Weight.Plain -> tone.text; Weight.Stop -> palette.onStop }
    Row(
        modifier.heightIn(min = if (small) 48.dp else 58.dp).alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(18.dp)).background(back).tap(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = if (small) 8.dp else 14.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp.grown()), front); Spacer(Modifier.width(10.dp)) }
        Text(text, color = front, style = type.title, textAlign = TextAlign.Center, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

/** Two answers next to each other: the safe one left. In large type they stand on top of each other. */
@Composable
fun TwoKeys(left: @Composable (Modifier) -> Unit, right: @Composable (Modifier) -> Unit) {
    if (LocalDensity.current.fontScale > 1.3f) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        right(Modifier.fillMaxWidth()); left(Modifier.fillMaxWidth())
    } else Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
        left(Modifier.weight(1f).fillMaxHeight()); right(Modifier.weight(1.35f).fillMaxHeight())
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

@Composable
fun IconKey(icon: ImageVector, label: String, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).tap(onClick = onClick).semantics { contentDescription = label }, Alignment.Center,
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
    Text(text, Modifier.padding(top = if (first) 0.dp else 32.dp, bottom = 10.dp).semantics { heading() }, tone.soft, style = type.small.copy(fontWeight = type.title.fontWeight))

@Composable
fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier, tone.soft, style = type.small)

/** A row that switches something on and off. The whole row is the switch. */
@Composable
fun SwitchRow(text: String, on: Boolean, note: String? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier.bleed().fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(14.dp))
        .toggleable(on, remember { MutableInteractionSource() }, ripple(), role = Role.Switch, onValueChange = onChange).padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(text, color = tone.text, style = type.body)
        if (note != null) Note(note)
    }
    Spacer(Modifier.width(16.dp))
    Knob(on)
}

@Composable
private fun Knob(on: Boolean) {
    // Off is an outline and on is filled, so the two differ in shape as well as in colour.
    val at by animateDpAsState(if (on) 24.dp else 8.dp, tween(160))
    val size by animateDpAsState(if (on) 24.dp else 16.dp, tween(160))
    val back by animateColorAsState(if (on) palette.mark else palette.mark.copy(alpha = 0f), tween(160))
    val edge = if (on) palette.mark else tone.soft
    Box(Modifier.size(width = 52.dp, height = 32.dp).background(back, CircleShape).border(2.dp, edge, CircleShape), Alignment.CenterStart) {
        Box(Modifier.offset(at).size(size).background(if (on) palette.onMark else tone.soft, CircleShape))
    }
}

/** A row that opens or does something. */
@Composable
fun ActionRow(text: String, note: String? = null, icon: ImageVector? = null, end: String? = null, onClick: () -> Unit) = Row(
    Modifier.bleed().fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(14.dp)).tap(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) { Icon(icon, null, Modifier.size(22.dp), tone.text); Spacer(Modifier.width(14.dp)) }
    Column(Modifier.weight(1f)) {
        Text(text, color = tone.text, style = type.body)
        if (note != null) Note(note)
    }
    if (end != null) Text(end, Modifier.padding(start = 12.dp), tone.soft, style = type.body)
}

/** A title that unfolds what is under it. */
@Composable
fun Fold(title: String, open: Boolean, onOpen: (Boolean) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(180))
    Row(
        Modifier.bleed().fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).tap { onOpen(!open) }
            .semantics { if (open) collapse { onOpen(false); true } else expand { onOpen(true); true } }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), tone.text, style = type.body)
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
    onChange: (String) -> Unit,
) = Column(modifier.fillMaxWidth()) {
    if (label.isNotEmpty()) Note(label, Modifier.padding(bottom = 6.dp).clearAndSetSemantics {})
    BasicTextField(
        value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label.ifEmpty { hint } },
        textStyle = style.copy(color = tone.text), cursorBrush = SolidColor(palette.mark), keyboardOptions = options, keyboardActions = actions,
        visualTransformation = show, singleLine = singleLine,
        decorationBox = { inner ->
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(tone.card).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp), Alignment.CenterStart) {
                if (value.isEmpty() && hint.isNotEmpty()) Text(hint, Modifier.clearAndSetSemantics {}, tone.soft, style = style)
                inner()
            }
        },
    )
}

/** Things that belong together, on a white card. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(tone.card).padding(horizontal = 18.dp, vertical = 14.dp), content = content)

/** Inside a [Card]: fields and keys get the paper colour, so that they stand out from the card. */
@Composable
fun Inset(content: @Composable () -> Unit) {
    val here = tone
    CompositionLocalProvider(LocalTone provides Tone(here.back, here.back, here.text, here.soft, here.line), content = content)
}
