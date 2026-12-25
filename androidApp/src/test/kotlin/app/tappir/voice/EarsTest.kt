package app.tappir.voice

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The listening thread when the sound breaks off in the middle of a sentence. */
class EarsTest {
    private class Deaf : Spotter {
        override fun hear(sound: FloatArray): Word? = null
        override fun forget() = Unit
        override fun close() = Unit
    }

    private class Writer : Scribe {
        @Volatile var closed = false
        override fun hear(sound: FloatArray) = Written("明早")
        override fun end() = Written("明早")
        override fun close() { closed = true }
    }

    private object Models : Engine {
        override fun spotter() = Deaf()
        override fun scribes() = error("not here")
    }

    private fun breakOff(how: () -> FloatArray?) {
        val writer = Writer()
        val ears = Ears(Models) { writer }
        ears.order = Order(7, Duty.Nothing, write = true)
        val said = CountDownLatch(1)
        val numbers = mutableSetOf<Int>()
        var neverBegan = true
        var left = 5
        ears.open(
            sound = { object : Sound {
                override fun next() = if (left-- > 0) FloatArray(BLOCK) else how()
                override fun close() = Unit
            } },
            caught = { number, _ -> numbers += number },
            ended = { neverBegan = it; said.countDown() },
        )
        assertTrue(said.await(5, TimeUnit.SECONDS), "nobody was told")
        assertEquals(false, neverBegan)
        assertEquals(setOf(7), numbers)
        assertTrue(writer.closed, "the big model would stay in memory")
    }

    @Test fun anEndIsReportedAndTheModelGivenBack() = breakOff { null }

    @Test fun anErrorToo() = breakOff { throw IllegalStateException("audio server died") }
}
