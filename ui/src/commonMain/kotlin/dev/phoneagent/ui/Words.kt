package dev.phoneagent.ui

import androidx.compose.runtime.Composable
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Phase
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.SetupStepId
import dev.phoneagent.core.contract.Trigger
import dev.phoneagent.ui.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** "$0.50", "$3", "$0.012". Prices are in US dollars because the providers bill in them; we don't guess a rate. */
fun dollars(micro: Long): String {
    val thousandths = (micro + 500) / 1000
    val whole = thousandths / 1000
    val rest = (thousandths % 1000).toString().padStart(3, '0')
    return when {
        rest == "000" -> "$$whole"
        rest.endsWith("0") -> "$$whole.${rest.dropLast(1)}"
        else -> "$$whole.$rest"
    }
}

/** Null when no model ran: then there is nothing to say about money. */
@Composable
fun costText(micro: Long?, usedModel: Boolean): String = when {
    !usedModel -> stringResource(Res.string.cost_free)
    micro == null -> stringResource(Res.string.cost_unknown)
    micro < 1000 -> stringResource(Res.string.cost_tiny)
    else -> dollars(micro)
}

@Composable
fun secondsText(seconds: Int): String =
    if (seconds < 60) stringResource(Res.string.seconds, seconds) else stringResource(Res.string.minutes, seconds / 60, seconds % 60)

@Composable
fun stepsText(count: Int): String = pluralStringResource(Res.plurals.count_steps, count, count)

/** "6 步 · 48 秒 · $0.012" */
@Composable
fun factsText(steps: Int, seconds: Int?, micro: Long?, usedModel: Boolean): String =
    listOfNotNull(stepsText(steps).takeIf { steps > 0 }, seconds?.let { secondsText(it) }, costText(micro, usedModel)).joinToString(" · ")

@Composable
fun outcomeText(outcome: Outcome): String = stringResource(
    when (outcome) {
        Outcome.Done -> Res.string.ended_done
        Outcome.Unsure -> Res.string.ended_unsure
        Outcome.Partly -> Res.string.ended_partly
        Outcome.NotDone -> Res.string.ended_not
        Outcome.Stopped -> Res.string.ended_stopped
    },
)

@Composable
fun phaseText(phase: Phase): String = stringResource(
    when (phase) {
        Phase.Idle, Phase.Thinking -> Res.string.now_looking
        Phase.Acting, Phase.Finished -> Res.string.now_working
        Phase.Checking -> Res.string.now_checking
        Phase.Asking -> Res.string.now_asking
        Phase.HandedOver -> Res.string.now_handed
        Phase.Paused -> Res.string.now_paused
    },
)

@Composable
fun riskText(risk: Risk): String = stringResource(
    when (risk) {
        Risk.Look -> Res.string.risk_look
        Risk.Edit -> Res.string.risk_edit
        Risk.ReachOut -> Res.string.risk_reach_out
        Risk.Serious -> Res.string.risk_serious
        Risk.OwnerOnly -> Res.string.risk_owner_only
        Risk.Never -> Res.string.risk_never
    },
)

@Composable
fun setupName(id: SetupStepId): String = stringResource(
    when (id) {
        SetupStepId.Control -> Res.string.setup_control
        SetupStepId.Notifications -> Res.string.setup_notifications
        SetupStepId.Background -> Res.string.setup_background
        SetupStepId.Brain -> Res.string.setup_brain
        SetupStepId.Pairing -> Res.string.setup_pairing
    },
)

/** Whether the last run needed a model, as far as the saved route knows. */
@Composable
fun lastRunText(route: Route?): String = stringResource(
    when {
        route == null || route.steps.isEmpty() -> Res.string.last_no_route
        route.misses > 0 -> Res.string.last_helped
        route.lastGoodMs > 0 -> Res.string.last_plain
        else -> Res.string.last_never
    },
)

