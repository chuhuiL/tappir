package app.tappir.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.BrainFailure
import app.tappir.core.contract.BrainSetup
import app.tappir.core.contract.Settings
import app.tappir.core.contract.Wire
import app.tappir.ui.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private const val OWN = "own"
private val WireNames = listOf(Wire.ChatCompletions to "Chat Completions", Wire.AnthropicMessages to "Anthropic Messages", Wire.OpenAiResponses to "Responses")

private sealed interface Trial {
    data object None : Trial
    data object Running : Trial
    data object Works : Trial
    data class Failed(val failure: BrainFailure) : Trial
}

/** Pick a model, give it a key, try it, and see plainly who will get the screen before agreeing. */
@Composable
fun BrainScreen(
    settings: Settings,
    known: List<BrainSetup>,
    hasKey: (String) -> Boolean,
    test: suspend (BrainSetup, String?) -> BrainFailure?,
    onUse: (BrainSetup, String?) -> Unit,
    onForgetKey: (String) -> Unit,
    title: String?,
    onBack: (() -> Unit)?,
    /** "2 / 2" in the first run. */
    progress: String = "",
    actions: @Composable RowScope.() -> Unit = {},
    onLater: (() -> Unit)? = null,
) {
    val own = BrainSetup(OWN, "", Wire.ChatCompletions, "", "")
    // What the owner changed before wins over the ready-made entry with the same id.
    val choices = remember(settings.brains, known) {
        known.map { k -> settings.brains.firstOrNull { it.id == k.id } ?: k } + settings.brains.filter { b -> b.id != OWN && known.none { it.id == b.id } }
    }
    var draft by remember { mutableStateOf(settings.brains.firstOrNull { it.id == settings.brainId }) }
    var key by remember { mutableStateOf("") }
    var trial by remember { mutableStateOf<Trial>(Trial.None) }
    var forgotten by remember { mutableStateOf(emptySet<String>()) }
    val scope = rememberCoroutineScope()
    val notices = LocalNotices.current

    fun edit(new: BrainSetup, newKey: String = key) {
        if (new.id != draft?.id) key = "" else key = newKey
        draft = new
        trial = Trial.None
    }

    val now = draft
    val keyStored = now != null && hasKey(now.id) && now.id !in forgotten
    // A key belongs to the address it was given for. It does not go to another one without being typed again.
    val keyHome = now?.let { n -> (settings.brains + known).firstOrNull { it.id == n.id } }
    val keyKept = keyStored && (keyHome == null || host(keyHome.baseUrl) == host(now.baseUrl))
    val problem = when {
        now == null -> ""
        now.needsKey && "://" !in now.baseUrl -> stringResource(Res.string.brain_need_address)
        now.model.isBlank() -> stringResource(Res.string.brain_need_model)
        now.needsKey && key.isBlank() && !keyKept -> stringResource(Res.string.brain_need_key)
        else -> null
    }
    fun ready(go: (BrainSetup, String?) -> Unit) {
        if (problem == null) go(now!!.trimmed(), key.trim().ifEmpty { null })
        else if (problem.isNotEmpty()) notices.show(Notice(problem))
    }

    Page(
        title = title, onBack = onBack, actions = actions,
        bottom = if (now == null && onLater == null) null else ({
            val keys: @Composable () -> Unit = {
                ActionColumn(text = if (now == null) null else ({ Outlook(now, trial) })) {
                    if (now != null) TwoKeys(
                        {
                            BigKey(stringResource(Res.string.brain_test), it, Weight.Plain, enabled = trial != Trial.Running) {
                                ready { setup, typed ->
                                    trial = Trial.Running
                                    scope.launch {
                                        val asked = draft to key
                                        val failure = try {
                                            test(setup, typed)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            e as? BrainFailure ?: BrainFailure(BrainFailure.Kind.Other, e.message.orEmpty())
                                        }
                                        // An answer about settings that have been changed meanwhile says nothing.
                                        if (asked == draft to key) trial = if (failure == null) Trial.Works else Trial.Failed(failure)
                                    }
                                }
                            }
                        },
                        { BigKey(stringResource(if (host(now.baseUrl) == null) Res.string.brain_use_local else Res.string.brain_use), it) { ready(onUse) } },
                    )
                    if (onLater != null) {
                        if (now != null) TextKey(stringResource(Res.string.first_later), Modifier.fillMaxWidth().padding(top = 6.dp), onClick = onLater)
                        else Box(Modifier.fillMaxWidth(), Alignment.Center) { GlassKey(stringResource(Res.string.first_later), onClick = onLater) }
                    }
                }
            }
            if (now == null) keys() else Panel { keys() }
        }),
    ) {
        if (progress.isNotEmpty()) Note(progress, Modifier.padding(bottom = 6.dp))
        Text(stringResource(Res.string.brain_title), color = tone.text, style = type.display)
        Note(stringResource(Res.string.brain_note), Modifier.padding(top = 8.dp, bottom = 18.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (choice in choices) {
                val on = now?.id == choice.id
                Choice(choice.name, host(choice.baseUrl) ?: stringResource(Res.string.brain_on_phone), on, { if (!on) edit(choice) }) {
                    if (now != null) BrainFields(now, key, keyStored, keyKept, false, ::edit) { onForgetKey(now.id); forgotten = forgotten + now.id }
                }
            }
            val on = now?.id == OWN
            Choice(stringResource(Res.string.brain_custom), stringResource(Res.string.brain_custom_note), on, { if (!on) edit(settings.brains.firstOrNull { it.id == OWN } ?: own) }) {
                if (now != null) BrainFields(now, key, keyStored, keyKept, true, ::edit) { onForgetKey(OWN); forgotten = forgotten + OWN }
            }
        }
    }
}

private fun BrainSetup.trimmed() = copy(name = name.trim().ifEmpty { model.trim() }, baseUrl = baseUrl.trim().trimEnd('/'), model = model.trim())

/** Who gets what, and how the test went. */
@Composable
private fun Outlook(setup: BrainSetup, trial: Trial) {
    val host = host(setup.baseUrl)
    val result = when (trial) {
        Trial.None -> null
        Trial.Running -> stringResource(Res.string.brain_testing)
        Trial.Works -> stringResource(Res.string.brain_works)
        is Trial.Failed -> failureText(trial.failure, setup)
    }
    if (result != null) {
        Text(result, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, tone.text, style = type.line)
        val said = (trial as? Trial.Failed)?.failure?.message
        if (!said.isNullOrBlank()) Note(stringResource(Res.string.fail_said, said), Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(10.dp))
    }
    if (host != null) Note(stringResource(Res.string.brain_goes, host))
    else if (!setup.needsKey) Note(stringResource(Res.string.brain_stays))
}

@Composable
private fun Choice(name: String, note: String, on: Boolean, onPick: () -> Unit, fields: @Composable () -> Unit) = Card {
    Row(
        Modifier.bleed().fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp))
            .selectable(on, remember { MutableInteractionSource() }, ripple(), role = Role.RadioButton, onClick = onPick).padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = tone.text, style = type.title)
            Note(note)
        }
        Spacer(Modifier.width(12.dp))
        val mark = palette.primary
        val ring = tone.soft
        Canvas(Modifier.size(22.dp)) { if (on) drawCircle(mark) else drawCircle(ring, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx())) }
    }
    AnimatedVisibility(on) { Column(Modifier.padding(top = 14.dp, bottom = 6.dp), Arrangement.spacedBy(14.dp)) { fields() } }
}

