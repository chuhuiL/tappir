package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.TaskRecord
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Seen on the emulator: the agent opened the Bluetooth page, changed nothing, and said that Bluetooth was off. */
class FinishCheckTest {
    private val check = FinishCheck(Words(Lang.Zh))
    private fun task(said: String, vararg risks: Risk) = TaskRecord("t", said, Lang.Zh, 0, log = risks.mapIndexed { i, r -> LogLine(i + 1, Move.Tap(1), "点", "变了", "com.android.settings", risk = r) })

    @Test
    fun walkingToTheRightPageIsNotDoingIt() {
        for (said in listOf("把蓝牙关了", "屏幕调亮一点", "别让屏幕自动转来转去", "turn off bluetooth", "媒体音量调到最大")) {
            assertTrue(check.worthALook(task(said, Risk.Look, Risk.Look)), said)
            assertFalse(check.believable(task(said, Risk.Look, Risk.Look)), said)
            assertFalse(check.worthALook(task(said, Risk.Look, Risk.Edit)), "$said, and something was changed")
        }
    }

    @Test
    fun aQuestionNeedsNoChange() {
        for (said in listOf("王强的电话是多少？", "蓝牙开着吗", "快递的取件码是多少？")) assertFalse(check.worthALook(task(said, Risk.Look, Risk.Look)), said)
    }
}
