package app.tappir.voice

import app.tappir.core.contract.Hearing
import app.tappir.core.contract.Wake
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

/** From what was heard to the start of a task: nothing may start that the owner does not want any more. */
@OptIn(ExperimentalCoroutinesApi::class)
class TalkTest {
    private var world = Around(Wake.Always, screenOn = true, canAct = true, typing = false, sounding = false, taken = false, working = false)
    private val started = mutableListOf<String>()
    private var unlockFirst = 0

    private fun TestScope.talk() = Talk(backgroundScope, { world }, { started += it }, { unlockFirst++ }, {}).apply { look() }

    /** What the listening thread reports now. */
    private fun Talk.hear(vararg what: Caught) = order.number.let { n -> what.forEach { caught(n, it) } }

    private fun TestScope.wait(ms: Long) { advanceTimeBy(ms); testScheduler.runCurrent() }

    private val sentence = Caught.Said("明早七点叫我")

    /** Everything that forbids a task, each on its own. */
    private val bars = mapOf<String, (Around) -> Around>(
        "a task runs" to { it.copy(working = true) },
        "a question is open" to { it.copy(asking = true) },
        "the phone is locked" to { it.copy(locked = true) },
        "the control permission is off" to { it.copy(canAct = false) },
        "a call has begun" to { it.copy(taken = true) },
    )

    @Test fun aSentenceIsShownAndThenStarts() = runTest {
        val talk = talk()
        talk.hear(Caught.Name, Caught.Words("明早", 0.5f))
        assertEquals(Hearing.Listening("明早", 0.5f), talk.hearing)
        talk.hear(sentence)
        assertEquals(Hearing.Heard("明早七点叫我"), talk.hearing)
        wait(1_400)
        assertEquals(emptyList(), started)
        wait(200)
        assertEquals(listOf("明早七点叫我"), started)
        assertNull(talk.hearing)
    }

    @Test fun aNameThatWasQueuedBeforeATaskBeganIsVoid() = runTest {
        for ((why, bar) in bars) {
            val free = world
            val talk = talk()
            val old = talk.order.number
            world = bar(world)
            talk.look()
            for (late in listOf(Caught.Name, Caught.Words("明早", 0.5f), sentence)) talk.caught(old, late)
            assertNull(talk.hearing, why)
            wait(10_000)
            assertEquals(emptyList(), started, why)
            world = free
        }
    }

    @Test fun aNameIsCheckedAlsoWhenNobodyHasLookedYet() = runTest {
        for ((why, bar) in bars) {
            val free = world
            val talk = talk()
            val old = talk.order.number
            world = bar(world)
            talk.caught(old, Caught.Name)
            assertNull(talk.hearing, why)
            assertNotEquals(old, talk.order.number, "$why: the listening thread has to drop its sentence")
            talk.caught(old, sentence)
            wait(10_000)
            assertEquals(emptyList(), started, why)
            world = free
        }
        assertEquals(1, unlockFirst)
    }

    @Test fun rightBeforeTheStartEverythingIsCheckedAgain() = runTest {
        for ((why, bar) in bars) for (byButton in listOf(false, true)) {
            val free = world
            val talk = talk()
            if (byButton) talk.speak() else talk.hear(Caught.Name)
            talk.hear(sentence)
            world = bar(world)
            talk.go()
            assertEquals(emptyList(), started, "$why, button $byButton")
            assertNull(talk.hearing)
            world = free
        }
    }

    @Test fun whatBelongsToAnOldSentenceIsDropped() = runTest {
        val talk = talk()
        talk.hear(Caught.Name)
        val old = talk.order.number
        talk.cancel()
        talk.speak()
        talk.caught(old, sentence)
        assertEquals(Hearing.Listening(), talk.hearing)
        wait(10_000)
        assertEquals(emptyList(), started)
        talk.hear(Caught.Said("打开勿扰"))
        wait(1_600)
        assertEquals(listOf("打开勿扰"), started)
    }

    @Test fun turningTheWakeWordOffEndsWhatItBegan() = runTest {
        for (what in listOf(Caught.Words("明早", 0.5f), sentence)) {
            world = world.copy(wake = Wake.Always)
            val talk = talk()
            talk.hear(Caught.Name, what)
            world = world.copy(wake = Wake.Off)
            talk.look()
            assertNull(talk.hearing)
            assertFalse(talk.order.write)
            wait(10_000)
            assertEquals(emptyList(), started)
        }
    }

    @Test fun turningTheWakeWordOffLeavesTheButtonAlone() = runTest {
        val talk = talk()
        talk.speak()
        val number = talk.order.number
        world = world.copy(wake = Wake.Off)
        talk.look()
        assertEquals(Order(number, Duty.Nothing, write = true), talk.order, "it is still the same sentence")
        talk.hear(sentence)
        talk.look()
        wait(1_600)
        assertEquals(listOf("明早七点叫我"), started)
    }

    @Test fun aMicrophoneThatBreaksOffEndsTheSentence() = runTest {
        val talk = talk()
        talk.speak()
        talk.hear(Caught.Words("明早", 0.5f))
        assertTrue(talk.interrupted())
        assertNull(talk.hearing)
        assertFalse(talk.order.write)
        // A complete sentence needs no microphone any more.
        talk.speak()
        talk.hear(sentence)
        assertFalse(talk.interrupted())
        wait(1_600)
        assertEquals(listOf("明早七点叫我"), started)
    }

    @Test fun withoutAClearNameOnlyThePressStarts() = runTest {
        val talk = talk()
        talk.hear(Caught.Name, sentence.copy(sure = false))
        wait(7_900)
        assertEquals(Hearing.Heard("明早七点叫我", sure = false), talk.hearing)
        wait(200)
        assertNull(talk.hearing)
        assertEquals(emptyList(), started)
        talk.hear(Caught.Name, sentence.copy(sure = false))
        talk.go()
        assertEquals(listOf("明早七点叫我"), started)
    }

    @Test fun aSecondCallDoesNotTakeThePlaceOfTheFirst() = runTest {
        val talk = talk()
        talk.hear(Caught.Name, sentence)
        val number = talk.order.number
        talk.caught(number, Caught.Name)
        talk.caught(number, Caught.Said("打开勿扰"))
        assertEquals(Hearing.Heard("明早七点叫我"), talk.hearing)
        wait(1_600)
        assertEquals(listOf("明早七点叫我"), started)
    }

    @Test fun aModelThatIsNotReadyEndsTheSentence() = runTest {
        val talk = talk()
        talk.hear(Caught.Name, Caught.NotReady)
        assertNull(talk.hearing)
    }
}
