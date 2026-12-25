package app.tappir.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.BrainSetup
import app.tappir.core.contract.SetupStepId
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.Trigger
import app.tappir.ui.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun HomeScreen(
    said: String,
    onSaid: (String) -> Unit,
    shortcuts: List<Shortcut>,
    past: List<PastTask>,
    brain: BrainSetup?,
    /** The one step that is still missing, or null. */
    missing: SetupStepId?,
    onStart: (String) -> Unit,
    onTap: (Shortcut) -> Unit,
    onOpen: (Shortcut) -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    onPickBrain: () -> Unit,
    onSetup: (SetupStepId) -> Unit,
    onClearPast: () -> Unit,
    /** Null where the app can't listen. */
    onSpeak: (() -> Unit)? = null,
) {
    val focus = remember { FocusRequester() }
    Page(
        title = stringResource(Res.string.app_name),
        paperWidth = 860.dp,
        actions = {
            IconKey(Icons.Import, stringResource(Res.string.home_import), onImport)
            IconKey(Icons.Settings, stringResource(Res.string.home_settings), onSettings)
        },
        desk = { SayDesk(said, onSaid, focus, brain, missing, onStart, onPickBrain, onSetup, onSpeak) },
    ) {
        // Someone who has not said anything yet needs an example more than a shortcut.
        if (past.isEmpty()) Examples { onSaid(it); focus.requestFocus() }
        if (shortcuts.isNotEmpty()) {
            SectionTitle(stringResource(Res.string.home_shortcuts), first = past.isNotEmpty())
            ShortcutGrid(shortcuts, onTap, onOpen)
        }
        if (past.isNotEmpty()) Recent(past, onStart, onClearPast)
    }
}

