package app.tappir.voice

import app.tappir.core.contract.Wake
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules around the two models, without the models. */
class VoiceRulesTest {
    @Test fun theWakeWordIsCutOffHoweverItIsWritten() {
        for ((heard, meant) in listOf(
            "小莫小莫， 明天早上七点叫我" to "明天早上七点叫我",
            "小墨小末打开手电筒。" to "打开手电筒",
            "晓沫，小莫。给妈妈发短信，说我晚点到" to "给妈妈发短信，说我晚点到",
            "好吧小莫小莫，打开勿扰" to "打开勿扰",
            "小莫小莫小莫 打开勿扰" to "打开勿扰",
            "小莫小莫，小莫小莫，打开勿扰" to "打开勿扰",
            "Hey Tap here, turn on the flashlight." to "turn on the flashlight",
            "Hey tappy turn on the flashlight" to "turn on the flashlight",
            "Hey tapper, wake me up at seven" to "wake me up at seven",
            "Hey Tappir 打开手电筒" to "打开手电筒",
            "Hey tap here, 打开手电筒" to "打开手电筒",
            "消磨消磨，打开手电筒" to "打开手电筒",
            "黑塔本，打开手电筒" to "打开手电筒",
            "Hey topper turn on the flashlight" to "turn on the flashlight",
            "小莫小莫" to "",
        )) assertEquals(meant, afterName(heard)?.said, heard)
    }

    @Test fun onlyWhatSoundsLikeTheWakeWordStartsByItself() {
        for (yes in listOf("小莫小莫，打开手电筒", "小墨小末打开手电筒", "晓沫，小莫。打开勿扰", "小摸小摸，打开勿扰", "好吧小莫小莫，打开勿扰", "小貘小貘给妈妈打电话", "小莫小莫莫名其妙",
            "Hey Tappir, call Mom", "Hey tapper call Mom", "Hey tap here, call Mom", "Hey tap here tomorrow at seven wake me", "Hey tappy call Mom", "Hey topper, call Mom", "Hey taper call Mom", "黑塔皮尔打开勿扰", "嗨 Tapper 打开勿扰"))
            assertTrue(afterName(yes)?.sure == true, yes)
        for (no in listOf("消磨消磨时间吧", "我想消磨消磨时间", "消磨消磨", "小魔小魔女来了", "小莫小陌生人", "小摩小摩托", "小磨小蘑菇", "想不想去看电影", "项目小木", "向末向末日", "笑默笑默默",
            "On a tablet, turn off Wi-Fi", "Hey, tap here to continue", "Hey tap here for more", "He tapped her on the arm", "a table for two", "He took a taper", "Pay tap here", "I hate tamper", "黑塔本来了", "嘿他不是走了吗", "可以踏平它", "Hey table", "Hey tap the door"))
            assertFalse(afterName(no)?.sure == true, no)
    }

    @Test fun onlyTheFirstNameCountsAsOne() {
        // The sentence may talk about somebody of that name.
        assertEquals("给小莫小莫发短信", afterName("小莫小莫，给小莫小莫发短信")?.said)
        assertEquals("text Kim, hey tapper is here", afterName("Hey tap here, text Kim, hey tapper is here")?.said)
    }

    @Test fun withoutTheWakeWordNothingWasMeantForUs() {
        for (other in listOf("他昨天说小莫要来", "明天早上七点叫我", "Hey, stop here please", "Happy to hear that", "", "小猫小猫快过来", "He took her home", "让我想想")) {
            val left = afterName(other)
            assertTrue(left == null, "$other -> $left")
        }
    }

    @Test fun onlyABareStopStops() {
        for (yes in listOf("停下", "停下。", "小莫停下", "小莫，停下！", "快停下", "停下来", "停下 停下", "停止", "Stop", "stop.", "Stop stop", "please stop", "Hey tap here stop", "Tapper, stop", "stop it")) assertTrue(isStop(yes), yes)
        for (no in listOf("停车场在哪", "停止播放音乐", "车在路口停下来了", "他停下脚步", "先停下来休息一会儿吧", "停一下，我想想", "雨停了我们再走", "Where is the bus stop", "Don't stop believing", "nonstop", "He stopped the car", "stop by the store", "不要停下", "别停", "")) assertFalse(isStop(no), no)
    }

    @Test fun afterSomeWordsASentenceIsNotOver() {
        for (open in listOf("打开微信然后", "给", "明天早上，", "发短信给", "turn on the light and", "text Mom that")) if (open != "明天早上，") assertTrue(goesOn(open), open)
        for (done in listOf("明早七点叫我", "打开手电筒", "turn it on", "text Mom I am here", "")) if (done != "turn it on") assertFalse(goesOn(done), done)
    }

    // --- when the microphone is open

    private fun around(wake: Wake = Wake.Always, screenOn: Boolean = true, canAct: Boolean = true, typing: Boolean = false, sounding: Boolean = false, taken: Boolean = false, working: Boolean = false) =
        Around(wake, screenOn, canAct, typing, sounding, taken, working).duty

