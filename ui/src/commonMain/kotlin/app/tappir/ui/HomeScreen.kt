package app.tappir.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.BrainSetup
import app.tappir.core.contract.Origin
import app.tappir.core.contract.SetupStepId
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.Trigger
import app.tappir.ui.resources.*
import org.jetbrains.compose.resources.painterResource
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
    val setup = missing ?: SetupStepId.Brain.takeIf { brain == null }
    var all by remember { mutableStateOf(false) }
    Page(
        paperWidth = 860.dp, light = 1f,
        header = {
            Spacer(Modifier.width(8.dp))
            Image(painterResource(Res.drawable.tappir), null, Modifier.size(42.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.app_name), Modifier.weight(1f).semantics { heading() }, tone.text, style = type.display)
            Row(Modifier.glass().padding(horizontal = 2.dp)) {
                IconKey(Icons.Import, stringResource(Res.string.home_import), onImport)
                IconKey(Icons.Settings, stringResource(Res.string.home_settings), onSettings)
            }
        },
        wideBottom = true,
        bottom = { Composer(said, onSaid, focus, brain, onStart, onSpeak) },
    ) {
        if (setup != null) Group {
            val model = setup == SetupStepId.Brain
            ActionRow(
                if (model) stringResource(Res.string.home_no_brain) else stringResource(Res.string.home_not_ready, setupName(setup)),
                icon = Icons.Settings,
            ) { if (model) onPickBrain() else onSetup(setup) }
        } else if (past.isEmpty()) Examples { onSaid(it); focus.requestFocus() }
        if (shortcuts.isNotEmpty()) {
            Row(Modifier.padding(top = if (past.isEmpty() || setup != null) 20.dp else 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.home_shortcuts), Modifier.weight(1f).semantics { heading() }, tone.text, style = type.line)
                if (shortcuts.size > 4) TextKey(stringResource(if (all) Res.string.home_less else Res.string.home_all)) { all = !all }
            }
            Spacer(Modifier.height(4.dp))
            // What the owner has kept comes first, the newest at the top. What came with the app follows.
            val (given, own) = shortcuts.partition { it.origin == Origin.BuiltIn }
            val sorted = own + given // The store already has the newest first.
            ShortcutGrid(if (all) sorted else sorted.take(4), onTap, onOpen)
        }
        if (past.isNotEmpty()) Recent(past, onStart, onClearPast)
    }
}

@Composable
private fun Composer(
    said: String, onSaid: (String) -> Unit, focus: FocusRequester, brain: BrainSetup?,
    onStart: (String) -> Unit, onSpeak: (() -> Unit)?,
) {
    val go = { if (said.isNotBlank()) onStart(said.trim()) }
    val prompt = stringResource(Res.string.home_say)
    Column(Modifier.fillMaxWidth().glass(Glass.Composer).padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 14.dp)) {
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                said,
                { if (it == said + "\n") go() else onSaid(it.replace('\n', ' ')) },
                Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = prompt },
                textStyle = type.fact.copy(color = tone.text), cursorBrush = SolidColor(palette.primary), maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { go() }),
                decorationBox = { inner ->
                    Box(Modifier.heightIn(min = 56.dp).padding(vertical = 4.dp), Alignment.CenterStart) {
                        if (said.isEmpty()) Text(prompt, Modifier.clearAndSetSemantics {}, tone.soft, style = type.fact.copy(fontWeight = FontWeight.Normal))
                        inner()
                    }
                },
            )
            if (onSpeak != null) IconKey(Icons.Mic, stringResource(Res.string.home_speak), onSpeak)
            Spacer(Modifier.width(8.dp))
            val label = stringResource(Res.string.home_send)
            val ready = said.isNotBlank()
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(if (ready) palette.primary else palette.tokenFill).tap(enabled = ready, onClick = go)
                    .semantics { contentDescription = label }, Alignment.Center,
            ) { Icon(Icons.Go, null, Modifier.size(28.dp), if (ready) palette.onPrimary else palette.tokenText) }
        }
        if (brain != null) {
            val host = host(brain.baseUrl)
            Row(Modifier.padding(top = 4.dp, end = 10.dp).heightIn(max = 84.dp).verticalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Lock, null, Modifier.size(14.dp), tone.soft)
                Spacer(Modifier.width(6.dp))
                Text(if (host == null) stringResource(Res.string.home_stays) else stringResource(Res.string.home_goes_to, host), color = tone.soft, style = type.foot)
            }
        }
    }
}

