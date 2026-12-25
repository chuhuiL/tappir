package dev.phoneagent.app.control

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val screen = Area(0, 0, 1000, 2000)

private fun node(
    ref: Int, area: Area, parent: Int = 0, order: Int = 0, text: String = "", tappable: Boolean = false, checked: Boolean? = null,
    window: Int = 1, goes: Set<Direction> = emptySet(), scrollable: Boolean = goes.isNotEmpty(), visible: Boolean = true, editable: Boolean = false,
) = Seen(
    RawNode(
        ref, if (ref == 0) -1 else parent, window, NodeKind.Item, text, box = area.box(screen),
        tappable = tappable, checked = checked, scrollable = scrollable, visible = visible, editable = editable,
    ),
    area, "Row", order, goes,
)

private fun root() = node(0, screen)

class TreeTest {
    private val row = Area(0, 400, 1000, 500)
    private val never: (Seen) -> Boolean = { false }

    @Test fun `a row that kept its place is found`() {
        val now = node(1, row, text = "蓝牙", tappable = true)
        assertEquals(now, Tree(listOf(root(), now)).again(node(1, row, text = "蓝牙", tappable = true), sameView = never))
    }

    @Test fun `a list that scrolled one row on is a miss, even when the view is the same`() {
        val now = node(1, Area(0, 300, 1000, 400), text = "蓝牙")
        assertNull(Tree(listOf(root(), now)).again(node(1, row, text = "蓝牙")) { true })
    }

    @Test fun `a reused view with other words is a miss`() {
        assertNull(Tree(listOf(root(), node(1, row, text = "删除全部"))).again(node(1, row, text = "蓝牙")) { true })
    }

    @Test fun `a switch that somebody else has turned is a miss`() {
        assertNull(Tree(listOf(root(), node(1, row, text = "蓝牙", checked = true))).again(node(1, row, text = "蓝牙", checked = false)) { true })
    }

    @Test fun `a running clock is still the same clock, another time or price is not`() {
        fun again(before: String, now: String) = Tree(listOf(root(), node(1, row, text = now))).again(node(1, row, text = before), seconds = 8) { true }
        assertNotNull(again("还剩 04:59", "还剩 04:51"))
        assertNotNull(again("1:00:02", "0:59:58"))
        assertNotNull(again("14:59", "15:00"))
        assertNull(again("08:30", "09:00"), "the row above was deleted, this is the next alarm")
        assertNull(again("支付 ¥10", "支付 ¥1000"))
    }

    @Test fun `list and picture belong together when only numbers have changed`() {
        fun page(text: String, area: Area = row, checked: Boolean = false, visible: Boolean = true) =
            Tree(listOf(root(), node(1, area, text = text, checked = checked, visible = visible)))
        assertTrue(page("9 分钟 57 秒").sameAs(page("9 分钟 56 秒")))
        assertFalse(page("9 分钟").sameAs(page("到点了")))
        assertFalse(page("9 分钟").sameAs(page("9 分钟", Area(0, 420, 1000, 520))))
        assertFalse(page("9 分钟").sameAs(page("9 分钟", checked = true)))
        assertFalse(page("9 分钟").sameAs(page("9 分钟", visible = false)), "the keyboard has come up in between")
    }

    @Test fun `the same button in a row that now belongs to something else is not the same button`() {
        fun list(vararg names: String, on: Boolean = false): Tree {
            val nodes = mutableListOf(root(), node(1, screen, goes = setOf(Direction.Down)))
            names.forEachIndexed { i, name ->
                val line = Area(0, 400 + i * 100, 1000, 500 + i * 100)
                val row = nodes.size
                nodes += node(row, line, parent = 1, tappable = true)
                nodes += node(row + 1, line.copy(right = 700), parent = row, text = name, checked = on)
                nodes += node(row + 2, line.copy(left = 800), parent = row, text = "删除", tappable = true)
            }
            return Tree(nodes)
        }
        val before = list("08:30", "09:00")
        val after = list("09:00", "10:00")
        for (ref in 2..4) {
            assertTrue(before.sameRow(before.nodes[ref], before, before.nodes[ref], 5))
            assertFalse(after.sameRow(before.nodes[ref], before, after.nodes[ref], 5), "node $ref")
        }
        assertFalse(list("08:30", on = true).sameRow(before.nodes[2], before, list("08:30", on = true).nodes[2]), "its switch was turned")
        assertTrue(after.sameRow(before.nodes[1], before, after.nodes[1]), "the list may be scrolled whatever it shows")
    }

    @Test fun `typing into a form does not make its save button another button`() {
        fun form(typed: String) = Tree(
            listOf(
                root(), node(1, screen, goes = setOf(Direction.Down)), node(2, Area(0, 0, 1000, 1800), parent = 1),
                node(3, Area(0, 100, 1000, 200), parent = 2, text = typed, tappable = true, editable = true),
                node(4, Area(0, 300, 1000, 400), parent = 2, text = "保存", tappable = true),
            ),
        )
        assertTrue(form("赵敏").sameRow(form("").nodes[4], form(""), form("赵敏").nodes[4]))
    }

