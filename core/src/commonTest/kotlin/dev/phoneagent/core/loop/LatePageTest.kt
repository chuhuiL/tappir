package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.fake.FakePage
import dev.phoneagent.core.fake.row
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Recorded on Android 16: the Bluetooth page says 关闭 for a second, then 开启. Nobody touched it. */
@OptIn(ExperimentalCoroutinesApi::class)
class LatePageTest {
    private var on = false
    private val page = FakePage("com.android.settings", "设置", "蓝牙", { listOf(row(0, "启用蓝牙", NodeKind.Toggle, checked = on)) }) { move, _ -> if (move is Move.Tap) on = !on }

    @Test
    fun whatWasSaidAboutAHalfLoadedPageIsTakenBack() = runTest {
        val rig = Rig(this, page)
        val brain = ScriptedBrain(true, { on = true; say(Move.Done("蓝牙本来就是关闭的。"))(it) }, tap("启用蓝牙"), say(Move.Done("蓝牙关了。")))
        val end = rig.run(brain, "把蓝牙关了")!!
        assertEquals(true, brain.inputs[1].screen.elements.first { it.role == Role.Toggle }.on, "the model sees the real state")
        assertEquals("蓝牙关了。", assertIs<Ending.Done>(end.ending).text)
        assertEquals(false, on)
    }

    @Test
    fun givingUpOnAHalfLoadedPageIsTakenBackToo() = runTest {
        val rig = Rig(this, page)
        val brain = ScriptedBrain(true, { on = true; say(Move.GiveUp("这里没有开关。"))(it) }, tap("启用蓝牙"), say(Move.Done("蓝牙关了。")))
        assertIs<Ending.Done>(rig.run(brain, "把蓝牙关了")!!.ending)
    }

    @Test
    fun aPageThatNeverRestsDoesNotKeepATaskOpenForEver() = runTest {
        var n = 0
        val restless = FakePage("a", "a", "a", { n++; listOf(row(0, "条目 ${('a' + n % 26)}", NodeKind.Item)) })
        val brain = ScriptedBrain(true, *Array(8) { say(Move.Done("好了。")) })
        val end = Rig(this, restless).run(brain, "看看这页写了什么")!!
        assertIs<Ending.Done>(end.ending)
        assertEquals(3, brain.inputs.size)
    }
}