/** One saved step as a person would say it. */
@Composable
fun stepText(step: RouteStep): String {
    val move = step.move
    val target = move.target.ifEmpty { step.selector?.text.orEmpty() }
    return when (move) {
        is Move.Tap -> if (target.isEmpty()) stringResource(Res.string.move_tap_spot) else stringResource(Res.string.move_tap, target)
        is Move.Hold -> if (target.isEmpty()) stringResource(Res.string.move_tap_spot) else stringResource(Res.string.move_hold, target)
        is Move.Type -> if (target.isEmpty()) stringResource(Res.string.move_type, move.text) else stringResource(Res.string.move_type_into, move.text, target)
        is Move.Scroll -> stringResource(
            when (move.direction) {
                Direction.Down -> Res.string.move_down
                Direction.Up -> Res.string.move_up
                Direction.Left -> Res.string.move_left
                Direction.Right -> Res.string.move_right
            },
        )
        is Move.Drag -> if (target.isEmpty()) stringResource(Res.string.move_drag_spot) else stringResource(Res.string.move_drag, target)
        is Move.OpenApp -> stringResource(Res.string.move_open_app, move.name)
        is Move.OpenPage -> move.values.values.filter { it.isNotBlank() }.let {
            if (it.isEmpty()) stringResource(Res.string.move_open_page, move.name)
            else stringResource(Res.string.move_open_page_with, move.name, it.joinToString(stringResource(Res.string.days_join)))
        }
        Move.Back -> stringResource(Res.string.move_back)
        Move.Home -> stringResource(Res.string.move_home)
        Move.Enter -> stringResource(Res.string.move_enter)
        is Move.Wait -> stringResource(Res.string.move_wait)
        Move.ReadList -> stringResource(Res.string.move_read)
        is Move.Ask -> stringResource(Res.string.move_ask, move.question)
        is Move.HandOver -> stringResource(Res.string.move_hand, move.reason)
        is Move.Done, is Move.GiveUp -> stringResource(Res.string.move_end)
    }
}

/** What went wrong and what to do about it. */
@Composable
fun failureText(failure: BrainFailure, setup: BrainSetup): String = when (failure.kind) {
    BrainFailure.Kind.Key -> stringResource(Res.string.fail_key)
    BrainFailure.Kind.Credit -> stringResource(Res.string.fail_credit)
    BrainFailure.Kind.ModelName -> stringResource(Res.string.fail_model, setup.model)
    BrainFailure.Kind.NoPictures -> stringResource(Res.string.fail_pictures)
    BrainFailure.Kind.Network -> stringResource(Res.string.fail_network, host(setup.baseUrl) ?: setup.baseUrl)
    BrainFailure.Kind.Busy -> stringResource(Res.string.fail_busy)
    BrainFailure.Kind.BadAnswer -> stringResource(Res.string.fail_answer)
    BrainFailure.Kind.Refused -> stringResource(Res.string.fail_refused)
    BrainFailure.Kind.TooLong -> stringResource(Res.string.fail_long)
    BrainFailure.Kind.Other -> stringResource(Res.string.fail_other)
}

/** "api.example.com" out of an address; null when the model runs on this phone. */
fun host(baseUrl: String): String? {
    // Cut the path off first: an @ behind the slash belongs to the path, one before it to a user name.
    val host = baseUrl.substringAfter("://").takeWhile { it !in "/?#\\" }.substringAfterLast("@").let {
        if (it.startsWith("[")) it.substringBefore("]") + "]" else it.substringBefore(":")
    }
    val here = host.isBlank() || host == "localhost" || host == "[::1]" || (host.startsWith("127.") && host.all { it.isDigit() || it == '.' })
    return host.takeUnless { here }
}

/** The first [length] characters, without half an emoji at the end. */
internal fun String.cut(length: Int): String = take(length).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }

fun clockText(hour: Int, minute: Int) = "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

@Composable
fun dayName(day: Int): String = stringResource(
    listOf(Res.string.day_1, Res.string.day_2, Res.string.day_3, Res.string.day_4, Res.string.day_5, Res.string.day_6, Res.string.day_7)[day - 1],
)

/** Fits into "每{…}" and "every {…}": "天", "个工作日", "周一、三". */
@Composable
fun daysText(days: Set<Int>): String = when {
    days.isEmpty() || days.size == 7 -> stringResource(Res.string.days_all)
    days == setOf(1, 2, 3, 4, 5) -> stringResource(Res.string.days_work)
    else -> stringResource(Res.string.days_prefix) + days.sorted().map { dayName(it) }.joinToString(stringResource(Res.string.days_join))
}

@Composable
fun scheduleText(at: Trigger.AtTime): String =
    fill(stringResource(Res.string.start_sentence), mapOf("days" to daysText(at.days), "time" to clockText(at.hour, at.minute)))
