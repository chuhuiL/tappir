package dev.phoneagent.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.phoneagent.core.contract.AgentState
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.OpenQuestion
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.Question
import dev.phoneagent.core.contract.Reply
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.ui.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** What it is doing, live. The desk holds the one thing the owner can do now: stop it, answer it, or take over. */
@Composable
fun RunningScreen(state: AgentState, beganAtMs: Long?, nowMs: () -> Long, onReply: (Reply) -> Unit, onStop: () -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
    val waiting = state.phase == Phase.Asking || state.phase == Phase.HandedOver
    Page(
        title = stringResource(Res.string.app_name),
        scroll = scroll,
        // While a question fills the desk, Stop moves up here. It is never out of sight.
        actions = { if (waiting) StopKey(onStop) },
        desk = {
            val question = state.question
            val open = state.openQuestion
            val handOver = state.handOver
            when {
                question != null -> key(question.id) { QuestionDesk(question, onReply) } // Read from the top again.
                open != null -> key(open) { OpenQuestionDesk(open, onReply) }
                handOver != null -> HandOverDesk(handOver, onReply)
                else -> StopDesk(state, beganAtMs, nowMs, onStop)
            }
        },
    ) {
        Text(state.said, Modifier.semantics { heading() }, tone.text, style = type.sentence)
        Spacer(Modifier.height(24.dp))
        Steps(state.steps, more = true)
        NowLine(state)
    }
}

/**
 * On these pages one key comes up where another one was: Stop where Start was, a yes or "Do it again" where Stop was.
 * A tap on a key that has just come up was meant for the one before, or is the second of a double tap. So keys sleep
 * for [ms] when [about] changes. Tapping on keeps them asleep, except with [impatient]: Stop must never wait for quiet.
 */
@Composable
private fun sleepAtFirst(about: Any?, ms: Long = 600, impatient: Boolean = false): (work: () -> Unit) -> Unit {
    var awake by remember(about) { mutableStateOf(false) }
    var early by remember(about) { mutableIntStateOf(0) }
    LaunchedEffect(about, early) { delay(ms); awake = true }
    return { work -> if (awake) work() else if (!impatient) early++ }
}

@Composable
private fun StopKey(onStop: () -> Unit) = BigKey(stringResource(Res.string.stop), Modifier.padding(vertical = 6.dp), Weight.Stop, Icons.Stop, small = true, onClick = onStop)

@Composable
private fun StopDesk(state: AgentState, beganAtMs: Long?, nowMs: () -> Long, onStop: () -> Unit) = Column {
    val tap = sleepAtFirst(Unit, ms = 350, impatient = true)
    if (beganAtMs != null) {
        var seconds by remember(beganAtMs, state.phase) { mutableIntStateOf(((nowMs() - beganAtMs) / 1000).toInt()) }
        LaunchedEffect(beganAtMs, state.phase) { while (true) { delay(1000); seconds = ((nowMs() - beganAtMs) / 1000).toInt() } }
        val money = state.usage.microDollars?.takeIf { state.usage.calls > 0 }?.let { costText(it, true) }
        Note(listOfNotNull(secondsText(seconds), money).joinToString(" · "), Modifier.padding(start = 4.dp, bottom = 12.dp))
    }
    BigKey(stringResource(Res.string.stop), Modifier.fillMaxWidth(), Weight.Stop, Icons.Stop) { tap(onStop) }
}

/** The facts come from the screen and from our own log, never from the model's words. */
@Composable
private fun QuestionDesk(question: Question, onReply: (Reply) -> Unit) {
    var answered by remember(question.id) { mutableStateOf(false) }
    val tap = sleepAtFirst(question.id)
    fun answer(yes: Boolean) { answered = true; onReply(Reply.Approve(question.id, yes)) }
    DeskColumn(
        text = {
            Text(
                stringResource(Res.string.ask_title, question.action),
                Modifier.semantics { heading(); liveRegion = LiveRegionMode.Assertive }, tone.text, style = type.sentence,
            )
            Spacer(Modifier.height(10.dp))
            Fact(stringResource(Res.string.ask_to), question.recipient)
            Fact(stringResource(Res.string.ask_what), question.content)
            Fact(stringResource(Res.string.ask_app), question.app)
            Spacer(Modifier.height(10.dp))
            Note(stringResource(if (question.risk >= Risk.Serious) Res.string.ask_serious else Res.string.ask_silence))
        },
    ) {
        TwoKeys(
            { BigKey(stringResource(Res.string.ask_no), it, Weight.Plain, enabled = !answered) { answer(false) } },
            // The title above has all of it. A long text here would push the facts off the desk.
            { BigKey(question.action, it, enabled = !answered, maxLines = 3) { tap { answer(true) } } },
        )
    }
}

