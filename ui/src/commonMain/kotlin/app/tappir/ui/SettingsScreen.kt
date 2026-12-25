package app.tappir.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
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

/** Every setting is a sentence, and the highlighted word is what can be changed. */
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
        val brainText = brain?.name ?: stringResource(Res.string.settings_pick)
        SettingLine(stringResource(if (brain == null) Res.string.settings_brain_none else Res.string.settings_brain), brainText) {
            SlotButton(brainText, stringResource(Res.string.edit), onClick = onBrain)
        }

        @Composable
        fun limitLine(sentence: String, value: Long?, choices: List<Long?>, change: (Settings, Long?) -> Settings) {
            val text = value?.let(::dollars) ?: unlimited
            SettingLine(sentence, text) { SlotMenu(text, stringResource(Res.string.edit), choices.map { it?.let(::dollars) ?: unlimited }) { i -> onChange { change(it, choices[i]) } } }
        }
        limitLine(
            stringResource(if (settings.taskLimit == null) Res.string.settings_task_free else Res.string.settings_task), settings.taskLimit, TaskLimits,
        ) { s, limit -> s.copy(taskLimit = limit) }
        limitLine(
            stringResource(if (settings.dayLimit == null) Res.string.settings_day_free else Res.string.settings_day), settings.dayLimit, DayLimits,
        ) { s, limit -> s.copy(dayLimit = limit) }

        val languages = listOf(null, Lang.Zh, Lang.En)
        val names = listOf(stringResource(Res.string.settings_language_phone), "中文", "English")
        val language = names[languages.indexOf(settings.lang)]
        SettingLine(stringResource(Res.string.settings_language), language) {
            SlotMenu(language, stringResource(Res.string.edit), names) { i -> onChange { it.copy(lang = languages[i]) } }
        }
        if (platform == Platform.Android) {
            val pill = stringResource(if (settings.pill) Res.string.settings_pill_on else Res.string.settings_pill_off)
            SettingLine(stringResource(Res.string.settings_pill), pill) {
                SlotButton(pill, stringResource(Res.string.edit)) { onChange { it.copy(pill = !it.pill) } }
            }
        }
        if (hearing != null) WakeSetting(settings.wake, hearing, onWake)
        if (platform == Platform.IPhone) {
            SectionTitle(stringResource(Res.string.iphone_voice))
            Note(stringResource(Res.string.iphone_voice_siri))
            Note(stringResource(Res.string.iphone_voice_words), Modifier.padding(top = 10.dp))
        }

        Spacer(Modifier.height(20.dp))
        Card { ActionRow(stringResource(Res.string.details_title), stringResource(Res.string.settings_details_note), onClick = onDetails) }
        if (setup.isNotEmpty()) {
            SectionTitle(stringResource(Res.string.settings_needs))
            Card {
                for (step in setup) ActionRow(
                    setupName(step.id), end = stringResource(if (step.done) Res.string.setup_on else Res.string.setup_off),
                ) { if (step.id == SetupStepId.Brain) onBrain() else onSetup(step.id) }
            }
        }
        Note(stringResource(Res.string.settings_about), Modifier.padding(top = 32.dp))
    }
}

@Composable
internal fun SettingLine(sentence: String, value: String, slot: @Composable () -> Unit) = Column(Modifier.padding(vertical = 13.dp)) {
    val name = slotNames(sentence).single()
    Sentence(sentence, spoken = fill(sentence, mapOf(name to value)), title = false) { slot() }
}
