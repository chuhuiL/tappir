package dev.phoneagent.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.SaveDraft
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.ui.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The route that belongs to this phone. */
fun Shortcut.route(platform: Platform): Route? = routes.firstOrNull { it.platform == platform }

/** "{ who }" is meant as {who}. */
private val spaced = Regex("\\{\\s*([^{}]*[^{}\\s])\\s*\\}")

/** Asked for before a run. A word that is fixed but empty has to be asked for as well: there is nothing to use. */
internal val Blank.asked: Boolean get() = ask || usual.isBlank()

/**
 * The sentence is the truth and the route only remembers how it was done. So a new sentence drops the route and
 * the goals; the model walks it once more and a new route is saved then.
 */
fun Shortcut.withSentence(typed: String): Shortcut {
    val text = typed.trim().replace(spaced, "{$1}")
    if (text == sentence) return this
    return copy(sentence = text, blanks = slotNames(text).map { name -> blanks.firstOrNull { it.name == name } ?: Blank(name) }, goals = emptyList(), routes = emptyList())
}

/** Right after a task that went well: everything is filled in already, the owner only looks and presses save. */
@Composable
fun SaveScreen(draft: SaveDraft, platform: Platform, onBack: () -> Unit, onSave: (Shortcut, onFail: () -> Unit) -> Unit) =
    ShortcutForm(draft.shortcut, platform, isNew = true, draft.droppedSteps, draft.warnings, onBack, onSave)

@Composable
fun EditScreen(shortcut: Shortcut, platform: Platform, onBack: () -> Unit, onSave: (Shortcut, onFail: () -> Unit) -> Unit) =
    ShortcutForm(shortcut, platform, isNew = false, 0, emptyList(), onBack, onSave)

@Composable
private fun ShortcutForm(
    start: Shortcut, platform: Platform, isNew: Boolean, dropped: Int, warnings: List<String>, onBack: () -> Unit, onSave: (Shortcut, onFail: () -> Unit) -> Unit,
) {
    var form by remember(start.id) { mutableStateOf(start) }
    var raw by remember(start.id) { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) } // A quick second tap must not save, or ask for an icon, again.
    val notices = LocalNotices.current
    val needsName = stringResource(Res.string.save_no_name)
    val needsSentence = stringResource(Res.string.edit_sentence_empty)
    Page(
        title = stringResource(if (isNew) Res.string.save_title else Res.string.edit_title),
        onBack = onBack, backIcon = Icons.Close,
        desk = {
            BigKey(stringResource(Res.string.save), Modifier.fillMaxWidth()) {
                if (form.name.isBlank()) notices.show(Notice(needsName))
                else if (raw?.isBlank() == true) notices.show(Notice(needsSentence))
                else if (!saved) {
                    saved = true
                    onSave((raw?.let { form.withSentence(it) } ?: form).copy(name = form.name.trim())) { saved = false }
                }
            }
        },
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            val change = stringResource(Res.string.save_icon, form.icon)
            Box(
                Modifier.size(72.dp).clip(RoundedCornerShape(20.dp)).background(tone.card).tap { picking = !picking }.semantics { contentDescription = change },
                Alignment.Center,
            ) { ShortcutIcon(form.icon, 34.dp) }
            Spacer(Modifier.width(14.dp))
            Field(stringResource(Res.string.save_name), form.name, Modifier.weight(1f), style = type.title) { form = form.copy(name = it.cut(maxOf(24, form.name.length))) }
        }
        AnimatedVisibility(picking) { IconPicker { form = form.copy(icon = it); picking = false } }

        Spacer(Modifier.height(32.dp))
        val sentence = raw
        if (sentence == null) SentenceWithSwitches(form) { form = it }
        else {
            Field(stringResource(Res.string.edit_sentence), sentence, style = type.line, singleLine = false) { raw = it.replace('\n', ' ') }
            Note(stringResource(Res.string.edit_sentence_note), Modifier.padding(top = 8.dp))
        }
        if (!isNew) {
            if (sentence == null) {
                for (blank in form.blanks) {
                    Spacer(Modifier.height(16.dp))
                    Field(stringResource(Res.string.blank_usual, blank.name), blank.usual) { text -> form = form.withBlank(blank.copy(usual = text, ask = blank.ask || text.isBlank())) }
                }
                TextKey(stringResource(Res.string.edit_sentence), Modifier.padding(top = 8.dp), Icons.Edit) { raw = form.sentence }
            }
        }

        if (warnings.isNotEmpty()) Column(Modifier.padding(top = 20.dp), Arrangement.spacedBy(6.dp)) {
            for (warning in warnings) Text(warning, color = tone.text, style = type.body)
        }

        val steps = form.route(platform)?.steps.orEmpty().map { stepText(it) }
        if (steps.isNotEmpty() && raw == null) {
            SectionTitle(stringResource(Res.string.save_steps))
            Card { NumberedSteps(steps) }
            if (dropped > 0) Note(pluralStringResource(Res.plurals.save_dropped, dropped, dropped), Modifier.padding(top = 10.dp))
        }

        SectionTitle(stringResource(Res.string.start_title))
        Card { StartRows(platform, form.blanks, form.triggers) { form = form.copy(triggers = it) } }
    }
}

