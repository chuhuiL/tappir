package app.tappir.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.LogLine
import app.tappir.core.contract.OpenQuestion
import app.tappir.core.contract.Phase
import app.tappir.core.contract.Question
import app.tappir.core.contract.Reply
import app.tappir.core.contract.Risk
import app.tappir.ui.resources.*
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** One header through the whole task. Stop never sleeps or changes places with an answer. */
@Composable
fun RunningScreen(state: AgentState, beganAtMs: Long?, nowMs: () -> Long, onReply: (Reply) -> Unit, onStop: () -> Unit) {
    val scroll = rememberScrollState()
    var open by remember(state.taskId) { mutableStateOf(false) }
    val threshold = with(LocalDensity.current) { 48.dp.roundToPx() }
    LaunchedEffect(open, scroll) {
        if (!open) return@LaunchedEffect
        var end = scroll.maxValue
        snapshotFlow { scroll.maxValue }.collect { next ->
            if (next > end && end - scroll.value <= threshold && !scroll.isScrollInProgress) scroll.animateScrollTo(next)
            end = next
        }
    }
    val question = state.question
    val choice = state.openQuestion
    val hand = state.handOver
    val waiting = question != null || choice != null || hand != null
    Page(
        scroll = scroll,
        header = {
            Spacer(Modifier.width(8.dp))
            Orb(!waiting && state.phase != Phase.Paused, waiting || state.phase == Phase.Paused)
            Text(phaseText(state.phase), Modifier.weight(1f).padding(horizontal = 10.dp), tone.text, style = type.title)
            BigKey(stringResource(Res.string.stop), Modifier.widthIn(min = 92.dp), Weight.Stop, Icons.Stop, small = true, onClick = onStop)
        },
        panel = if (!waiting) null else ({
            BoxWithConstraints(Modifier.widthIn(max = 664.dp).fillMaxWidth().padding(12.dp)) {
                val roomy = maxHeight > 540.dp * LocalDensity.current.fontScale && state.said.length <= 70
                // The question lies at the bottom, where the thumb is. What led to it stays readable above.
                Column(Modifier.fillMaxSize(), Arrangement.Bottom) {
                    if (roomy) {
                        Text(state.said, Modifier.padding(start = 8.dp, end = 8.dp, top = 12.dp), tone.text, style = type.sentence)
                        Spacer(Modifier.weight(1f).heightIn(min = 20.dp))
                    }
                    val low = this@BoxWithConstraints.maxHeight < 270.dp * LocalDensity.current.fontScale
                    val whole = key(state.taskId, question, choice, hand) { rememberScrollState() }
                    Panel(Modifier.semantics { isTraversalGroup = true }, if (this@BoxWithConstraints.maxHeight < 360.dp) 12.dp else 20.dp) {
                        CompositionLocalProvider(LocalWholeScroll provides whole.takeIf { low }) {
                            Box {
                                Box(if (low) Modifier.verticalScroll(whole) else Modifier) {
                                    key(state.taskId, question, choice, hand) {
                                        when {
                                            question != null -> Approval(question, onReply)
                                            choice != null -> OpenAnswer(choice, onReply)
                                            hand != null -> HandOver(hand, onReply)
                                        }
                                    }
                                }
                                if (low && whole.canScrollForward) Icon(
                                    Icons.Down, null, Modifier.align(Alignment.BottomCenter).size(32.dp).background(palette.field, CircleShape).padding(6.dp), tone.text,
                                )
                            }
                        }
                    }
                }
            }
        }),
    ) {
        Text(state.said, Modifier.padding(top = 12.dp).semantics { heading() }, tone.text, style = type.sentence)
        Spacer(Modifier.height(32.dp))
        val text = if (state.phase == Phase.Paused || state.now.isBlank()) phaseText(state.phase) else state.now
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, tone.text, style = type.line)
        if (state.replaying) Note(stringResource(Res.string.now_replaying))
        Elapsed(state, beganAtMs, nowMs)
        val done = state.steps.filter { it.worked && it.sure && it.did.isNotBlank() }
        if (done.isNotEmpty()) {
            Note(stringResource(Res.string.completed, stepsText(done.size)), Modifier.padding(top = 28.dp, bottom = 12.dp))
            for (step in done.takeLast(3)) Row(Modifier.padding(bottom = 12.dp)) {
                LineStart(type.body) { Icon(Icons.Check, null, Modifier.size(20.dp), palette.success) }
                Text(step.did, Modifier.padding(start = 12.dp), tone.text, style = type.body)
            }
        }
        if (state.steps.isNotEmpty()) Group {
            Fold(stringResource(Res.string.trace), open, { open = it }) { Steps(state.steps) }
        }
    }
}

