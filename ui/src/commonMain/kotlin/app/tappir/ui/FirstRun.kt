package app.tappir.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.Platform
import app.tappir.core.contract.SetupStepId
import app.tappir.ui.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** One step of the first run: one page, one thing, one button. The page leaves by itself once the step is done. */
@Composable
fun SetupPage(step: SetupStepId, platform: Platform, progress: String, actions: @Composable RowScope.() -> Unit, onOpen: () -> Unit, onLater: () -> Unit) {
    val go = when (step) {
        SetupStepId.Control -> if (platform == Platform.Android) Res.string.control_go else Res.string.control_iphone_go
        SetupStepId.Pairing -> Res.string.pairing_go
        SetupStepId.Notifications -> Res.string.notifications_go
        SetupStepId.Background -> Res.string.background_go
        SetupStepId.Brain -> Res.string.home_pick
    }
    Page(
        title = stringResource(Res.string.app_name), actions = actions,
        bottom = {
            Column {
                BigKey(stringResource(go), Modifier.fillMaxWidth(), onClick = onOpen)
                Box(Modifier.fillMaxWidth().padding(top = 10.dp), Alignment.Center) { GlassKey(stringResource(Res.string.first_later), onClick = onLater) }
            }
        },
    ) {
        Image(painterResource(Res.drawable.tappir), null, Modifier.size(88.dp))
        Note(progress, Modifier.padding(top = 8.dp))
        when (step) {
            SetupStepId.Control -> if (platform == Platform.Android) AndroidControl() else Plain(Res.string.control_iphone_title, Res.string.control_iphone_lead) { Limits() }
            SetupStepId.Pairing -> { Promise(); Plain(Res.string.pairing_title, Res.string.pairing_lead, first = false) }
            SetupStepId.Notifications -> Plain(Res.string.notifications_title, Res.string.notifications_lead)
            SetupStepId.Background -> Plain(Res.string.background_title, Res.string.background_lead)
            SetupStepId.Brain -> {}
        }
    }
}

/** What the app is for, in the shape the whole app has. */
@Composable
private fun Promise() = Sentence(stringResource(Res.string.first_say), Modifier.padding(top = 6.dp), type.display) { SlotText(it, type.display) }

@Composable
private fun Plain(title: StringResource, lead: StringResource, first: Boolean = true, more: @Composable () -> Unit = {}) {
    Text(
        stringResource(title), Modifier.padding(top = if (first) 6.dp else 32.dp).semantics { heading() }, tone.text, style = if (first) type.display else type.title,
    )
    Text(stringResource(lead), Modifier.padding(top = if (first) 16.dp else 6.dp), tone.text, style = type.body)
    more()
}

/** Says what the permission really allows before asking for it. */
@Composable
private fun AndroidControl() {
    val app = stringResource(Res.string.app_name)
    var stuck by remember { mutableStateOf(false) }
    Promise()
    Text(stringResource(Res.string.control_lead), Modifier.padding(top = 18.dp), tone.text, style = type.body)
    Limits()
    Note(stringResource(Res.string.control_find, app), Modifier.padding(top = 24.dp))
    Spacer(Modifier.height(4.dp))
    Fold(stringResource(Res.string.first_stuck), stuck, { stuck = it }) { Note(stringResource(Res.string.control_stuck, app)) }
}

@Composable
private fun Limits() = Column(Modifier.padding(top = 24.dp), Arrangement.spacedBy(22.dp)) {
    Points(Res.string.first_can, Icons.Check, Res.string.control_can_1, Res.string.control_can_2)
    Points(Res.string.first_wont, Icons.Close, Res.string.control_wont_1, Res.string.control_wont_2)
}

@Composable
private fun Points(title: StringResource, icon: ImageVector, vararg points: StringResource) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(title), Modifier.semantics { heading() }, tone.text, style = type.title)
    for (point in points) Row {
        LineStart(type.body) { Icon(icon, null, Modifier.size(20.dp.grown()), tone.soft) }
        Spacer(Modifier.width(12.dp))
        Text(stringResource(point), color = tone.text, style = type.body)
    }
}
