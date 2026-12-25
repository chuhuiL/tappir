package dev.phoneagent.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Trigger
import dev.phoneagent.ui.resources.*
import org.jetbrains.compose.resources.stringResource

/** Where a shortcut starts. On the iPhone Apple's Shortcuts app does icons and times, so there we only say so. */
@Composable
fun StartRows(platform: Platform, blanks: List<Blank>, triggers: List<Trigger>, onChange: (List<Trigger>) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.start_app), Modifier.weight(1f), tone.text, style = type.body)
        Icon(Icons.Check, null, Modifier.padding(end = 14.dp), tone.text)
    }
    if (platform == Platform.IPhone) {
        Note(stringResource(Res.string.start_iphone))
        return
    }
    SwitchRow(stringResource(Res.string.start_icon), Trigger.Icon in triggers) { on ->
        onChange(if (on) triggers + Trigger.Icon else triggers - Trigger.Icon)
    }
    val at = triggers.filterIsInstance<Trigger.AtTime>().firstOrNull()
    fun put(new: Trigger.AtTime) = onChange(if (at == null) triggers + new else triggers.map { if (it === at) new else it })
    SwitchRow(stringResource(Res.string.start_time), at?.on == true) { on -> put((at ?: Trigger.AtTime(7, 30)).copy(on = on)) }
    AnimatedVisibility(at?.on == true) { if (at != null) Schedule(at, blanks, ::put) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Schedule(at: Trigger.AtTime, blanks: List<Blank>, onChange: (Trigger.AtTime) -> Unit) {
    var editing by remember { mutableStateOf("") }
    Column(Modifier.padding(top = 4.dp, bottom = 8.dp)) {
        Sentence(stringResource(Res.string.start_sentence), style = type.line, spoken = scheduleText(at), title = false) { slot ->
            val text = if (slot == "days") daysText(at.days) else clockText(at.hour, at.minute)
            SlotButton(text, stringResource(Res.string.edit), type.line) { editing = if (editing == slot) "" else slot }
        }
        AnimatedVisibility(editing == "days") { DayPicker(at.days) { onChange(at.copy(days = it)) } }
        AnimatedVisibility(editing == "time") {
            FlowRow(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(10.dp)) {
                Stepper(at.hour, 24, 1, stringResource(Res.string.time_hour)) { onChange(at.copy(hour = it)) }
                Stepper(at.minute, 60, 5, stringResource(Res.string.time_minute)) { onChange(at.copy(minute = it)) }
            }
        }
        val missing = blanks.filter { it.usual.isBlank() }.map { it.name }
        val used = blanks.filter { it.asked && it.usual.isNotBlank() }.map { it.usual }
        val note = when {
            missing.isNotEmpty() -> stringResource(Res.string.start_missing, quoted(missing)) + "\n"
            used.isNotEmpty() -> stringResource(Res.string.start_usual, quoted(used)) + "\n"
            else -> ""
        }
        Note(note + stringResource(Res.string.start_locked), Modifier.padding(top = 12.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayPicker(days: Set<Int>, onChange: (Set<Int>) -> Unit) {
    val chosen = days.ifEmpty { (1..7).toSet() }
    FlowRow(Modifier.padding(top = 14.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        for (day in 1..7) {
            val on = day in chosen
            Box(
                Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(if (on) palette.mark else tone.back)
                    // The last day stays on: a schedule without days would read as "every day".
                    .toggleable(on, remember { MutableInteractionSource() }, ripple(), role = Role.Checkbox) { add ->
                        val new = if (add) chosen + day else chosen - day
                        if (new.isNotEmpty()) onChange(if (new.size == 7) emptySet() else new)
                    }.padding(horizontal = 8.dp),
                Alignment.Center,
            ) { Text(dayName(day), color = if (on) palette.onMark else tone.soft, style = type.body) }
        }
    }
}

@Composable
private fun Stepper(value: Int, count: Int, step: Int, unit: String, onChange: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    // Steps land on round numbers: 32 goes to 35 and 30.
    StepKey(Icons.Minus, stringResource(Res.string.less, unit)) { onChange(((value + step - 1) / step * step - step + count) % count) }
    Text("$value $unit", Modifier.widthIn(min = 62.dp), tone.text, textAlign = TextAlign.Center, style = type.body)
    StepKey(Icons.Plus, stringResource(Res.string.more, unit)) { onChange((value / step * step + step) % count) }
}

@Composable
private fun StepKey(icon: ImageVector, label: String, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).background(tone.back), Alignment.Center) { IconKey(icon, label, onClick) }

/** 「妈妈」、「我到家了」 */
@Composable
internal fun quoted(words: List<String>): String = words.map { stringResource(Res.string.quote, it) }.joinToString(stringResource(Res.string.days_join))