/** Consequential keys wait out the previous tap and any repeats. */
@Composable
private fun sleepAtFirst(about: Any?): (work: () -> Unit) -> Unit {
    var awake by remember(about) { mutableStateOf(false) }
    var early by remember(about) { mutableIntStateOf(0) }
    LaunchedEffect(about, early) { delay(600); awake = true }
    return { work -> if (awake) work() else early++ }
}

@Composable
private fun Elapsed(state: AgentState, beganAtMs: Long?, nowMs: () -> Long) {
    if (beganAtMs != null) {
        var seconds by remember(beganAtMs, state.phase) { mutableIntStateOf(((nowMs() - beganAtMs) / 1000).toInt()) }
        LaunchedEffect(beganAtMs, state.phase) { while (true) { delay(1000); seconds = ((nowMs() - beganAtMs) / 1000).toInt() } }
        val money = state.usage.microDollars?.takeIf { state.usage.calls > 0 }?.let { costText(it, true) }
        Note(listOfNotNull(secondsText(seconds), money).joinToString(" · "), Modifier.padding(top = 6.dp))
    }
}

/** Only the verified question supplies the action and facts. No model-generated summary goes in this card. */
@Composable
private fun Approval(question: Question, onReply: (Reply) -> Unit) {
    var answered by remember { mutableStateOf(false) }
    val tap = sleepAtFirst(question)
    val whole = LocalWholeScroll.current
    val scroll = whole ?: rememberScrollState()
    val scope = rememberCoroutineScope()
    val more = scroll.canScrollForward
    val serious = question.risk >= Risk.Serious
    fun answer(yes: Boolean) {
        if (answered || yes && scroll.canScrollForward) return
        answered = true
        onReply(Reply.Approve(question.id, yes))
    }
    Column(Modifier.fillMaxWidth()) {
        Column(if (whole == null) Modifier.weight(1f, fill = false).verticalScroll(scroll) else Modifier) {
            Text(stringResource(Res.string.ask_title, question.action), Modifier.semantics { heading(); liveRegion = LiveRegionMode.Assertive },
                tone.text, style = type.line)
            Fact(stringResource(Res.string.ask_to), question.recipient)
            Fact(stringResource(Res.string.ask_what), question.content)
            Fact(stringResource(Res.string.ask_app), question.app)
            Row(Modifier.padding(top = 20.dp).semantics(mergeDescendants = true) {}) {
                if (serious) Icon(Icons.Warning, null, Modifier.padding(end = 8.dp).size(20.dp), palette.attention)
                Text(stringResource(if (serious) Res.string.ask_serious else Res.string.ask_silence),
                    color = if (serious) palette.attention else tone.soft, style = type.small)
            }
        }
        if (more && whole == null) TextKey(stringResource(Res.string.more_below), icon = Icons.Down) {
            scope.launch { scroll.animateScrollBy(scroll.viewportSize * .8f) }
        } else Spacer(Modifier.height(20.dp))
        TwoKeys(
            { BigKey(stringResource(Res.string.ask_no), it, Weight.Plain, enabled = !answered) { answer(false) } },
            { BigKey(question.action, it, if (serious) Weight.Danger else Weight.Main,
                enabled = !answered && !more, maxLines = 2) { tap { answer(true) } } },
        )
    }
}

@Composable
private fun Fact(name: String, value: String) {
    if (value.isBlank()) return
    Column(Modifier.padding(top = 16.dp).semantics(mergeDescendants = true) {}) {
        Note(name)
        Text(value, Modifier.padding(top = 2.dp), tone.text, style = type.fact)
    }
}

/** Passes on one reply and sleeps again: a second one would answer whatever is asked next. */
@Composable
private fun oneReply(about: Any, onReply: (Reply) -> Unit): (Reply) -> Unit {
    var sent by remember(about) { mutableStateOf(false) }
    val tap = sleepAtFirst(about)
    return { reply -> tap { if (!sent) { sent = true; onReply(reply) } } }
}

