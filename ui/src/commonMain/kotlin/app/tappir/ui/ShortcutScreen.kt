package app.tappir.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.Blank
import app.tappir.core.contract.BlankKind
import app.tappir.core.contract.ImportCheck
import app.tappir.core.contract.Origin
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.Trigger
import app.tappir.ui.resources.*
import org.jetbrains.compose.resources.stringResource

/** One shortcut: fill in the sentence and start it, or change how it works. */
@Composable
fun ShortcutScreen(
    shortcut: Shortcut,
    platform: Platform,
    onBack: () -> Unit,
    onRun: (Map<String, String>) -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onTriggers: (List<Trigger>) -> Unit,
    onDelete: () -> Unit,
) {
    val values = remember(shortcut.id, shortcut.blanks) { mutableStateMapOf(*shortcut.blanks.map { it.name to it.usual }.toTypedArray()) }
    val asked = shortcut.blanks.filter { it.asked }
    val notices = LocalNotices.current
    val missing = asked.filter { values[it.name].isNullOrBlank() }.map { it.name }
    val missingText = stringResource(Res.string.run_missing, quoted(missing))
    var stepsOpen by remember { mutableStateOf(false) }
    Page(
        onBack = onBack,
        actions = {
            IconKey(Icons.Edit, stringResource(Res.string.edit), onEdit)
            IconKey(Icons.Share, stringResource(Res.string.share), onShare)
        },
        bottom = {
            Column {
                BigKey(stringResource(Res.string.run), Modifier.fillMaxWidth()) {
                    if (missing.isNotEmpty()) notices.show(Notice(missingText))
                    else onRun(asked.associate { it.name to values.getValue(it.name).trim() })
                }
            }
        },
    ) {
        NameLine(shortcut)
        originText(shortcut)?.let { Note(it, Modifier.padding(top = 4.dp)) }
        Spacer(Modifier.height(20.dp))
        Sentence(shortcut.sentence, spoken = fill(shortcut.sentence, values)) { name ->
            val blank = shortcut.blanks.firstOrNull { it.name == name } ?: Blank(name)
            if (blank.asked) SlotInput(blank, values[name].orEmpty()) { values[name] = it }
            else Text(blank.usual, color = tone.text, style = type.sentence)
        }
        if (asked.isNotEmpty()) Note(stringResource(Res.string.run_fill), Modifier.padding(top = 14.dp))
        Note(lastRunText(shortcut.route(platform)), Modifier.padding(top = if (asked.isEmpty()) 14.dp else 2.dp))

        SectionTitle(stringResource(Res.string.start_title))
        Group { StartRows(platform, shortcut.blanks, shortcut.triggers, onTriggers) }

        SectionTitle(stringResource(Res.string.save_steps))
        Card {
            Text(riskText(shortcut.risk), color = tone.text, style = type.body)
            val steps = shortcut.route(platform)?.steps.orEmpty().map { stepText(it) }
            if (steps.isNotEmpty()) Fold(stepsText(steps.size), stepsOpen, { stepsOpen = it }) { NumberedSteps(steps) }
        }
        Spacer(Modifier.height(20.dp))
        TextKey(stringResource(Res.string.delete_shortcut), Modifier.padding(top = 12.dp), Icons.Trash, onDelete)
    }
}

@Composable
internal fun NameLine(shortcut: Shortcut) = Row(verticalAlignment = Alignment.CenterVertically) {
    val tile = Icons.tile(shortcut, palette.dark)
    Box(Modifier.size(52.dp).background(tile?.fill ?: tone.card, RoundedCornerShape(16.dp)), Alignment.Center) {
        if (tile == null) ShortcutIcon(shortcut.icon, 28.dp) else Icon(tile.symbol, null, Modifier.size(28.dp), tile.ink)
    }
    Spacer(Modifier.width(14.dp))
    Text(shortcut.name, Modifier.semantics { heading() }, tone.text, style = type.line)
}

@Composable
private fun originText(shortcut: Shortcut): String? = when (shortcut.origin) {
    Origin.Mine -> null
    Origin.BuiltIn -> stringResource(Res.string.origin_built_in)
    Origin.Imported ->
        if (shortcut.author.isBlank()) stringResource(Res.string.origin_imported_unknown) else stringResource(Res.string.origin_imported, shortcut.author)
}

@Composable
private fun SlotInput(blank: Blank, value: String, onChange: (String) -> Unit) {
    if (blank.kind == BlankKind.Choice && blank.choices.isNotEmpty()) SlotMenu(value.ifEmpty { blank.name }, blank.name, blank.choices, onPick = { onChange(blank.choices[it]) })
    else SlotField(
        value, blank.name, options = if (blank.kind == BlankKind.Number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default, onChange = onChange,
    )
}

/** A highlighted word that offers a few others. */
@Composable
fun SlotMenu(text: String, label: String, choices: List<String>, style: TextStyle = type.sentence, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SlotButton(text, label, style) { open = true }
        Choices(open, choices, { open = false }, onPick)
    }
}

@Composable
internal fun Choices(open: Boolean, choices: List<String>, onClose: () -> Unit, onPick: (Int) -> Unit) =
    DropdownMenu(open, onClose, shape = RoundedCornerShape(22.dp), containerColor = palette.paper.card, shadowElevation = 12.dp, border = BorderStroke(.5.dp, palette.edge)) {
        choices.forEachIndexed { i, choice ->
            DropdownMenuItem({ Text(choice, color = palette.paper.text, style = type.body) }, { onClose(); onPick(i) }, contentPadding = PaddingValues(horizontal = 20.dp))
        }
    }

/** A file from someone else. Nothing is kept before the owner has seen every step and the worst it can do. */
@Composable
fun ImportScreen(check: ImportCheck.Ok, onKeep: (onFail: () -> Unit) -> Unit, onLeave: () -> Unit) {
    val shortcut = check.shortcut
    var kept by remember { mutableStateOf(false) } // A quick second tap must not keep it twice.
    Page(
        title = stringResource(Res.string.import_title), onBack = onLeave, backIcon = Icons.Close,
        bottom = {
            Panel { ActionColumn(text = { Note(stringResource(Res.string.import_first)) }) {
                TwoKeys(
                    { BigKey(stringResource(Res.string.import_leave), it, Weight.Plain, onClick = onLeave) },
                    { BigKey(stringResource(Res.string.import_keep), it) { if (!kept) { kept = true; onKeep { kept = false } } } },
                )
            } }
        },
    ) {
        NameLine(shortcut)
        if (shortcut.author.isNotBlank()) Note(stringResource(Res.string.origin_imported, shortcut.author), Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(20.dp))
        Sentence(shortcut.sentence) { SlotText(it) }
        Text(shortcut.about.ifBlank { stringResource(Res.string.import_lead) }, Modifier.padding(top = 14.dp), tone.soft, style = type.body)

        SectionTitle(stringResource(Res.string.import_risk))
        Text(riskText(shortcut.risk), color = tone.text, style = type.line)
        if (check.warnings.isNotEmpty()) {
            SectionTitle(stringResource(Res.string.import_warnings))
            for (warning in check.warnings) Text(warning, Modifier.padding(vertical = 4.dp), tone.text, style = type.body)
        }
        SectionTitle(stringResource(Res.string.import_steps))
        Card { NumberedSteps(check.steps) }
    }
}