@Composable
private fun ShortcutGrid(shortcuts: List<Shortcut>, onTap: (Shortcut) -> Unit, onOpen: (Shortcut) -> Unit) {
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (scale > 1.3f) 1 else (maxWidth / 160.dp).toInt().coerceIn(1, 4)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (row in shortcuts.chunked(columns)) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (s in row) ShortcutCard(s, Modifier.weight(1f).fillMaxHeight(), { onTap(s) }, { onOpen(s) })
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ShortcutCard(shortcut: Shortcut, modifier: Modifier, onTap: () -> Unit, onOpen: () -> Unit) {
    val tile = Icons.tile(shortcut, palette.dark)
    val shape = RoundedCornerShape(24.dp)
    Column(modifier.clip(shape).background(tile?.fill ?: tone.card).border(.5.dp, palette.edge, shape).heightIn(min = 124.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (tile == null) ShortcutIcon(shortcut.icon, 28.dp)
                else Icon(tile.symbol, null, Modifier.size(28.dp), tile.ink)
            }
            IconKey(Icons.More, stringResource(Res.string.home_more, shortcut.name), onOpen)
        }
        // Separate targets: the detail button never shares a pixel with Run.
        Column(Modifier.fillMaxWidth().weight(1f).heightIn(min = 72.dp).tap(stringResource(Res.string.run), onClick = onTap)
            .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.Bottom) {
            Text(shortcut.name, color = tone.text, style = type.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val asked = shortcut.blanks.count { it.asked }
            val at = shortcut.triggers.filterIsInstance<Trigger.AtTime>().firstOrNull { it.on }
            val meta = when {
                at != null -> clockText(at.hour, at.minute)
                asked == 1 -> stringResource(Res.string.home_one)
                asked > 1 -> stringResource(Res.string.home_asks, asked)
                else -> null
            }
            if (meta != null) Text(meta, color = tone.soft, style = type.foot)
        }
    }
}

@Composable
private fun Examples(onPick: (String) -> Unit) {
    SectionTitle(stringResource(Res.string.home_try), first = true)
    Group {
        val examples = listOf(Res.string.home_example_1 to Icons.Alarm, Res.string.home_example_3 to Icons.Message, Res.string.home_example_4 to Icons.Moon)
        for ((id, icon) in examples) {
            if (id != examples.first().first) Rule()
            val text = stringResource(id)
            ActionRow(text, icon = icon) { onPick(text) }
        }
    }
}

@Composable
private fun Recent(past: List<PastTask>, onStart: (String) -> Unit, onClear: () -> Unit) {
    var open by remember { mutableStateOf<PastTask?>(null) }
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.home_recent), Modifier.weight(1f).semantics { heading() }, tone.text, style = type.line)
        IconKey(Icons.More, stringResource(Res.string.recent_menu)) { menu = !menu }
    }
    if (menu) Group { ActionRow(stringResource(Res.string.recent_clear), stringResource(Res.string.recent_note), Icons.Trash, onClick = onClear) }
    for ((i, task) in past.take(12).withIndex()) {
        if (i > 0) Rule()
        val done = task.outcome == Outcome.Done
        Row(Modifier.bleed().fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(14.dp)).tap(stringResource(Res.string.recent_open)) {
            open = task.takeUnless { open === it }
        }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(task.said, color = tone.text, style = type.body, maxLines = if (open === task) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                Note(if (done) task.result else outcomeText(task.outcome))
            }
            Icon(if (done) Icons.Check else Icons.Next, null, Modifier.size(20.dp), if (done) palette.success else tone.soft)
        }
        if (open === task) {
            if (!done) Note(task.result)
            Note(factsText(task.steps, task.seconds, task.microDollars, task.usedModel))
            TextKey(stringResource(Res.string.again), icon = Icons.Again) { onStart(task.said) }
        }
    }
}
