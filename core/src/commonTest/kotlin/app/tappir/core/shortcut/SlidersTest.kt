package app.tappir.core.shortcut

import app.tappir.core.contract.LogLine
import app.tappir.core.contract.Move
import app.tappir.core.contract.Point
import kotlin.test.Test
import kotlin.test.assertEquals

class SlidersTest {
    /** Recorded on Android 16. */
    @Test
    fun theSliderUnderTheFingerCountsWhenAnotherOneMovesAlong() {
        fun wanted(target: String) = Sliders.wanted(
            LogLine(3, Move.Drag(Point(0.7, 0.5), Point(0.1, 0.5), target), "拖动", "铃声音量: 71% → 0%；通知音量: 71% → 0%", "com.android.settings"),
        )
        assertEquals("铃声音量" to 0, wanted("将铃声音量滑块拖到最左端"))
        assertEquals("通知音量" to 0, wanted("通知音量滑块"))
        assertEquals(null, wanted("滑块"), "nobody knows which one was meant")
        assertEquals(null, wanted("铃声音量和通知音量"))
    }
}
