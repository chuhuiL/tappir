package dev.phoneagent.core.real

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Verdict
import dev.phoneagent.core.contract.WindowKind
import dev.phoneagent.core.safety.DefaultPolicy
import dev.phoneagent.core.screen.DefaultScreenReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The reader and the policy on screens of a real Android 16. */
class RealScreensTest {
    private val reader = DefaultScreenReader()
    private val policy = DefaultPolicy(setOf("dev.phoneagent.app"))
    private val task = TaskRecord("t", "删除联系人刘洋", Lang.Zh, 0)

    private fun screen(name: String) = reader.read(Dumps.load(name), Lang.Zh)

    @Test
    fun everyScreenIsReadAndMatchesItself() {
        assertTrue(Dumps.names().size >= 24)
        for (name in Dumps.names()) {
            val s = screen(name)
            assertTrue(reader.matches(s, reader.mark(s)), name)
        }
    }

    @Test
    fun aDialogThatAndroidKeepsForPeopleIsHandedOver() {
        val verdict = policy.judge(Move.Tap(at = Point(0.78, 0.58), target = "删除"), screen("contacts_delete_dialog_kept_by_android"), task, Lang.Zh)
        assertEquals("安卓只让你本人按这个窗口，请你来按：要删除这些联系人吗？", assertIs<Verdict.HandOver>(verdict).reason)
        assertEquals(Verdict.Go, policy.judge(Move.Back, screen("contacts_delete_dialog_kept_by_android"), task, Lang.Zh), "leaving it is allowed")
    }

    @Test
    fun aWholePageThatAndroidKeepsForPeopleIsHandedOver() {
        // The Wi-Fi page of Android 16: no app name, no nodes, only the title.
        val raw = RawScreen(1, 0, "", "", "互联网", windows = listOf(RawWindow(1, WindowKind.App, "", "互联网")))
        val page = reader.read(raw, Lang.Zh)
        assertIs<Verdict.HandOver>(policy.judge(Move.Tap(at = Point(0.5, 0.3), target = "WLAN 开关"), page, task, Lang.Zh))
        assertEquals(Verdict.Go, policy.judge(Move.OpenApp("设置"), page, task, Lang.Zh))
    }

    @Test
    fun aTipWithoutAButtonIsNotHandedOver() {
        // After "larger text": Settings says in a bubble that a tile was added. There is nothing to press in it.
        val box = Box(0.05, 0.06, 0.95, 0.3)
        val raw = RawScreen(1, 0, "com.android.settings", "设置", "弹出式窗口", windows = listOf(RawWindow(7, WindowKind.Dialog, "com.android.settings", "弹出式窗口")),
            nodes = listOf(RawNode(0, window = 7, box = box), RawNode(1, parent = 0, window = 7, kind = NodeKind.Text, text = "字体大小已添加到“快捷设置”中。", box = box)))
        assertEquals(Verdict.Go, policy.judge(Move.Tap(at = Point(0.5, 0.9), target = "提示框外的空白处"), reader.read(raw, Lang.Zh), task, Lang.Zh))
    }

    @Test
    fun aDialogWeCanReadIsNotHandedOver() {
        val s = screen("messages_delete_dialog")
        val delete = s.elements.first { it.role == Role.Button && it.text == "删除" }
        assertIs<Verdict.Ask>(policy.judge(Move.Tap(delete.number), s, task, Lang.Zh))
    }

    @Test
    fun theModelCanRaiseTheClassOfAStrangeButtonButNotLowerIt() {
        val s = screen("settings_display")
        val row = s.elements.first { it.canTap && it.role == Role.Item }
        assertEquals(Verdict.Go, policy.judge(Move.Tap(row.number), s, task, Lang.Zh))
        assertIs<Verdict.Ask>(policy.judge(Move.Tap(row.number, commits = true), s, task, Lang.Zh))
        val delete = screen("messages_delete_dialog").let { d -> d to d.elements.first { it.text == "删除" && it.canTap } }
        assertIs<Verdict.Ask>(policy.judge(Move.Tap(delete.second.number, commits = false), delete.first, task, Lang.Zh))
    }
}
