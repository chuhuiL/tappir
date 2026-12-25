package app.tappir.core

import app.tappir.core.contract.Blank
import app.tappir.core.contract.Move
import app.tappir.core.contract.MoveKind
import app.tappir.core.contract.PageMark
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Role
import app.tappir.core.contract.Route
import app.tappir.core.contract.RouteStep
import app.tappir.core.contract.Selector
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.Trigger
import app.tappir.core.contract.kind
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ContractTest {
    private val json = Json { classDiscriminator = "do" }

    @Test
    fun aShortcutSurvivesItsFile() {
        val s = Shortcut(
            id = "a", name = "报平安", sentence = "给{谁}发短信说{内容}", blanks = listOf(Blank("谁"), Blank("内容")),
            routes = listOf(Route(Platform.Android, "sms", steps = listOf(
                RouteStep(PageMark("sms"), Move.Type(text = "{内容}"), Selector(Role.Input, "短信")),
                RouteStep(PageMark("sms"), Move.Back),
            ))),
            triggers = listOf(Trigger.AtTime(7, 30, setOf(1, 2)), Trigger.Icon),
        )
        assertEquals(s, json.decodeFromString<Shortcut>(json.encodeToString(s)))
    }

    @Test
    fun everyMoveHasTheWireNameOfItsKind() {
        val samples = listOf(Move.Tap(1), Move.Type(1, text = "x"), Move.Back, Move.ReadList, Move.OpenPage("设置/蓝牙"), Move.GiveUp("no"))
        for (m in samples) {
            assertEquals(m.kind.wire, json.encodeToJsonElement(Move.serializer(), m).jsonObject.getValue("do").jsonPrimitive.content)
        }
        assertEquals(16, MoveKind.entries.size)
    }

    @Test
    fun anUnknownMoveInAFileIsRejected() {
        assertFailsWith<SerializationException> { json.decodeFromString(Move.serializer(), """{"do":"run_shell","command":"rm"}""") }
    }
}
