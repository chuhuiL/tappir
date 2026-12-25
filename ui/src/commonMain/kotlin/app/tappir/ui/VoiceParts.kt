package app.tappir.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.Deaf
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.Wake
import app.tappir.ui.resources.*
import org.jetbrains.compose.resources.stringResource

/** What is being heard, over whatever page is open. Other apps get the same from the shell of the phone, as a small card. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HearingDesk(hearing: Hearing, onGo: () -> Unit, onCancel: () -> Unit) {
    val on = hearing is Hearing.Listening || hearing is Hearing.Heard
    // On its way out it still shows the last words.
    var shown by remember { mutableStateOf<Hearing?>(null) }
    if (on) shown = hearing
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(on) { if (on) haptic.performHapticFeedback(HapticFeedbackType.Confirm) }
    @Suppress("DEPRECATION") // See App.kt.
    BackHandler(on, onCancel)
    AnimatedVisibility(on, enter = fadeIn(tween(150)) + slideInVertically(tween(150)) { it / 6 }, exit = fadeOut(tween(150))) {
        CompositionLocalProvider(LocalTone provides palette.desk) {
            Box(Modifier.fillMaxSize().padding(top = 120.dp), Alignment.BottomCenter) {
                Column(
                    // Takes the taps, or they would reach the page underneath.
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(tone.back).pointerInput(Unit) {}
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(24.dp),
                ) {
                    val now = shown
                    val words = if (now is Hearing.Heard) now.said else (now as? Hearing.Listening)?.text.orEmpty()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Note(stringResource(if (now !is Hearing.Heard) Res.string.voice_listening else if (now.sure) Res.string.voice_heard else Res.string.voice_unsure), Modifier.weight(1f))
                        if (now is Hearing.Listening) LoudBars(now.level)
                    }
                    // A long sentence scrolls, so that the way out is always there. The newest words stay in sight.
                    val scroll = rememberScrollState()
                    LaunchedEffect(words, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                    Text(
                        words.ifEmpty { stringResource(Res.string.voice_go_ahead) },
                        Modifier.weight(1f, fill = false).padding(top = 10.dp, bottom = 18.dp).heightIn(min = 48.dp).verticalScroll(scroll)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        if (words.isEmpty()) tone.soft else tone.text, style = type.line,
                    )
                    if (now is Hearing.Heard && !now.sure) TwoKeys(
                        left = { BigKey(stringResource(Res.string.voice_not_you), it, Weight.Plain, onClick = onCancel) },
                        right = { BigKey(stringResource(Res.string.voice_go), it, onClick = onGo) },
                    ) else BigKey(stringResource(Res.string.voice_cancel), Modifier.fillMaxWidth(), Weight.Plain, onClick = onCancel)
                }
            }
        }
    }
}

/** Five bars that follow the voice. */
@Composable
private fun LoudBars(level: Float) {
    val color = tone.text
    Canvas(Modifier.size(44.dp, 24.dp)) {
        val wide = size.width / 9
        listOf(0.5f, 0.8f, 1f, 0.7f, 0.45f).forEachIndexed { i, share ->
            val high = maxOf(wide, size.height * level * share)
            drawRoundRect(color, Offset(i * 2 * wide, (size.height - high) / 2), Size(wide, high), CornerRadius(wide / 2))
        }
    }
}

/** "Listen for “Hey Tappir”: always." Before the microphone opens for the first time it says what that means. */
@Composable
fun WakeSetting(wake: Wake, hearing: Hearing, onWake: (Wake) -> Unit) {
    var asked by remember { mutableStateOf<Wake?>(null) }
    val names = listOf(stringResource(Res.string.wake_off), stringResource(Res.string.wake_screen_on), stringResource(Res.string.wake_always))
    val name = names[wake.ordinal]
    SettingLine(stringResource(Res.string.settings_wake), name) {
        SlotMenu(name, stringResource(Res.string.edit), names) { i ->
            val new = Wake.entries[i]
            if (wake == Wake.Off && new != Wake.Off) asked = new else { asked = null; if (new != wake) onWake(new) }
        }
    }
    asked?.let { new ->
        Card {
            Inset {
                Text(stringResource(Res.string.wake_before), color = tone.text, style = type.title)
                for (line in listOf(if (new == Wake.Always) Res.string.wake_open_always else Res.string.wake_open_screen, Res.string.wake_private, if (new == Wake.Always) Res.string.wake_battery_always else Res.string.wake_battery_screen, Res.string.wake_anyone)) {
                    Text(stringResource(line), Modifier.padding(top = 10.dp), tone.text, style = type.body)
                }
                Spacer(Modifier.height(16.dp))
                TwoKeys(
                    left = { BigKey(stringResource(Res.string.wake_no), it, Weight.Plain, small = true) { asked = null } },
                    right = { BigKey(stringResource(Res.string.wake_yes), it, small = true) { asked = null; onWake(new) } },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    val trouble = (hearing as? Hearing.NoMicrophone)?.why
    if (wake != Wake.Off) Note(
        stringResource(
            when (trouble) {
                null -> Res.string.wake_stop
                Deaf.NotAllowed -> Res.string.wake_not_allowed
                Deaf.Taken -> Res.string.wake_taken
                Deaf.NeedsTap, Deaf.Failed -> Res.string.wake_failed
            },
        ),
    )
}
