package app.tappir.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.Lang
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Settings
import app.tappir.core.contract.SetupStep
import app.tappir.core.contract.SetupStepId
import app.tappir.core.contract.Wake
import app.tappir.ui.resources.*
import org.jetbrains.compose.resources.stringResource

private val TaskLimits = listOf(100_000L, 200_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L, null)
private val DayLimits = listOf(1_000_000L, 3_000_000L, 5_000_000L, 10_000_000L, 20_000_000L, null)

/** Groups of rows, as the phone's own settings have them. */
@Composable
fun SettingsScreen(
    settings: Settings,
    setup: List<SetupStep>,
    platform: Platform,
    onBack: () -> Unit,
    onChange: ((Settings) -> Settings) -> Unit,
    onBrain: () -> Unit,
    onDetails: () -> Unit,
    onSetup: (SetupStepId) -> Unit,
    /** Null where the app can't listen. */
    hearing: Hearing? = null,
    onWake: (Wake) -> Unit = {},
) {
    val unlimited = stringResource(Res.string.settings_unlimited)
    Page(title = stringResource(Res.string.settings_title), onBack = onBack) {
        val brain = settings.brains.firstOrNull { it.id == settings.brainId }
        @Composable
        fun limitRow(name: String, value: Long?, choices: List<Long?>, change: (Settings, Long?) -> Settings) =
            PickRow(name, value?.let(::dollars) ?: unlimited, choices.map { it?.let(::dollars) ?: unlimited }) { i -> onChange { change(it, choices[i]) } }

        SectionTitle(stringResource(Res.string.settings_cost), first = true)
        Group {
            ActionRow(stringResource(Res.string.settings_brain), end = brain?.name ?: stringResource(Res.string.settings_pick), arrow = true, onClick = onBrain)
            Rule()
            limitRow(stringResource(Res.string.settings_task), settings.taskLimit, TaskLimits) { s, limit -> s.copy(taskLimit = limit) }
            Rule()
            limitRow(stringResource(Res.string.settings_day), settings.dayLimit, DayLimits) { s, limit -> s.copy(dayLimit = limit) }
        }
        Footer(stringResource(Res.string.settings_cost_note))

        if (hearing != null) {
            SectionTitle(stringResource(Res.string.settings_voice))
            WakeSetting(settings.wake, hearing, onWake)
        }

        if (platform == Platform.Android) {
            SectionTitle(stringResource(Res.string.settings_screen))
            Group {
                SwitchRow(stringResource(Res.string.settings_glow), settings.glow, stringResource(Res.string.settings_glow_note)) { on -> onChange { it.copy(glow = on) } }
                Rule()
                SwitchRow(stringResource(Res.string.settings_pill), settings.pill, stringResource(Res.string.settings_pill_note)) { on -> onChange { it.copy(pill = on) } }
            }
        }
        if (platform == Platform.IPhone) {
            SectionTitle(stringResource(Res.string.iphone_voice))
            Card {
                Text(stringResource(Res.string.iphone_voice_siri), color = tone.text, style = type.body)
                Note(stringResource(Res.string.iphone_voice_words), Modifier.padding(top = 10.dp))
            }
        }

        SectionTitle(stringResource(Res.string.settings_you))
        Group {
            val languages = listOf(null, Lang.Zh, Lang.En)
            val names = listOf(stringResource(Res.string.settings_language_phone), "中文", "English")
            PickRow(stringResource(Res.string.settings_language), names[languages.indexOf(settings.lang)], names) { i -> onChange { it.copy(lang = languages[i]) } }
            Rule()
            ActionRow(stringResource(Res.string.details_title), stringResource(Res.string.settings_details_note), arrow = true, onClick = onDetails)
        }

        if (setup.isNotEmpty()) {
            SectionTitle(stringResource(Res.string.settings_needs))
            Group {
                for (step in setup) {
                    if (step !== setup.first()) Rule()
                    ActionRow(setupName(step.id), end = stringResource(if (step.done) Res.string.setup_on else Res.string.setup_off), arrow = true) {
                        if (step.id == SetupStepId.Brain) onBrain() else onSetup(step.id)
                    }
                }
            }
        }
        Footer(stringResource(Res.string.settings_about), Modifier.padding(top = 16.dp))
    }
}

/** A few words under a group. */
@Composable
internal fun Footer(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), tone.soft, style = type.foot)

/** A row with a short list behind it. */
@Composable
internal fun PickRow(name: String, value: String, choices: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ActionRow(name, end = value, arrow = true) { open = true }
        Box(Modifier.align(Alignment.BottomEnd)) { Choices(open, choices, { open = false }, onPick) }
    }
}