@Composable
private fun OpenAnswer(question: OpenQuestion, onReply: (Reply) -> Unit) {
    var own by remember(question) { mutableStateOf("") }
    val reply = oneReply(question, onReply)
    fun say(text: String) { if (text.isNotBlank()) reply(Reply.Say(text.trim())) }
    ActionColumn(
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
private fun HandOver(reason: String, onReply: (Reply) -> Unit) {
    val reply = oneReply(reason, onReply)
    ActionColumn(
        text = {
            Text(stringResource(Res.string.now_handed), Modifier.semantics { heading() }, tone.text, style = type.line)
            Spacer(Modifier.height(8.dp))
            Text(reason, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, tone.text, style = type.body)
        },
    ) {
        TwoKeys(
            { BigKey(stringResource(Res.string.hand_quit), it, Weight.Plain) { reply(Reply.HandedBack(false)) } },
            { BigKey(stringResource(Res.string.hand_done), it) { reply(Reply.HandedBack(true)) } },
        )
    }
}

/** The full trace includes failed and uncertain attempts. */
@Composable
internal fun Steps(steps: List<LogLine>) {
    steps.forEachIndexed { i, line ->
        val thread = tone.line
        val dot = tone.soft
        val first = type.body.lineHeight
        val last = i == steps.lastIndex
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

@Composable
fun FinishedScreen(state: AgentState, past: PastTask?, onSave: () -> Unit, onAgain: () -> Unit, onClose: () -> Unit) {
    val ending = state.ending ?: return
    var open by rememberSaveable(state.taskId) { mutableStateOf(false) }
    val tap = sleepAtFirst(state.taskId)
    val outcome = ending.outcome
    val done = outcome == Outcome.Done
    val external = state.steps.any { it.risk >= Risk.ReachOut }
    val repeat = done || !external && outcome != Outcome.Partly && outcome != Outcome.Unsure
    Page(
        light = 1f,
        actions = { IconKey(Icons.Close, stringResource(Res.string.close)) { tap(onClose) } },
        bottom = if (!repeat) null else ({
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (state.canSave && done) {
                    Text(stringResource(Res.string.finished_save_why), Modifier.padding(bottom = 12.dp), tone.soft, style = type.small, textAlign = TextAlign.Center)
                    BigKey(stringResource(Res.string.finished_save), Modifier.fillMaxWidth()) { tap(onSave) }
                }
                GlassKey(stringResource(Res.string.again), Modifier.padding(top = 10.dp)) { tap(onAgain) }
            }
        }),
    ) {
        val centre = done && ending.text.length <= 40
        Column(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalAlignment = if (centre) Alignment.CenterHorizontally else Alignment.Start) {
            if (done) Completion() else Row(verticalAlignment = Alignment.CenterVertically) {
                EndMark(outcome)
                Text(outcomeText(outcome), Modifier.padding(start = 12.dp), tone.text, style = type.title)
            }
            Text(ending.text, Modifier.padding(top = 16.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite }, tone.text,
                style = if (ending.text.length > 80) type.line else type.result, textAlign = if (centre) TextAlign.Center else TextAlign.Start)
            Note(factsText(state.steps.size, past?.seconds, state.usage.microDollars, state.usage.calls > 0), Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(32.dp))
        Group {
            Note(stringResource(Res.string.finished_you_said), Modifier.padding(top = 16.dp))
            Text(state.said, Modifier.padding(top = 4.dp, bottom = 16.dp), tone.text, style = type.body)
            if (state.steps.isNotEmpty()) {
                Rule()
                Fold(stringResource(Res.string.finished_steps), open, { open = it }, stepsText(state.steps.size)) { Steps(state.steps) }
            }
        }
    }
}

@Composable
private fun Completion() {
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(Unit) { pulse.animateTo(1f, tween(350)) }
    val blue = palette.primary
    Box(Modifier.size(56.dp), Alignment.Center) {
        Canvas(Modifier.size(56.dp)) {
            drawCircle(Color(0xFF40D9FF).copy(alpha = .6f - .3f * pulse.value), (21 + pulse.value * 6).dp.toPx(), style = Stroke(2.dp.toPx()))
            drawCircle(blue, 21.dp.toPx())
        }
        Icon(Icons.Check, null, Modifier.size(32.dp), palette.onPrimary)
    }
}

/** Shape, not only colour: full when done, half when half done, a ring when open, a square when stopped. */
@Composable
private fun EndMark(outcome: Outcome) {
    val mark = palette.primary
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
