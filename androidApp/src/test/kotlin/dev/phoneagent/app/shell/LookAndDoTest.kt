package dev.phoneagent.app.shell

import dev.phoneagent.app.R
import dev.phoneagent.core.contract.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class LookAndDoTest {
    private val events = mutableListOf<String>()
    private var broken = false
    private var answer: Passage = Passage.Moved(Touch.Sent, Risk.Look)
    private val page = Suggestion(SuggestionKind.Event, "周六音乐会", "", Move.OpenPage("日历/新建", mapOf("title" to "音乐会")))

    private val gate = object : MoveGate {
        override suspend fun pass(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Passage { events += "pass $move"; return answer }
        override suspend fun look(withPicture: Boolean): RawScreen { events += "look $withPicture"; if (broken) error("The accessibility service is off"); return RawScreen(1, 0, "app", "App") }
        override suspend fun awaitRest(quietMs: Long, limitMs: Long): Boolean { events += "rest"; return true }
        override fun stop() = Unit
        override fun open(): Long { events += "open"; return 1 }
    }

    private val reader = object : ScreenReader {
        override fun read(raw: RawScreen, lang: Lang) =
            Screen(raw, raw.appName, raw.nodes.map { Element(0, it.ref, Role.Text, it.text, box = it.box) }, fingerprint = "")
        override fun compare(before: Screen, after: Screen, move: Move, typed: Map<String, String>, lang: Lang) = Change("")
        override fun mark(screen: Screen) = PageMark("")
        override fun matches(screen: Screen, mark: PageMark) = false
        override fun selector(screen: Screen, element: Element) = Selector(element.role)
        override fun find(screen: Screen, selector: Selector): Element? = null
    }

    private class Eyes(sees: Boolean) : Brain {
        override val info = BrainInfo("b", "b", true, sees, false)
        override suspend fun step(input: StepInput) = error("not used")
        override suspend fun check(input: CheckInput) = error("not used")
        override suspend fun ask(shot: OneShot) = error("not used")
    }

    private fun help(brain: Brain?) = LookAndDo(
        gate, reader,
        object : ScreenActions {
            override suspend fun suggest(screen: Screen, brain: Brain, lang: Lang): List<Suggestion> { events += "suggest"; return listOf(page) }
        },
        { brain }, { Lang.Zh }, { "#$it" },
    )

    @Test fun looksOnlyAfterThePageCameToRestAndBeforeOurCardIsBack() = runTest {
        help(Eyes(sees = false)).here { events += "card" }
        assertEquals(listOf("rest", "look false", "card", "suggest"), events)
    }

    @Test fun withoutAModelNothingIsLookedAt() = runTest {
        val failure = assertFailsWith<BrainFailure> { help(null).here { } }
        assertEquals("#${R.string.shell_no_brain}", failure.message)
        assertEquals(emptyList(), events)
    }

    @Test fun aServiceThatDiesInBetweenIsToldInWords() = runTest {
        broken = true
        assertEquals("#${R.string.shell_look_failed}", assertFailsWith<BrainFailure> { help(Eyes(true)).here { } }.message)
    }

    @Test fun aSharedTextBecomesLinesOfAPage() = runTest {
        val found = help(Eyes(true)).inText("  周六 19:30 \n\n国家大剧院\n" + "x\n".repeat(500))
        assertEquals(listOf("周六 19:30", "国家大剧院", "x"), found.screen.elements.take(3).map { it.text })
        assertEquals(60, found.screen.elements.size)
    }

    @Test fun aModelWithoutEyesGetsNoPicture() = runTest {
        assertFailsWith<BrainFailure> { help(Eyes(false)).inPicture(Picture(ByteArray(1), 1, 1)) }
        assertEquals(emptyList(), events)
    }

    @Test fun aPageOpensThroughTheGateAndItsNoIsPassedOn() = runTest {
        val help = help(Eyes(true))
        val found = help.inText("x")
        events.clear()
        assertNull(help.open(found, page))
        assertEquals(listOf("open", "pass ${page.open}"), events)
        answer = Passage.Refused("不行")
        assertEquals("不行", help.open(found, page))
        answer = Passage.Moved(Touch.Missed, Risk.Look)
        assertEquals("#${R.string.shell_page_failed}", help.open(found, page))
    }
}
