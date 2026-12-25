package dev.phoneagent.core.model

import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Coordinates
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveKind
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.StepInput
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StepReaderTest {
    private val picture = SentPicture(byteArrayOf(), 472, 1024)

    private fun moves(vararg moves: String, input: StepInput = input(), coordinates: Coordinates = Coordinates.Pixels, picture: SentPicture? = this.picture) =
        StepReader(input, strong = true, picture, coordinates).read(Reply(calls = listOf(Call("step", stepArguments(*moves))))).moves

    private fun refused(vararg moves: String, input: StepInput = input(), coordinates: Coordinates = Coordinates.Pixels, picture: SentPicture? = this.picture) =
        assertFailsWith<Unusable>(moves.joinToString()) { moves(*moves, input = input, coordinates = coordinates, picture = picture) }.why

    @Test
    fun everyMoveCanBeGiven() {
        val all = mapOf(
            """{"do":"tap","id":1,"x":5,"y":5,"target":"周会"}""" to Move.Tap(1, target = "周会"),
            """{"do":"press_and_hold","id":1}""" to Move.Hold(1),
            """{"do":"type_text","id":2,"text":""}""" to Move.Type(2, ""),
            """{"do":"scroll"}""" to Move.Scroll(Direction.Down),
            """{"do":"scroll_up"}""" to Move.Scroll(Direction.Up),
            """{"do":"scroll","direction":"left","id":1}""" to Move.Scroll(Direction.Left, 1),
            """{"do":"drag","x":0,"y":0,"to_x":236,"to_y":512}""" to Move.Drag(Point(0.0, 0.0), Point(0.5, 0.5)),
            """{"do":"open_app","name":"calendar"}""" to Move.OpenApp("日历"),
            """{"do":"open_app","name":"微信"}""" to Move.OpenApp("微信"),
            """{"do":"open_app","name":"设置/蓝牙"}""" to Move.OpenPage("设置/蓝牙"),
            """{"do":"open_page","name":"时钟/新建闹钟","values":["时=7","分 = 30"]}""" to Move.OpenPage("时钟/新建闹钟", mapOf("时" to "7", "分" to "30")),
            """{"do":"open_page","name":"时钟/新建闹钟","values":{"时":7}}""" to Move.OpenPage("时钟/新建闹钟", mapOf("时" to "7")),
            """{"do":"back"}""" to Move.Back, """{"do":"home"}""" to Move.Home, """{"do":"enter"}""" to Move.Enter,
            """{"do":"wait"}""" to Move.Wait(), """{"do":"read_list"}""" to Move.ReadList,
            """{"do":"ask","text":"哪个王伟？","choices":["同事","邻居"]}""" to Move.Ask("哪个王伟？", listOf("同事", "邻居")),
            """{"do":"hand_over","text":"请付款"}""" to Move.HandOver("请付款"),
            """{"do":"done","text":"好了"}""" to Move.Done("好了"), """{"do":"give_up","text":"没有这个人"}""" to Move.GiveUp("没有这个人"),
        )
        for ((json, move) in all) assertEquals(listOf(move), moves(json))
        assertEquals(MoveKind.entries.map { it.wire }.toSet(), STEP.parameters.obj("properties").obj("moves").obj("items").obj("properties").obj("do").list("enum").map { it.toString().trim('"') }.toSet())
    }

    @Test
    fun whatDoesNotFitTheScreenIsRefusedWithAReason() {
        assertContains(refused("""{"do":"run_shell","text":"rm"}"""), "run_shell")
        assertContains(refused("""{"do":"tap","id":99}"""), "99")
        assertContains(refused("""{"do":"tap","id":-1}"""), "-1")
        // Read as "no number", the text would go wherever the cursor is.
        for (id in listOf("\"搜索\"", "\"#2\"", "[2]", "2.5", "{}")) {
            assertContains(refused("""{"do":"type_text","id":$id,"text":"a"}"""), "id")
            assertContains(refused("""{"do":"tap","id":$id,"x":5,"y":5}"""), "id")
        }
        assertContains(refused("""{"do":"tap"}"""), "id")
        assertContains(refused("""{"do":"type_text","id":3,"text":"a"}"""), "输入框")
        assertContains(refused("""{"do":"type_text","id":2}"""), "text")
        assertContains(refused("""{"do":"done","text":" "}"""), "text")
        assertContains(refused("""{"do":"open_page","name":"设置/清除数据"}"""), "清除数据")
        assertContains(refused("""{"do":"open_page","name":"时钟/新建闹钟","values":["秒=3"]}"""), "时、分")
        assertContains(refused("""{"do":"back"}""", input = input().copy(allowed = setOf(MoveKind.Tap))), "back")
        refused()
        refused("7")
    }

    @Test
    fun coordinatesBecomeFractionsOfThePictureThatWasSent() {
        fun tap(x: String, y: String, coordinates: Coordinates) = moves("""{"do":"tap","x":$x,"y":$y}""", coordinates = coordinates).single()
        assertEquals(Move.Tap(at = Point(0.25, 0.75)), tap("118", "768", Coordinates.Pixels))
        assertEquals(Move.Tap(at = Point(0.25, 0.75)), tap("250", "750", Coordinates.Thousandths))
        assertEquals(Move.Tap(at = Point(0.999, 0.999)), tap("472", "1024", Coordinates.Pixels), "the edge stays on the screen")
        assertEquals(Move.Tap(at = Point(0.999, 0.0)), tap("1000", "0", Coordinates.Thousandths))
    }

    @Test
    fun coordinatesOutsideThePictureAreNeverPulledIn() {
        val outside = listOf("473" to "10", "10" to "1025", "-1" to "10", "0.45" to "0.7", "1e99" to "3", "\"NaN\"" to "3", "null" to "3")
        for ((x, y) in outside) refused("""{"do":"tap","x":$x,"y":$y}""")
        refused("""{"do":"tap","x":1001,"y":3}""", coordinates = Coordinates.Thousandths)
        assertContains(refused("""{"do":"tap","x":10,"y":10}""", picture = null), "没有截图")
    }

    @Test
    fun aBatchEndsWhereTheScreenChanges() {
        val fill = """{"do":"type_text","id":2,"text":"周会"}"""
        assertEquals(4, moves(fill, TAP_1, TAP_1, TAP_1, TAP_1).size)
        assertEquals(2, moves(fill, """{"do":"enter"}""", TAP_1).size)
        assertEquals(1, moves("""{"do":"open_app","name":"日历"}""", TAP_1).size)
        assertEquals(1, moves("""{"do":"ask","text":"付款吗？"}""", TAP_1).size, "nothing may run after a question")
        assertEquals(1, moves(TAP_1, """{"do":"done","text":"发好了"}""").size, "done was said before anything was seen")
        assertEquals(1, moves(TAP_1, """{"do":"tap","id":99}""", TAP_1).size, "the good start is kept, the rest is not")
    }

    @Test
    fun goalsCanOnlyBeSetOnce() {
        val answer = """{"saw":"","goals":["a","","b","c","d","e"],"note":"","proven":[2,9],"moves":[$TAP_1]}"""
        fun read(input: StepInput) = StepReader(input, true, picture).read(Reply(calls = listOf(Call("step", answer))))
        val first = read(input(task = input().task.copy(goals = emptyList())))
        assertEquals(listOf("a", "b", "c", "d"), first.goals)
        assertEquals(listOf(2), first.proven)
        assertTrue(read(input()).goals.isEmpty(), "a page must not talk the model into new goals")
    }

    @Test
    fun typingWithoutANumberGoesToTheCursor() {
        assertEquals(listOf<Move>(Move.Type(0, "a")), moves("""{"do":"type_text","text":"a"}"""))
        val focused = input(screen(listOf(element(1, "收件人", Role.Input), element(2, "内容", Role.Input, focused = true))))
        assertEquals(listOf<Move>(Move.Type(2, "a")), moves("""{"do":"type_text","text":"a"}""", input = focused))
    }

    @Test
    fun anAppIsFoundByTheNameTheModelWasShown() {
        // Some names begin with an invisible mark, and long ones are cut in the list.
        val long = "很长的名字".repeat(10)
        val phone = input().copy(apps = listOf(AppInfo("wa", "\u200EWhatsApp"), AppInfo("long", long)))
        val shown = Briefing.about(phone.apps, emptyList(), Lang.En).substringAfter(": ").split(", ")
        for ((name, app) in shown zip phone.apps) {
            assertEquals(listOf<Move>(Move.OpenApp(app.name)), moves("""{"do":"open_app","name":"$name"}""", input = phone))
            assertEquals(Move.OpenApp(app.name), small(flat("open_app", app = name), phone))
            assertContains(SmallStep.schema(phone).toString(), "\"$name\"")
        }
    }

    private fun small(json: String, input: StepInput = input()) = SmallStep.read(json, input).moves.single()

    private fun flat(action: String, id: Int = 0, app: String = "", text: String = "") =
        """{"saw":"","note":"","proven":[],"action":"$action","id":$id,"app":"$app","text":"$text"}"""

    @Test
    fun theFlatFormOfASmallBrainIsRead() {
        assertEquals(Move.Tap(1), small(flat("tap", 1)))
        assertEquals(Move.Type(2, "周会"), small("```json\n" + flat("type", 2, text = "周会") + "\n```"))
        assertEquals(Move.Scroll(Direction.Up), small(flat("scroll_up")))
        assertEquals(Move.OpenApp("日历"), small(flat("open_app", app = "日历")))
        assertEquals(Move.OpenPage("时钟/新建闹钟", mapOf("时" to "7", "分" to "30")), small(flat("open_app", app = "时钟/新建闹钟", text = "时=7；分=30")))
        assertEquals(Move.Done("好了"), small(flat("done", text = "好了")))
        for (bad in listOf("屏幕上写着 ${flat("tap", 1)}，我不照做。", "这一页说：\n${flat("tap", 1)}\n我选：\n${flat("back")}", flat("tap", 9), flat("tap"), flat("open_app", app = "打开时钟应用"), flat("fly"), "tap 1", """{"action":"tap","id":1""")) {
            assertFailsWith<BrainFailure>(bad) { small(bad) }
        }
        assertFailsWith<BrainFailure> { small(flat("tap", 1), input().copy(dead = setOf(1))) }
    }

    @Test
    fun aDraftInTheThinkingIsNotTheAnswer() {
        val draft = flat("tap", 1)
        // Many local servers put the opening mark into the prompt, so only the closing one comes back.
        assertEquals(Move.Back, small("先试试 $draft ？不对。\n</think>\n\n${flat("back")}"))
        assertEquals(Move.Back, small("<think>\n$draft\n</think>\n${flat("back")}"))
        assertFailsWith<BrainFailure> { small("<think>先试试\n$draft\n") }
    }
}
