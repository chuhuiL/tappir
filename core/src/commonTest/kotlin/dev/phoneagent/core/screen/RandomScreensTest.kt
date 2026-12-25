package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.WindowKind
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Trees that no app would draw. Nothing may crash, and what the other parts rely on must hold. */
class RandomScreensTest {
    private val words = listOf("", "", "设置", "保存", "删除", "07:15", "关闭", "李强", "(3)", "a.b.C", "{谁}", " ", "\n", "😀", "9 小时后响铃", "$1\\E[")

    private fun Random.box(): Box {
        val l = nextDouble(-0.2, 1.0); val t = nextDouble(-0.2, 1.1)
        return Box(l, t, l + nextDouble(-0.1, 1.2), t + if (nextInt(5) == 0) nextDouble(0.0, 1.2) else nextDouble(0.0, 0.1))
    }

    private fun Random.screen(): RawScreen {
        val size = listOf(0, 1, 5, 30, 200).random(this)
        val nodes = List(size) { i ->
            RawNode(
                ref = if (nextInt(20) == 0) 1 else i, parent = nextInt(-1, size), window = nextInt(3), kind = NodeKind.entries.random(this),
                text = words.random(this), description = words.random(this), hint = words.random(this), state = words.random(this), viewId = words.random(this),
                box = box(), tappable = nextBoolean(), holdable = nextInt(6) == 0, editable = nextInt(8) == 0, scrollable = nextInt(8) == 0,
                checked = listOf(null, null, true, false).random(this), selected = nextInt(8) == 0, focused = nextInt(8) == 0,
                enabled = nextInt(8) != 0, secret = nextInt(10) == 0, visible = nextInt(8) != 0,
            )
        }.map { if (it.secret) it.copy(text = "geheim") else it }
        val windows = List(nextInt(4)) { RawWindow(it, WindowKind.entries.random(this), "app", words.random(this)) }
        return RawScreen(1, nextLong(0, 1L shl 41), listOf("app", "other").random(this), "应用", words.random(this), windows, nodes)
    }

    @Test
    fun theRulesHoldOnAnyTree() {
        val random = Random(20261225)
        var last = reader.read(random.screen(), Lang.Zh)
        repeat(1500) { round ->
            val s = reader.read(random.screen(), Lang.Zh)
            val usable = s.elements.filter { it.number > 0 }
            assertTrue(s.elements.size <= 80)
            assertEquals((1..usable.size).toList(), usable.map { it.number })
            assertTrue(s.elements.all { it.box.left >= 0 && it.box.top >= 0 && it.box.right <= 1 && it.box.bottom <= 1 && it.box.width > 0 && it.box.height > 0 })
            assertTrue(s.elements.none { "geheim" in it.text || "geheim" in it.content || '\n' in it.text })

            assertTrue(reader.matches(s, reader.mark(s)), "round $round: ${reader.mark(s)}")
            val same = reader.compare(s, s, Move.Tap(1), emptyMap(), Lang.Zh)
            assertTrue(same.nothing || s.blind, "round $round: ${same.line}")
            for (e in usable) {
                val found = reader.find(s, reader.selector(s, e))
                assertTrue(found == null || found.ref == e.ref, "round $round: $e became $found")
            }
            val change = reader.compare(last, s, Move.Tap(1), mapOf("姓名" to "李强"), Lang.En)
            if (last.texts.toSet() != s.texts.toSet()) assertTrue(!change.nothing, "round $round")
            render(s, Lang.En, 5)
            JunkWindows.closeButton(s)
            last = s
        }
    }
}
