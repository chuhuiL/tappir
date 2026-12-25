package app.tappir.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/** "给{谁}发短信" is Words("给"), Slot("谁"), Words("发短信"). */
sealed interface Piece {
    data class Words(val text: String) : Piece
    data class Slot(val name: String) : Piece
}

private val braces = Regex("\\{\\{|\\}\\}|\\{([^{}]+)\\}")

/**
 * Reads a sentence or a step the way the shortcut part writes them: two braces stand for one that means nothing, and
 * {几点:h} is one part of a blank, here its hour. For the owner that is the same blank.
 */
fun pieces(sentence: String): List<Piece> = buildList {
    val words = StringBuilder()
    fun flush() { if (words.isNotEmpty()) add(Piece.Words(words.toString())); words.clear() }
    var from = 0
    for (match in braces.findAll(sentence)) {
        words.append(sentence, from, match.range.first)
        from = match.range.last + 1
        val name = match.groupValues[1].substringBefore(':')
        when {
            match.groupValues[1].isEmpty() -> words.append(match.value.first())
            name.length in 1..LONGEST_NAME && name == name.trim() -> { flush(); add(Piece.Slot(name)) }
            else -> words.append(match.value)
        }
    }
    words.append(sentence, from, sentence.length)
    flush()
}

/** Longer names are not taken for blanks when a shortcut runs, so they must not look like one here. */
private const val LONGEST_NAME = 20

fun slotNames(sentence: String): List<String> = pieces(sentence).filterIsInstance<Piece.Slot>().map { it.name }.distinct()

/** The sentence with its blanks filled in. Names without a value stay visible as they are. */
fun fill(sentence: String, values: Map<String, String>): String = pieces(sentence).joinToString("") {
    when (it) {
        is Piece.Words -> it.text
        is Piece.Slot -> values[it.name].orEmpty().ifEmpty { "{${it.name}}" }
    }
}

internal data class Chunk(val text: String, val spaceAfter: Boolean)

private const val CLOSING = "，。、；：！？」』）》】”’…,.!?;:)%"
private const val OPENING = "「『（《【“‘("

/**
 * Where a line may break: between Chinese characters and at spaces, never before closing or after opening
 * punctuation. Needed because a sentence with fields in it is laid out as boxes, not as one text.
 */
internal fun chunks(text: String): List<Chunk> {
    val out = mutableListOf<Chunk>()
    val now = StringBuilder()
    fun flush(space: Boolean = false) {
        if (now.isNotEmpty()) out += Chunk(now.toString(), space)
        now.clear()
    }
    for (c in text) {
        val last = now.lastOrNull()
        when {
            c.isWhitespace() -> if (now.isEmpty() && out.isNotEmpty()) out[out.lastIndex] = out.last().copy(spaceAfter = true) else flush(space = true)
            c in CLOSING && now.isEmpty() && out.isNotEmpty() && !out.last().spaceAfter -> out[out.lastIndex] = Chunk(out.last().text + c, false)
            c in CLOSING -> now.append(c)
            c in OPENING -> { flush(); now.append(c) }
            c.isWide() -> { if (last != null && last !in OPENING) flush(); now.append(c); flush() }
            else -> { if (last != null && last.isWide() && last !in OPENING) flush(); now.append(c) }
        }
    }
    flush()
    return out
}

/** Chinese characters. Halves of an emoji are not: they must stay together. */
private fun Char.isWide() = this in '\u2E80'..'\uFFEF' && !isSurrogate() && this != '\uFE0F'