    @Test fun `two that fit are no answer`() {
        val before = node(1, row, text = "+")
        val a = node(1, Area(0, 400, 1000, 500), text = "+")
        val b = node(2, Area(0, 420, 1000, 520), text = "+")
        assertNull(Tree(listOf(root(), a, b)).again(before, sameView = never))
        assertEquals(b, Tree(listOf(root(), a, b)).again(before) { it === b })
    }

    @Test fun `a half covered button is touched where it can be seen`() {
        val button = node(1, Area(0, 1000, 1000, 1200), tappable = true)
        val tree = Tree(listOf(root(), button))
        assertEquals(500 to 1100, tree.freePoint(button, screen, emptyList()))
        assertEquals(500 to 1050, tree.freePoint(button, screen, listOf(Area(0, 1080, 1000, 2000))))
        assertNull(tree.freePoint(button, screen, listOf(Area(0, 900, 1000, 2000))))
    }

    @Test fun `a node outside the display has no point`() {
        val away = node(1, Area(1000, 0, 2000, 500))
        assertNull(Tree(listOf(root(), away)).freePoint(away, screen, emptyList()))
    }

    @Test fun `what is drawn later in the same window covers what is behind it`() {
        val behind = node(1, row, order = 1, tappable = true)
        val veil = node(2, screen, order = 2, tappable = true)
        val sheet = node(3, Area(0, 1000, 1000, 2000), order = 3)
        val ok = node(4, Area(0, 1500, 1000, 1600), parent = 3, order = 1, tappable = true)
        val tree = Tree(listOf(root(), behind, veil, sheet, ok))
        assertNull(tree.freePoint(behind, screen, emptyList()))
        assertNotNull(tree.freePoint(ok, screen, emptyList()))
    }

    @Test fun `a button inside a row does not cover the row, and an unknown order covers nothing`() {
        val line = node(1, row, order = 1, tappable = true)
        val inner = node(2, Area(400, 400, 600, 500), parent = 1, order = 1, tappable = true)
        assertEquals(500 to 450, Tree(listOf(root(), line, inner)).freePoint(line, screen, emptyList()))
        val web = node(1, row, tappable = true)
        val other = node(2, screen, tappable = true)
        assertNotNull(Tree(listOf(root(), web, other)).freePoint(web, screen, emptyList()))
    }

    @Test fun `down moves the big list and not the row of cards in it`() {
        val list = node(1, screen, goes = setOf(Direction.Down))
        val cards = node(2, Area(0, 300, 1000, 700), parent = 1, goes = setOf(Direction.Right))
        val card = node(3, Area(0, 300, 300, 700), parent = 2)
        val tree = Tree(listOf(root(), list, cards, card))
        assertEquals(list, tree.list(Direction.Down, null))
        assertEquals(list, tree.list(Direction.Down, card))
        assertEquals(cards, tree.list(Direction.Right, null))
        assertEquals(cards, tree.list(Direction.Left, card))
    }

    @Test fun `a list at its end is still the list`() {
        val list = node(1, screen, goes = setOf(Direction.Up))
        assertEquals(list, Tree(listOf(root(), list)).list(Direction.Down, null))
        assertNull(Tree(listOf(root())).list(Direction.Down, null))
    }

    @Test fun `swipes keep away from the edges that mean back and home`() {
        val inner = Area(80, 150, 920, 1900)
        assertEquals(Stroke(80, 1000, 580, 1000), Stroke(0, 1000, 500, 1000).offEdges(screen, inner))
        assertEquals(Stroke(500, 1899, 500, 1099), Stroke(500, 1990, 500, 1190).offEdges(screen, inner))
        assertEquals(Stroke(500, 1000, 500, 400), Stroke(500, 1000, 500, 400).offEdges(screen, inner))
    }

    @Test fun `a dialog lies inside the border that its shadow needs`() {
        val dialog = Area(28, 980, 1052, 1493)
        assertEquals(Area(84, 84, 1108, 597), dialog.inPicture(1192, 681, isKeyboard = false))
        assertEquals(Area(0, 0, 1080, 2400), Area(0, 0, 1080, 2400).inPicture(1080, 2400, isKeyboard = false))
        val keyboard = Area(0, 1500, 1080, 2400)
        assertEquals(Area(0, 1000, 1080, 1900), keyboard.inPicture(1080, 1900, isKeyboard = true))
        assertNull(keyboard.inPicture(1080, 1900, isKeyboard = false), "no telling where it is")
        assertNull(keyboard.inPicture(1000, 900, isKeyboard = true))
    }

    @Test fun `boxes are fractions of the display`() {
        assertEquals(Box(0.0, 0.2, 1.0, 0.25), row.box(screen))
    }
}