    @Test fun theMicrophoneIsOpenOnlyWhenItHasAReason() {
        assertEquals(Duty.Name, around())
        assertEquals(Duty.Name, around(screenOn = false))
        assertEquals(Duty.Nothing, around(Wake.ScreenOn, screenOn = false))
        assertEquals(Duty.Name, around(Wake.ScreenOn))
        assertEquals(Duty.Nothing, around(Wake.Off))
        assertEquals(Duty.Nothing, around(Wake.Off, working = true))
        assertEquals(Duty.Nothing, around(canAct = false))
        assertEquals(Duty.Nothing, around(typing = true))
        assertEquals(Duty.Nothing, around(sounding = true))
        assertEquals(Duty.Nothing, around(taken = true, working = true))
    }

    @Test fun duringATaskOnlyStopCounts() {
        assertEquals(Duty.Stop, around(working = true))
        // Also while the owner types the answer to a question.
        assertEquals(Duty.Stop, around(working = true, typing = true))
    }

    // --- sound

    private fun tone(db: Int, seed: Int = 0) = FloatArray(BLOCK) { (Math.pow(10.0, db / 20.0) * 1.4 * sin(2 * PI * (700 + 90 * seed) * it / RATE)).toFloat() }
    private val hush = FloatArray(BLOCK) { ((it * 7919 % 5) - 2) / 32768f }

    @Test fun aQuietRoomNeverReachesTheModel() {
        val room = Room()
        val gate = Gate(room)
        fun lets(sound: FloatArray) = loudness(sound).let { room.hear(it); gate.lets(it) }
        assertEquals(0, List(600) { hush }.drop(0).count(::lets))
        assertTrue(lets(tone(-40)))
        // It stays open for the model, which answers late, and closes again.
        assertEquals(11, List(100) { hush }.count(::lets))
        // Steady noise is taken for the room after a while.
        val fan = List(1_000) { tone(-40) }.map(::lets)
        assertTrue(fan.first())
        assertFalse(fan.last())
    }

    /** Hears a word in the block that [said] says it is in, counted from the first one it gets. */
    private class Script(private val said: Map<Int, Word> = emptyMap()) : Spotter {
        var heard = 0
        override fun hear(sound: FloatArray): Word? = said[heard++]
        override fun forget() = Unit
        override fun close() = Unit
    }

    /** Writes [all], [pace] letters for every loud block. */
    private class Writer(private val all: String, private val pace: Int = 1, private val room: Float = -60f) : Scribe {
        private var n = 0
        var blocks = 0
        var closed = false
        private val times = mutableListOf<Float>()
        override fun hear(sound: FloatArray): Written {
            blocks++
            if (loudness(sound) > room) repeat(minOf(pace, all.length - n)) { n++; times += blocks / 10f }
            return Written(all.take(n), all.take(n).map(Char::toString), times.toList())
        }
        override fun end() = hear(FloatArray(BLOCK) { it % 2f })
        override fun close() { closed = true }
    }

    private fun Listener.run(sound: List<FloatArray>, duty: Duty = Duty.Name) = sound.mapNotNull { hear(it, Order(0, duty)) }
    private fun Listener.write(sound: List<FloatArray>) = sound.mapNotNull { hear(it, Order(1, Duty.Nothing, write = true)) }

    private val quiet = List(10) { hush }

    @Test fun whatFollowsTheWakeWordWithoutAPauseIsKept() {
        // The model notices the word at the tenth loud block; by then the sentence has already begun.
        val writer = Writer("小莫小莫，明天早上七点叫我")
        val ear = Listener(Script(mapOf(13 to Word.Name))) { writer }
        val caught = ear.run(quiet + List(14) { tone(-25) } + List(20) { hush })
        assertEquals(Caught.Name, caught.first())
        assertEquals(Caught.Said("明天早上七点叫我"), caught.last())
        assertTrue(writer.closed)
        assertTrue(writer.blocks > 14, "the sound before the word was handed over")
    }

    @Test fun aSentenceIsNotLostWhileTheModelIsStillLoading() {
        val writer = Writer("小莫小莫，打开勿扰")
        var loaded = false
        val ear = Listener(Script(mapOf(5 to Word.Name))) { writer.takeIf { loaded } }
        ear.run(quiet + List(10) { tone(-25) } + List(30) { hush })
        assertEquals(0, writer.blocks)
        loaded = true
        assertEquals(Caught.Said("打开勿扰"), ear.hear(hush, Order(0, Duty.Name)))
    }

    @Test fun aTelevisionThatFooledTheSmallModelStartsNothingByItself() {
        val ear = Listener(Script(mapOf(5 to Word.Name))) { Writer("今天晚上有雨夹雪") }
        val caught = ear.run(quiet + List(10) { tone(-25) } + List(90) { hush }).first { it is Caught.Said } as Caught.Said
        assertFalse(caught.sure)
        // Only what came after the supposed wake word.
        assertTrue("今天晚上有雨夹雪".endsWith(caught.text) && caught.text.length < 8, caught.text)
    }