private fun Shortcut.withBlank(blank: Blank) = copy(blanks = blanks.map { if (it.name == blank.name) blank else it })

@Composable
private fun SentenceWithSwitches(form: Shortcut, onChange: (Shortcut) -> Unit) {
    val asked = stringResource(Res.string.blank_asked)
    val fixed = stringResource(Res.string.blank_fixed)
    val notices = LocalNotices.current
    Sentence(form.sentence, spoken = fill(form.sentence, form.blanks.associate { it.name to it.usual })) { name ->
        val blank = form.blanks.firstOrNull { it.name == name } ?: Blank(name)
        val missing = stringResource(Res.string.start_missing, quoted(listOf(name)))
        SlotToggle(blank.usual.ifEmpty { name }, name, if (blank.asked) asked else fixed, blank.asked) { on ->
            if (!on && blank.usual.isBlank()) notices.show(Notice(missing)) else onChange(form.withBlank(blank.copy(ask = on)))
        }
    }
    Note(stringResource(if (form.blanks.isEmpty()) Res.string.save_no_blanks else Res.string.save_blanks), Modifier.padding(top = 14.dp))
}

@Composable
internal fun NumberedSteps(steps: List<String>) = Column {
    steps.forEachIndexed { i, step ->
        Row(Modifier.padding(vertical = 6.dp).semantics(mergeDescendants = true) {}) {
            Text("${i + 1}", Modifier.widthIn(min = 28.dp).padding(end = 8.dp), tone.soft, style = type.body)
            MarkedText(step)
        }
    }
}

private val Suggested = listOf(
    "🏠", "💬", "📞", "✉️", "⏰", "🌙", "☀️", "📅", "🧾", "💳", "🛒", "🍜", "☕", "🚕", "🚇", "🗺️", "🎵", "📷", "📚", "💊", "🏃", "👪", "🐾", "⚡",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconPicker(onPick: (String) -> Unit) = Column(Modifier.padding(top = 14.dp)) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (icon in Suggested) Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).tap { onPick(icon) }, Alignment.Center) {
            Text(icon, style = type.emoji(26.dp))
        }
    }
    var own by remember { mutableStateOf("") }
    Field("", own, Modifier.padding(top = 8.dp), stringResource(Res.string.save_icon_own)) { typed ->
        // Letters and digits would make a poor icon. An emoji can be several characters long.
        own = typed.filterNot { it.isLetterOrDigit() || it.isWhitespace() }.cut(11)
        if (own.isNotEmpty()) onPick(own)
    }
}
