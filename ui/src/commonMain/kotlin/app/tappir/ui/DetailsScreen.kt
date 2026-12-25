package app.tappir.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.Detail
import app.tappir.ui.resources.*
import org.jetbrains.compose.resources.stringResource

/** The owner's own details for forms. New ones are written as a sentence on the desk: 我的[税号]是[…]。 */
@Composable
fun DetailsScreen(details: List<Detail>, newId: () -> String, onBack: () -> Unit, onSave: (Detail) -> Unit, onDelete: (Detail) -> Unit) {
    var draft by remember { mutableStateOf<Detail?>(null) }
    val now = draft
    Page(
        title = stringResource(Res.string.details_title), onBack = onBack,
        bottom = {
            if (now == null) BigKey(stringResource(Res.string.details_add), Modifier.fillMaxWidth(), icon = Icons.Plus) { draft = Detail(newId(), "", "") }
            else Panel { ActionColumn(text = {
                Sentence(stringResource(Res.string.details_sentence), spoken = fill(stringResource(Res.string.details_sentence), mapOf("label" to now.label, "value" to now.value))) { slot ->
                    if (slot == "label") SlotField(now.label, stringResource(Res.string.details_label)) { draft = now.copy(label = it) }
                    else SlotField(now.value, stringResource(Res.string.details_value)) { draft = now.copy(value = it) }
                }
            }) {
                TwoKeys(
                    { BigKey(stringResource(Res.string.close), it, Weight.Plain) { draft = null } },
                    {
                        BigKey(stringResource(Res.string.save), it, enabled = now.label.isNotBlank() && now.value.isNotBlank()) {
                            onSave(now.copy(label = now.label.trim(), value = now.value.trim())); draft = null
                        }
                    },
                )
            } }
        },
    ) {
        Note(stringResource(Res.string.details_note))
        if (details.isEmpty()) Text(stringResource(Res.string.details_none), Modifier.padding(top = 24.dp), tone.text, style = type.line)
        for ((group, rows) in details.groupBy { it.group }) {
            if (group.isBlank()) Spacer(Modifier.height(16.dp)) else SectionTitle(group)
            Card {
                for (detail in rows) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f).bleed().heightIn(min = 60.dp).clip(RoundedCornerShape(14.dp))
                            .tap(stringResource(Res.string.edit)) { draft = detail }.padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Note(detail.label)
                        Text(detail.value, color = tone.text, style = type.body)
                    }
                    IconKey(Icons.Trash, stringResource(Res.string.delete) + " " + detail.label) { onDelete(detail) }
                }
            }
        }
    }
}