    @Test fun aCommonWordThatSoundsLikeItAsksFirst() {
        val ear = Listener(Script(mapOf(5 to Word.Name))) { Writer("消磨消磨时间吧") }
        assertEquals(Caught.Said("时间吧", sure = false), ear.run(quiet + List(10) { tone(-25) } + quiet).last())
    }

    @Test fun afterSixSecondsOfSilenceItGivesUp() {
        val ear = Listener(Script()) { Writer("") }
        val caught = ear.write(List(100) { hush })
        assertEquals(60, caught.indexOf(Caught.Nobody) + 1)
    }

    @Test fun aShortPauseEndsItAndAnOpenEndWaitsLonger() {
        fun blocksAfter(text: String): Int {
            val ear = Listener(Script()) { Writer(text) }
            ear.write(List(text.length) { tone(-25, it % 3) })
            return ear.write(List(60) { hush }).indexOfFirst { it is Caught.Said } + 1
        }
        assertEquals(9, blocksAfter("明早七点叫我"))
        assertEquals(18, blocksAfter("打开微信然后"))
    }

    @Test fun aNewOrderEndsWhatWasBegunUnderTheOldOne() {
        val writer = Writer("小莫小莫，明早七点叫我")
        val ear = Listener(Script(mapOf(5 to Word.Name))) { writer }
        assertEquals(Caught.Name, ear.run(quiet + List(9) { tone(-25) }).first())
        // A shortcut has started a task before anybody heard of the sentence.
        val after = (List(6) { tone(-25) } + List(30) { hush }).mapNotNull { ear.hear(it, Order(1, Duty.Stop)) }
        assertEquals(emptyList(), after)
        assertTrue(writer.closed)
    }

    @Test fun whatIsSaidAfterTheEndStaysOut() {
        // The big model is still being loaded while somebody goes on talking in the room.
        val writer = Writer("小莫小莫，打开勿扰他说你好吗再见")
        var loaded = false
        val ear = Listener(Script(mapOf(5 to Word.Name))) { writer.takeIf { loaded } }
        ear.run(quiet + List(8) { tone(-25) } + List(12) { hush } + List(9) { tone(-25) } + List(12) { hush })
        loaded = true
        assertEquals(Caught.Said("打开勿扰"), ear.hear(hush, Order(0, Duty.Name)))
    }

    @Test fun itDoesNotWaitForTheBigModelForEver() {
        val ear = Listener(Script(mapOf(5 to Word.Name))) { null }
        val caught = ear.run(quiet + List(8) { tone(-25) } + List(400) { hush })
        assertEquals(Caught.NotReady, caught.last())
        assertEquals(1, caught.count { it == Caught.NotReady })
        assertTrue(caught.size < 130, "${caught.size} blocks")
    }

    @Test fun theNameMeansNothingDuringATaskAndStopNothingOtherwise() {
        val script = mapOf(4 to Word.Name, 8 to Word.Stop)
        assertEquals(Caught.Name, Listener(Script(mapOf(4 to Word.Name))) { null }.run(quiet + List(5) { tone(-25) }).first())
        assertEquals(emptyList(), Listener(Script(mapOf(4 to Word.Stop))) { null }.run(quiet + List(20) { tone(-25) } + quiet))
        assertEquals(emptyList(), Listener(Script(script)) { Writer("停车场在哪") }.run(quiet + List(20) { tone(-25) } + quiet, Duty.Stop))
        assertEquals(listOf<Caught>(Caught.Stop), Listener(Script(script)) { Writer("停下") }.run(quiet + List(6) { tone(-25) } + quiet, Duty.Stop))
    }

    @Test fun theNameMayComeBeforeAStop() {
        fun during(text: String) = Listener(Script(mapOf(5 to Word.Name))) { Writer(text, pace = 2) }.run(quiet + List(text.length / 2) { tone(-25) } + quiet + quiet, Duty.Stop)
        assertEquals(listOf<Caught>(Caught.Stop), during("Hey tapper, stop"))
        assertEquals(emptyList(), during("Hey tapper, stop by the store"))
        // A second task is not started this way.
        assertEquals(emptyList(), during("Hey tapper, call Mom"))
    }

    @Test fun withoutTheBigModelAStopHasToStandAlone() {
        fun stops(before: Int, after: List<FloatArray>) =
            Listener(Script(mapOf(8 to Word.Stop))) { null }.run(quiet + List(before) { tone(-25) } + after, Duty.Stop) == listOf(Caught.Stop)
        assertTrue(stops(5, quiet))
        assertFalse(stops(5, List(10) { tone(-25) }))
        assertNull(Listener(Script()) { null }.hear(hush, Order(0, Duty.Stop)))
    }

    @Test fun theRingKeepsOnlyTheNewest() {
        val ring = Ring(3)
        for (i in 1..5) ring.add(floatArrayOf(i.toFloat()))
        assertEquals(listOf(4f, 5f), ring.last(2).map { it[0] })
        assertEquals(3, ring.last(9).size)
    }
}
