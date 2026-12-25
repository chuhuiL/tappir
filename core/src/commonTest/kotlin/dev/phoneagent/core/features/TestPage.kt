package dev.phoneagent.core.features

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Brain
import dev.phoneagent.core.contract.BrainInfo
import dev.phoneagent.core.contract.CheckInput
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.OneShot
import dev.phoneagent.core.contract.OneShotAnswer
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.StepInput
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/** Every test chooses its own now, in Shanghai time. */
internal class ClockAt(private val now: String, private val zone: TimeZone = TimeZone.of("Asia/Shanghai")) : Clock {
    override fun nowMs() = LocalDateTime.parse(now).toInstant(zone).toEpochMilliseconds()
    override fun zone() = zone
}

/** A Friday evening. The last days of a year are the hard ones. */
internal const val FRIDAY = "2026-12-25T20:00"

internal fun text(s: String, role: Role = Role.Text, selected: Boolean = false) = { i: Int ->
    Element(0, i, role, s, selected = selected, box = Box(0.05, i * 0.05, 0.95, i * 0.05 + 0.04))
}

internal fun field(label: String = "", hint: String = "", content: String = "", viewId: String = "", secret: Boolean = false, left: Double = 0.4) = { i: Int ->
    Element(i + 1, i, Role.Input, label, hint, content, secret = secret, viewId = viewId, canTap = true, canType = true, box = Box(left, i * 0.05, 0.95, i * 0.05 + 0.04))
}

internal fun screenOf(vararg elements: (Int) -> Element, title: String = "页面") =
    Screen(RawScreen(1, 0, "test.app", "测试"), title, elements.mapIndexed { i, make -> make(i) }, fingerprint = "f")

internal fun page(vararg lines: String) = screenOf(*lines.map { text(it) }.toTypedArray())

/** Answers with [answer] and remembers what it was shown. */
internal class ScriptedBrain(private val answer: (String) -> String) : Brain {
    constructor(answer: String) : this({ answer })

    val shots = mutableListOf<OneShot>()
    override val info = BrainInfo("b", "test", strong = true, seesPictures = true, onDevice = false)
    override suspend fun step(input: StepInput) = error("not used")
    override suspend fun check(input: CheckInput) = error("not used")
    override suspend fun ask(shot: OneShot): OneShotAnswer {
        shots += shot
        return OneShotAnswer(answer(shot.instruction))
    }
}

/** One item of a model answer, from "key" to "value" pairs. */
internal fun item(kind: String, vararg values: Pair<String, String>) =
    (listOf("kind" to kind) + values).joinToString(",", "{", "}") { (k, v) -> "\"$k\":\"${v.replace("\"", "\\\"")}\"" }

internal fun items(vararg items: String) = """{"items":[${items.joinToString(",")}]}"""