/**
 * A sentence in large type with a composable in the place of every blank. [spoken] is read out as a whole;
 * the blanks can then be reached one by one.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Sentence(
    sentence: String,
    modifier: Modifier = Modifier,
    style: TextStyle = type.sentence,
    spoken: String = pieces(sentence).joinToString("") { if (it is Piece.Slot) it.name else (it as Piece.Words).text },
    title: Boolean = true,
    slot: @Composable (String) -> Unit,
) {
    val pieces = remember(sentence) { pieces(sentence) }
    FlowRow(
        modifier.semantics { contentDescription = spoken; if (title) heading() },
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        var stuck = 0 // punctuation already drawn next to the blank before it
        pieces.forEachIndexed { i, piece ->
            when (piece) {
                is Piece.Words -> for (chunk in chunks(piece.text.drop(stuck))) ChunkText(chunk, style)
                is Piece.Slot -> {
                    val next = (pieces.getOrNull(i + 1) as? Piece.Words)?.text.orEmpty()
                    val tail = next.takeWhile { it in CLOSING }
                    stuck = tail.length
                    Row(Modifier.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f, fill = false)) { slot(piece.name) }
                        val space = next.getOrNull(tail.length)?.isWhitespace() == true
                        if (tail.isNotEmpty() || space) ChunkText(Chunk(tail, space), style)
                    }
                }
            }
            if (piece is Piece.Words) stuck = 0
        }
    }
}

@Composable
private fun ChunkText(chunk: Chunk, style: TextStyle) =
    Text(if (chunk.spaceAfter) chunk.text + "\u00A0" else chunk.text, Modifier.clearAndSetSemantics {}, tone.text, style = style)

val SlotShape = RoundedCornerShape(10.dp)

/** Highlighted words that do something when tapped. */
@Composable
fun SlotButton(text: String, label: String, style: TextStyle = type.sentence, onClick: () -> Unit) {
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(SlotShape).background(palette.tokenFill)
        .tap(label, onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp), Alignment.Center) {
        Text(text, color = palette.tokenText, style = style)
    }
}

@Composable
fun SlotText(text: String, style: TextStyle = type.sentence) =
    Text(text, color = palette.tokenText, style = style.copy(fontWeight = FontWeight.Medium))

/** Let blue travel across the values once, without moving any of their touch targets. */
@Composable
fun SlotToggle(
    text: String, label: String, state: String, on: Boolean, empty: Boolean = false, reveal: Int? = null,
    onChange: (Boolean) -> Unit,
) {
    val progress = remember { Animatable(if (reveal == null) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (reveal != null) progress.animateTo(1f, tween(260, delayMillis = reveal.coerceIn(0, 2) * 80))
    }
    val line = tone.soft
    val fill = palette.tokenFill
    val focus = palette.primary
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(SlotShape)
            .toggleable(on, remember { MutableInteractionSource() }, null, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = "$label: $text"; stateDescription = state }
            .then(if (empty) Modifier.border(1.dp, focus, SlotShape) else Modifier)
            .drawBehind {
                if (on) {
                    drawRect(fill, alpha = progress.value)
                    drawRect(focus, alpha = .18f * kotlin.math.sin(progress.value * 3.14159f))
                } else drawLine(
                    line, Offset(6.dp.toPx(), size.height - 4.dp.toPx()), Offset(size.width - 6.dp.toPx(), size.height - 4.dp.toPx()),
                    1.5.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(1f, 5.dp.toPx())),
                )
            }.padding(horizontal = 8.dp, vertical = 4.dp), Alignment.Center,
    ) {
        Text(text, color = if (on) lerp(tone.text, palette.tokenText, progress.value) else tone.text, style = type.sentence)
    }
}

/** The route refers to values, but only the sentence is editable. */
@Composable
fun MarkedText(text: String, style: TextStyle = type.body) {
    val ink = palette.tokenText
    val words = remember(text, ink) {
        val parts = pieces(text.replace("「{", "{").replace("}」", "}").replace("“{", "{").replace("}”", "}"))
        buildAnnotatedString {
            for (piece in parts) when (piece) {
                is Piece.Words -> append(piece.text)
                is Piece.Slot -> withStyle(SpanStyle(ink, fontWeight = FontWeight.Medium)) { append(piece.name) }
            }
        }
    }
    Text(words, color = tone.text, style = style)
}

/** A blank to type into, in the middle of the sentence. It grows with its text. */
@Composable
fun SlotField(value: String, label: String, style: TextStyle = type.sentence, options: KeyboardOptions = KeyboardOptions.Default, onChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value, { onChange(it.replace('\n', ' ')) },
        Modifier.width(IntrinsicSize.Max).sizeIn(minWidth = 48.dp, minHeight = 48.dp).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        textStyle = style.copy(color = palette.tokenText), cursorBrush = SolidColor(palette.tokenText), keyboardOptions = options,
        decorationBox = { inner ->
            Box(Modifier.clip(SlotShape).background(palette.tokenFill)
                .then(if (focused || value.isEmpty()) Modifier.border(if (focused) 2.dp else 1.dp, palette.primary, SlotShape) else Modifier)
                .padding(horizontal = 8.dp, vertical = 4.dp), Alignment.CenterStart) {
                if (value.isEmpty()) Text(label, Modifier.clearAndSetSemantics {}, palette.tokenText, style = style)
                inner()
            }
        },
    )
}