@Composable
private fun Fact(name: String, value: String) {
    if (value.isEmpty()) return
    if (LocalDensity.current.fontScale > 1.3f) Column(Modifier.padding(vertical = 3.dp).semantics(mergeDescendants = true) {}) {
        Note(name)
        Text(value, color = tone.text, style = type.line)
    } else Row(Modifier.padding(vertical = 3.dp).semantics(mergeDescendants = true) {}) {
        Text(name, Modifier.padding(top = 3.dp).width(56.dp.grown()), tone.soft, style = type.body)
        Text(value, color = tone.text, style = type.line)
    }
}

/** Passes on one reply and sleeps again: a second one would answer whatever is asked next. */
@Composable
private fun oneReply(about: Any, onReply: (Reply) -> Unit): (Reply) -> Unit {
    var sent by remember(about) { mutableIntStateOf(0) }
    val tap = sleepAtFirst(about to sent)
    return { reply -> tap { sent++; onReply(reply) } }
}

@Composable
private fun OpenQuestionDesk(question: OpenQuestion, onReply: (Reply) -> Unit) {
    var own by remember(question) { mutableStateOf("") }
    val reply = oneReply(question, onReply)
    fun say(text: String) { if (text.isNotBlank()) reply(Reply.Say(text.trim())) }
    DeskColumn(
        text = {
            Text(question.text, Modifier.semantics { heading(); liveRegion = LiveRegionMode.Assertive }, tone.text, style = type.line)
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (choice in question.choices) BigKey(choice, Modifier.fillMaxWidth(), Weight.Plain) { say(choice) }
            }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(
                "", own, Modifier.weight(1f), stringResource(if (question.choices.isEmpty()) Res.string.ask_answer else Res.string.ask_own),
                options = KeyboardOptions(imeAction = ImeAction.Send), actions = KeyboardActions(onSend = { say(own) }),
            ) { own = it }
            if (own.isNotBlank()) {
                Spacer(Modifier.width(10.dp))
                BigKey(stringResource(Res.string.ask_answer)) { say(own) }
            }
        }
    }
}

@Composable
private fun HandOverDesk(reason: String, onReply: (Reply) -> Unit) {
    val reply = oneReply(reason, onReply)
    DeskColumn(
        text = {
            Text(stringResource(Res.string.now_handed), Modifier.semantics { heading() }, tone.text, style = type.sentence)
            Spacer(Modifier.height(6.dp))
            Text(reason, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, tone.text, style = type.line)
        },
    ) {
        TwoKeys(
            { BigKey(stringResource(Res.string.hand_quit), it, Weight.Plain) { reply(Reply.HandedBack(false)) } },
            { BigKey(stringResource(Res.string.hand_done), it) { reply(Reply.HandedBack(true)) } },
        )
    }
}

/** The steps on one thread, oldest first. [more] lets the thread run on into the line for what happens now. */
@Composable
internal fun ColumnScope.Steps(steps: List<LogLine>, more: Boolean) {
    steps.forEachIndexed { i, line ->
        val thread = tone.line
        val dot = tone.soft
        val first = type.body.lineHeight
        val last = i == steps.lastIndex && !more
        Row(Modifier.height(IntrinsicSize.Min).semantics(mergeDescendants = true) {}) {
            Canvas(Modifier.width(14.dp).fillMaxHeight()) {
                val y = first.toPx() / 2
                val x = size.width / 2
                if (i > 0) drawLine(thread, Offset(x, 0f), Offset(x, y - 8.dp.toPx()), 2.dp.toPx())
                if (!last) drawLine(thread, Offset(x, y + 8.dp.toPx()), Offset(x, size.height), 2.dp.toPx())
                if (line.worked) drawCircle(dot, 4.dp.toPx(), Offset(x, y)) else drawCircle(dot, 3.5.dp.toPx(), Offset(x, y), style = Stroke(1.5.dp.toPx()))
            }
            Column(Modifier.padding(start = 14.dp, bottom = if (last) 0.dp else 16.dp)) {
                Text(line.did, color = if (line.worked) tone.text else tone.soft, style = type.body)
                val result = listOf(line.result, if (line.sure) "" else stringResource(Res.string.step_unsure)).filter { it.isNotBlank() }
                if (result.isNotEmpty()) Note(result.joinToString(" · "))
            }
        }
    }
}

