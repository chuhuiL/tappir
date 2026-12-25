package dev.phoneagent.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.ripple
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
fun SlotButton(text: String, label: String, style: TextStyle = type.sentence, onClick: () -> Unit) = Text(
    text,
    Modifier.clip(SlotShape).background(palette.mark).tap(label, onClick = onClick).padding(horizontal = 9.dp),
    palette.onMark, style = style,
)

/** Highlighted words that are only shown. */
@Composable
fun SlotText(text: String, style: TextStyle = type.sentence) =
    Text(text, Modifier.clip(SlotShape).background(palette.mark).padding(horizontal = 9.dp), palette.onMark, style = style)

/** On: highlighted, asked for each time. Off: part of the sentence, with a dotted line that says it can come back. */
@Composable
fun SlotToggle(text: String, label: String, state: String, on: Boolean, style: TextStyle = type.sentence, onChange: (Boolean) -> Unit) {
    val line = tone.soft
    Text(
        text,
        Modifier.clip(SlotShape)
            .then(if (on) Modifier.background(palette.mark) else Modifier)
            .toggleable(on, remember { MutableInteractionSource() }, ripple(), role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = "$label: $text"; stateDescription = state }
            .padding(horizontal = if (on) 9.dp else 3.dp)
            .drawBehind {
                if (!on) drawLine(
                    line, Offset(0f, size.height - 3.dp.toPx()), Offset(size.width, size.height - 3.dp.toPx()), 2.dp.toPx(), StrokeCap.Round,
                    PathEffect.dashPathEffect(floatArrayOf(1f, 6.dp.toPx())),
                )
            },
        if (on) palette.onMark else tone.text, style = style,
    )
}

/** "输入「{内容}」" as running text, with the blank highlighted instead of in braces and quotes. */
@Composable
fun MarkedText(text: String, style: TextStyle = type.body) {
    val onMark = palette.onMark
    val mark = palette.mark
    val words = remember(text, onMark) {
        val pieces = pieces(text.replace("「{", "{").replace("}」", "}").replace("“{", "{").replace("}”", "}"))
        buildAnnotatedString {
            for (piece in pieces) when (piece) {
                is Piece.Words -> append(piece.text)
                is Piece.Slot -> {
                    // Thin spaces: one outside, so that the colour keeps off the word before, and one inside on each side.
                    append('\u2009')
                    pushStringAnnotation("slot", piece.name)
                    withStyle(SpanStyle(onMark)) { append("\u2009${piece.name}\u2009") }
                    pop()
                    append('\u2009')
                }
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        words,
        Modifier.drawBehind {
            val l = layout ?: return@drawBehind
            for (slot in words.getStringAnnotations("slot", 0, words.length)) for (line in l.getLineForOffset(slot.start)..l.getLineForOffset(slot.end - 1)) {
                val from = maxOf(slot.start, l.getLineStart(line))
                val to = minOf(slot.end, l.getLineEnd(line))
                if (words.substring(from, to).isBlank()) continue // the thin space in front, left behind by a line break
                val left = l.getBoundingBox(from).left - 1.dp.toPx()
                val right = l.getBoundingBox(to - 1).right + 1.dp.toPx()
                val top = l.getLineTop(line) + 1.dp.toPx()
                drawRoundRect(mark, Offset(left, top), Size(right - left, l.getLineBottom(line) - 1.dp.toPx() - top), CornerRadius(5.dp.toPx()))
            }
        },
        tone.text, style = style, onTextLayout = { layout = it },
    )
}

/** A blank to type into, in the middle of the sentence. It grows with its text. */
@Composable
fun SlotField(value: String, label: String, style: TextStyle = type.sentence, options: KeyboardOptions = KeyboardOptions.Default, onChange: (String) -> Unit) {
    BasicTextField(
        value, { onChange(it.replace('\n', ' ')) },
        Modifier.width(IntrinsicSize.Max).widthIn(min = 44.dp).semantics { contentDescription = label },
        textStyle = style.copy(color = palette.onMark), cursorBrush = SolidColor(palette.onMark), keyboardOptions = options,
        decorationBox = { inner ->
            Box(Modifier.clip(SlotShape).background(palette.mark).padding(horizontal = 9.dp)) {
                if (value.isEmpty()) Text(label, Modifier.clearAndSetSemantics {}, palette.onMark.copy(alpha = 0.62f), style = style)
                inner()
            }
        },
    )
}
