package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Shortcut
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BlanksTest {
    @Test
    fun aValueIsNeverFilledAgain() {
        // Somebody writes braces into a message. They must arrive as they are.
        assertEquals("给{内容}发短信说{谁}{{", Blanks.fill("给{谁}发短信说{内容}", mapOf("谁" to "{内容}", "内容" to "{谁}{{")))
    }

    @Test
    fun bracesSurviveEscaping() {
        for (text in listOf("{谁}", "{{谁}}", "a{b", "}{", "{", "}}}", "{{{谁}")) {
            assertEquals(text, Blanks.fill(Blanks.escape(text), emptyMap()), text)
            assertEquals("${text}王强$text", Blanks.fill(Blanks.escape(text) + "{谁}" + Blanks.escape(text), mapOf("谁" to "王强")), text)
        }
        assertEquals("一个{没关上的括号", Blanks.fill("一个{没关上的括号", emptyMap()))
    }

    @Test
    fun aMissingOrEmptyValueIsNotFilledWithNothing() {
        assertNull(Blanks.fill("给{谁}打电话", emptyMap()))
        assertNull(Blanks.fill("给{谁}打电话", mapOf("谁" to "  ")))
        val blanks = listOf(Blank("谁"), Blank("内容", usual = "我到了"))
        assertEquals(listOf("谁"), Blanks.missing(blanks).map { it.name })
        assertEquals(emptyList(), Blanks.missing(blanks, mapOf("谁" to "妈妈")))
        assertEquals(mapOf("谁" to "妈妈", "内容" to "我到了"), Blanks.values(blanks, mapOf("谁" to " 妈妈 ", "内容" to "")))
    }

    @Test
    fun aSpokenTimeGivesWhatAClockNeeds() {
        fun parts(time: String) = listOf("h", "m", "hh:mm").map { Blanks.fill("{几点:$it}", mapOf("几点" to time)) }
        assertEquals(listOf("7", "30", "07:30"), parts("七点半"))
        assertEquals(listOf("7", "30", "07:30"), parts("早上7:30"))
        assertEquals(listOf("19", "0", "19:00"), parts("晚上七点"))
        assertEquals(listOf("0", "0", "00:00"), parts("晚上十二点"))
        assertEquals(listOf("12", "5", "12:05"), parts("中午十二点零五分"))
        assertEquals(listOf("21", "45", "21:45"), parts("晚上九点三刻"))
        assertEquals(listOf("19", "30", "19:30"), parts("7:30 pm"))
        assertEquals(listOf("0", "0", "00:00"), parts("12am"))
        assertEquals(listOf("8", "0", "08:00"), parts("8"))
        for (wrong in listOf("25:00", "7:75", "明天", "13pm", "七点半或者八点")) assertEquals(listOf(null, null, null), parts(wrong), wrong)
    }

    @Test
    fun halfAnHourIsNotHalfAMinute() {
        fun minutes(s: String) = Blanks.fill("{多久:min}", mapOf("多久" to s))
        assertEquals("5", minutes("五分钟"))
        assertEquals("5", minutes("5"))
        assertEquals("60", minutes("1小时"))
        assertEquals("30", minutes("半小时"))
        assertEquals("90", minutes("一个半小时"))
        assertEquals("90", minutes("1.5 hours"))
        assertEquals("25", minutes("二十五分钟"))
        assertNull(minutes("30秒"))
        assertNull(minutes("半分钟"))
        assertNull(minutes("一会儿"))
        fun seconds(s: String) = Blanks.fill("{多久:sec}", mapOf("多久" to s))
        assertEquals(listOf("300", "300", "1800", "90", "45", "30", null), listOf("5分钟", "5", "半小时", "1.5 minutes", "四十五秒", "半分钟", "半秒").map(::seconds))
    }

    @Test
    fun undoingABlankPutsTheWordsBackEverywhere() {
        val s = Shortcut(
            id = "a", name = "闹钟", sentence = "{几点}叫我", goals = listOf("{几点}的闹钟是开的"),
            blanks = listOf(Blank("几点", usual = "七点半"), Blank("谁", usual = "李娜")),
            routes = listOf(Route(Platform.Android, "clock", steps = listOf(
                RouteStep(PageMark("clock", "{谁}"), Move.OpenPage("时钟/新建闹钟", mapOf("时" to "{几点:h}", "分" to "{几点:mm}"))),
                RouteStep(PageMark("clock"), Move.Tap(), Selector(Role.Item, "{谁}")),
            ))),
        )
        val fixed = Blanks.undo(s, "几点")
        assertEquals("七点半叫我", fixed.sentence)
        assertEquals(listOf("七点半的闹钟是开的"), fixed.goals)
        assertEquals(mapOf("时" to "7", "分" to "30"), (fixed.routes[0].steps[0].move as Move.OpenPage).values)
        assertEquals("{谁}", fixed.routes[0].steps[1].selector!!.text)
        assertEquals(listOf("谁"), fixed.blanks.map { it.name })
        // Text with braces in it stays text.
        assertEquals("说{{哈}}", Blanks.undo(s.copy(sentence = "说{谁}", blanks = listOf(Blank("谁", usual = "{哈}"))), "谁").sentence)
    }

    @Test
    fun aWordCountsOnlyWhenItStandsAlone() {
        assertEquals(listOf(5), places("call Ann", "ann"))
        assertEquals(emptyList(), places("call Annabel", "Ann"))
        assertEquals(emptyList(), places("15分钟", "5"))
        assertEquals(listOf(1), places("给5分钟", "5"))
        assertEquals(emptyList(), places("妈妈的手机", "妈"))
    }
}