/** A dot that beats once for every step: still while it thinks, a ring while it waits for the owner. */
@Composable
private fun NowLine(state: AgentState) {
    val beat = remember { Animatable(1f) }
    LaunchedEffect(state.steps.size, state.now) { beat.snapTo(0f); beat.animateTo(1f, tween(700)) }
    val mark = palette.mark
    val thread = tone.line
    val first = type.line.lineHeight
    val waiting = state.phase == Phase.Asking || state.phase == Phase.HandedOver || state.phase == Phase.Paused
    Row(Modifier.height(IntrinsicSize.Min)) {
        Canvas(Modifier.width(14.dp).fillMaxHeight()) {
            val at = Offset(size.width / 2, first.toPx() / 2)
            if (state.steps.isNotEmpty()) drawLine(thread, Offset(at.x, 0f), Offset(at.x, at.y - 10.dp.toPx()), 2.dp.toPx())
            if (waiting) drawCircle(mark, 5.5.dp.toPx(), at, style = Stroke(3.dp.toPx()))
            else {
                drawCircle(mark, 7.dp.toPx(), at)
                if (beat.value < 1f) drawCircle(mark.copy(alpha = 1f - beat.value), (7 + 9 * beat.value).dp.toPx(), at, style = Stroke(2.dp.toPx()))
            }
        }
        Column(Modifier.padding(start = 14.dp)) {
            val text = if (waiting || state.now.isBlank()) phaseText(state.phase) else state.now
            Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, tone.text, style = type.title.copy(lineHeight = type.line.lineHeight))
            if (state.replaying) Note(stringResource(Res.string.now_replaying))
        }
    }
}

/** The result in large type, what it took, and the way to keep it. */
@Composable
fun FinishedScreen(state: AgentState, past: PastTask?, onSave: () -> Unit, onAgain: () -> Unit, onClose: () -> Unit) {
    val ending = state.ending ?: return
    var open by rememberSaveable(state.taskId) { mutableStateOf(false) }
    val tap = sleepAtFirst(state.taskId)
    Page(
        title = stringResource(Res.string.app_name),
        desk = {
            Column {
                if (state.canSave) {
                    Note(stringResource(Res.string.finished_save_why), Modifier.padding(start = 4.dp, bottom = 12.dp))
                    BigKey(stringResource(Res.string.finished_save), Modifier.fillMaxWidth()) { tap(onSave) }
                    Spacer(Modifier.height(10.dp))
                }
                TwoKeys(
                    { BigKey(stringResource(Res.string.again), it, Weight.Plain) { tap(onAgain) } },
                    { BigKey(stringResource(Res.string.ok), it, if (state.canSave) Weight.Plain else Weight.Main) { tap(onClose) } },
                )
            }
        },
    ) {
        Row(Modifier.padding(top = 20.dp)) {
            LineStart(type.title) { EndMark(ending.outcome) }
            Spacer(Modifier.width(12.dp))
            Text(outcomeText(ending.outcome), color = tone.text, style = type.title)
        }
        Text(
            ending.text, Modifier.padding(top = 14.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite }, tone.text,
            style = if (ending.text.length > 40) type.sentence else type.display,
        )
        Note(factsText(state.steps.size, past?.seconds, state.usage.microDollars, state.usage.calls > 0), Modifier.padding(top = 14.dp))
        SectionTitle(stringResource(Res.string.finished_you_said))
        Text(state.said, color = tone.text, style = type.body)
        if (state.steps.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Fold(stringResource(Res.string.finished_steps), open, { open = it }) { Spacer(Modifier.height(8.dp)); Steps(state.steps, more = false) }
        }
    }
}

/** Shape, not only colour: full when done, half when half done, a ring when open, a square when stopped. */
@Composable
private fun EndMark(outcome: Outcome) {
    val mark = palette.mark
    val quiet = tone.soft
    Canvas(Modifier.size(18.dp).clearAndSetSemantics {}) {
        val ring = Stroke(3.dp.toPx())
        when (outcome) {
            Outcome.Done -> drawCircle(mark)
            Outcome.Unsure -> drawCircle(mark, size.minDimension / 2 - 1.5.dp.toPx(), style = ring)
            Outcome.Partly -> {
                drawArc(mark, 90f, 180f, true)
                drawCircle(mark, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
            }
            Outcome.NotDone -> drawCircle(quiet, size.minDimension / 2 - 1.5.dp.toPx(), style = ring)
            Outcome.Stopped -> drawRoundRect(quiet, Offset.Zero, Size(size.width, size.height), CornerRadius(4.dp.toPx()))
        }
    }
}
