package dev.phoneagent.ui

import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Shortcut
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class SentenceTest {
    private fun lines(text: String) = chunks(text).joinToString("|") { it.text + if (it.spaceAfter) "_" else "" }

    @Test
    fun blanksAreFoundAndBrokenBracesStayText() {
        assertEquals(listOf(Piece.Words("给"), Piece.Slot("谁"), Piece.Words("发短信")), pieces("给{谁}发短信"))
        assertEquals(listOf(Piece.Slot("a"), Piece.Slot("b")), pieces("{a}{b}"))
        assertEquals(listOf(Piece.Words("a { b {} c }")), pieces("a { b {} c }"))
        assertEquals(emptyList(), pieces(""))
    }

    @Test
    fun anEmptyBlankKeepsItsName() = assertEquals("给妈妈说{内容}", fill("给{谁}说{内容}", mapOf("谁" to "妈妈", "内容" to "")))

    @Test
    fun linesBreakBetweenCharactersButNeverInFrontOfPunctuation() {
        assertEquals("我|到|家|了。", lines("我到家了。"))
        assertEquals("说|「好」|吧", lines("说「好」吧"))
        assertEquals("明|早|7:30|叫|我", lines("明早 7:30 叫我").replace("_", ""))
        assertEquals("Text_|Mom,_|now.", lines("Text Mom, now."))
    }

    @Test
    fun anEmojiIsNotTornApart() = assertEquals("好|👨‍👩‍👧|的", lines("好👨‍👩‍👧的"))

    @Test
    fun aNewSentenceDropsTheRouteButKeepsKnownWords() {
        val old = Shortcut(
            id = "a", name = "报平安", sentence = "给{谁}发短信说{内容}", blanks = listOf(Blank("谁", usual = "妈妈"), Blank("内容", usual = "到了")), goals = listOf("发出去了"),
            routes = listOf(Route(Platform.Android, "sms", steps = listOf(RouteStep(PageMark("sms"), Move.Back)))),
        )
        assertSame(old, old.withSentence(old.sentence))
        val new = old.withSentence("{几点}给{谁}打电话")
        assertEquals(listOf(Blank("几点"), Blank("谁", usual = "妈妈")), new.blanks)
        assertEquals(0, new.routes.size + new.goals.size)
    }

    /** The way shortcuts are written: two braces stand for one, and {几点:h} is the hour out of 几点. */
    @Test
    fun partsOfABlankAndRealBracesAreRead() {
        assertEquals(listOf(Piece.Words("设 "), Piece.Slot("几点"), Piece.Words(" 点")), pieces("设 {几点:h} 点"))
        assertEquals(listOf(Piece.Words("发 {abc} 给"), Piece.Slot("谁")), pieces("发 {{abc}} 给{谁}"))
        assertEquals(listOf("几点"), slotNames("{几点:h}:{几点:mm}"))
        assertEquals("发 {abc} 给妈妈", fill("发 {{abc}} 给{谁}", mapOf("谁" to "妈妈")))
    }
}