/** The one box. Everything starts here. */
@Composable
private fun SayDesk(
    said: String,
    onSaid: (String) -> Unit,
    focus: FocusRequester,
    brain: BrainSetup?,
    missing: SetupStepId?,
    onStart: (String) -> Unit,
    onPickBrain: () -> Unit,
    onSetup: (SetupStepId) -> Unit,
    onSpeak: (() -> Unit)?,
) {
    val go = { if (said.isNotBlank()) onStart(said.trim()) }
    val prompt = stringResource(Res.string.home_say)
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            BasicTextField(
                said,
                // Enter on a real keyboard sends as well. Pasted text may have lines; a request has one.
                { if (it == said + "\n") go() else onSaid(it.replace('\n', ' ')) },
                Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = prompt },
                textStyle = type.line.copy(color = tone.text), cursorBrush = SolidColor(palette.mark), maxLines = 5,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { go() }),
                decorationBox = { inner ->
                    Box(Modifier.heightIn(min = 60.dp).padding(horizontal = 4.dp, vertical = 6.dp), Alignment.CenterStart) {
                        if (said.isEmpty()) Text(prompt, Modifier.clearAndSetSemantics {}, tone.soft, style = type.line)
                        inner()
                    }
                },
            )
            Spacer(Modifier.size(12.dp))
            if (onSpeak != null) {
                val speak = stringResource(Res.string.home_speak)
                Box(Modifier.size(60.dp).clip(CircleShape).background(tone.card).tap(onClick = onSpeak).semantics { contentDescription = speak }, Alignment.Center) {
                    Icon(Icons.Mic, null, Modifier.size(28.dp), tone.text)
                }
                Spacer(Modifier.size(8.dp))
            }
            val label = stringResource(Res.string.home_send)
            val ready = said.isNotBlank()
            Box(
                Modifier.size(60.dp).clip(CircleShape).background(if (ready) palette.mark else tone.card).tap(enabled = ready, onClick = go)
                    .semantics { contentDescription = label },
                Alignment.Center,
            ) { Icon(Icons.Go, null, Modifier.size(28.dp), if (ready) palette.onMark else tone.soft) }
        }
        Spacer(Modifier.height(10.dp))
        val host = brain?.let { host(it.baseUrl) }
        when {
            missing != null && missing != SetupStepId.Brain ->
                DeskHint(stringResource(Res.string.home_not_ready, setupName(missing)), stringResource(Res.string.home_turn_on)) { onSetup(missing) }
            brain == null -> DeskHint(stringResource(Res.string.home_no_brain), stringResource(Res.string.home_pick), onPickBrain)
            host != null -> Note(stringResource(Res.string.home_goes_to, host), Modifier.padding(horizontal = 4.dp))
            else -> Note(stringResource(Res.string.home_stays), Modifier.padding(horizontal = 4.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeskHint(text: String, action: String, onClick: () -> Unit) = FlowRow(
    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically,
) {
    Note(text, Modifier.padding(horizontal = 4.dp))
    SlotButton(action, action, type.title, onClick)
}

@Composable
private fun ShortcutGrid(shortcuts: List<Shortcut>, onTap: (Shortcut) -> Unit, onOpen: (Shortcut) -> Unit) {
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / (150.dp * scale.coerceIn(1f, 1.5f))).toInt().coerceIn(1, 4)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (row in shortcuts.chunked(columns)) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (s in row) ShortcutCard(s, Modifier.weight(1f).fillMaxHeight(), { onTap(s) }, { onOpen(s) })
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortcutCard(shortcut: Shortcut, modifier: Modifier, onTap: () -> Unit, onOpen: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(22.dp)).background(tone.card).tap(stringResource(Res.string.run), onClick = onTap)) {
        Column(Modifier.heightIn(min = 132.dp).padding(start = 18.dp, end = 14.dp, top = 16.dp, bottom = 16.dp)) {
            ShortcutIcon(shortcut.icon, 30.dp)
            Spacer(Modifier.weight(1f).heightIn(min = 10.dp))
            Text(shortcut.name, color = tone.text, style = type.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val asked = shortcut.blanks.filter { it.asked }
            val at = shortcut.triggers.filterIsInstance<Trigger.AtTime>().firstOrNull { it.on }
            // What it will ask for, or when it starts by itself: the two things worth knowing before a tap.
            Spacer(Modifier.height(5.dp))
            if (asked.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                for (blank in asked) Text(
                    blank.name, Modifier.clip(RoundedCornerShape(6.dp)).background(palette.mark).padding(horizontal = 6.dp), palette.onMark, style = type.small,
                )
            } else Note(if (at == null) "" else clockText(at.hour, at.minute))
        }
        val more = stringResource(Res.string.home_more, shortcut.name)
        Box(Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape).tap(onClick = onOpen).semantics { contentDescription = more }, Alignment.Center) {
            Icon(Icons.More, null, tint = tone.soft)
        }
    }
}

@Composable
private fun Examples(onPick: (String) -> Unit) {
    SectionTitle(stringResource(Res.string.home_try), first = true)
    for (example in listOf(Res.string.home_example_1, Res.string.home_example_2, Res.string.home_example_3, Res.string.home_example_4)) {
        val text = stringResource(example)
        Text(
            text, Modifier.bleed().fillMaxWidth().clip(RoundedCornerShape(14.dp)).tap { onPick(text) }.padding(horizontal = 12.dp, vertical = 11.dp), tone.text, style = type.line,
        )
    }
}

@Composable
private fun Recent(past: List<PastTask>, onStart: (String) -> Unit, onClear: () -> Unit) {
    var open by remember { mutableStateOf<PastTask?>(null) }
    SectionTitle(stringResource(Res.string.home_recent))
    for (task in past.take(12)) {
        val result = if (task.outcome == Outcome.Done) task.result else outcomeText(task.outcome)
        Column(
            Modifier.bleed().fillMaxWidth().clip(RoundedCornerShape(14.dp)).tap(stringResource(Res.string.recent_open)) { open = task.takeUnless { open === it } }
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(task.said, color = tone.text, style = type.body, maxLines = if (open === task) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            Note(result)
            if (open === task) {
                if (result != task.result) Note(task.result)
                Note(factsText(task.steps, task.seconds, task.microDollars, task.usedModel))
                TextKey(stringResource(Res.string.again), icon = Icons.Again) { onStart(task.said) }
            }
        }
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Note(stringResource(Res.string.recent_note), Modifier.weight(1f))
        TextKey(stringResource(Res.string.recent_clear), onClick = onClear)
    }
}