@Composable
private fun BrainFields(
    setup: BrainSetup, key: String, keyStored: Boolean, keyKept: Boolean, own: Boolean, edit: (BrainSetup, String) -> Unit, onForget: () -> Unit,
) {
    // On a white card the fields need the paper behind them to be seen.
    Inset {
        val plain = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false)
        if (setup.needsKey) Column {
            Field(
                stringResource(Res.string.brain_key), key, hint = if (keyKept) stringResource(Res.string.brain_key_kept) else "",
                options = plain.copy(keyboardType = KeyboardType.Password), show = PasswordVisualTransformation(),
            ) { edit(setup, it) }
            Note(stringResource(Res.string.brain_key_note), Modifier.padding(top = 6.dp))
            if (keyStored) TextKey(stringResource(Res.string.brain_key_remove), onClick = onForget)
        }
        if (own) Field(stringResource(Res.string.brain_name), setup.name) { edit(setup.copy(name = it), key) }
        Field(stringResource(Res.string.brain_model), setup.model, options = plain) { edit(setup.copy(model = it), key) }
        if (setup.needsKey || setup.baseUrl.isNotEmpty()) Field(
            stringResource(Res.string.brain_address), setup.baseUrl, hint = "https://", options = plain.copy(keyboardType = KeyboardType.Uri),
        ) { edit(setup.copy(baseUrl = it), key) }
        if (own) Sentence(stringResource(Res.string.brain_wire), style = type.line, title = false) {
            SlotMenu(WireNames.first { it.first == setup.wire }.second, stringResource(Res.string.edit), WireNames.map { it.second }, type.line) { i ->
                edit(setup.copy(wire = WireNames[i].first), key)
            }
        }
    }
}
