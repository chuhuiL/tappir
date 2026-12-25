package dev.phoneagent.app.control

import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.NodeKind
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GenerationsTest {
    @Test fun `a stop drops what was approved before it and nothing after it`() {
        val g = Generations()
        assertTrue(g.enter(5))
        g.stop()
        assertFalse(g.alive(5))
        assertFalse(g.enter(5))
        assertFalse(g.enter(4))
        g.stop()
        assertTrue(g.enter(6))
    }

    @Test fun `a newer task makes the older one worthless without a stop`() {
        val g = Generations()
        assertTrue(g.enter(5))
        assertTrue(g.enter(6))
        assertFalse(g.alive(5))
    }
}

class RestWatchTest {
    private var now = 10_000L
    private val watch = RestWatch { now }
    private fun change(window: Int = 1, name: String = "TextView") = watch.event(RestWatch.CONTENT_CHANGED, window, name)

    @Test fun `quiet is counted from the last change or the last move`() {
        change()
        now += 100
        assertEquals(150, watch.untilQuiet(250))
        now += 150
        assertEquals(0, watch.untilQuiet(250))
        watch.moved()
        assertEquals(250, watch.untilQuiet(250))
    }

    @Test fun `status bar, focus changes and videos don't count`() {
        watch.ignored = setOf(7)
        change(window = 7)
        change(name = "android.view.TextureView")
        watch.event(0x8, 1, "EditText")
        assertEquals(0, watch.changes)
        assertTrue(watch.untilQuiet(250) <= 0)
    }

    @Test fun `something that never stops is ignored after a while, a new page is not`() {
        repeat(20) { change(name = "Ticker"); now += 100 }
        assertTrue(watch.untilQuiet(1000) < 0, "the ticker should have been given up on")
        val before = watch.changes
        watch.event(RestWatch.STATE_CHANGED, 1, "Ticker")
        assertEquals(before + 1, watch.changes)
    }

    @Test fun `a ticker that paused counts again`() {
        repeat(20) { change(name = "Ticker"); now += 100 }
        now += 1000
        val before = watch.changes
        change(name = "Ticker")
        assertEquals(before + 1, watch.changes)
    }
}

class ShotPaceTest {
    @Test fun `Android 11 needs a whole second, later versions a third`() {
        for ((sdk, gap) in listOf(30 to 1010L, 31 to 340L, 36 to 340L)) {
            val pace = ShotPace(sdk)
            assertEquals(0, pace.waitMs(5_000))
            pace.taken(5_000)
            assertEquals(gap, pace.waitMs(5_000))
            assertEquals(gap - 300, pace.waitMs(5_300))
            assertEquals(0, pace.waitMs(9_000))
        }
    }
}

class OutlineTest {
    /** A page with a dark line of text every 10 cells. */
    private fun page(shift: Int, extra: (Int, Int) -> Boolean = { _, _ -> false }) = Outline(
        90, 200, ByteArray(90 * 200) { i ->
            val dark = (i / 90 + shift) % 10 < 3 || extra(i % 90, i / 90)
            (if (dark) 120 else 255).toByte()
        },
    )

    @Test fun `the same page is the same, a page that moved by half a row is not`() {
        assertTrue(page(0).sameAround(page(0), 0.5, 0.5))
        assertFalse(page(0).sameAround(page(5), 0.5, 0.5))
    }

    @Test fun `a change elsewhere or a blinking cursor doesn't matter`() {
        assertTrue(page(0).sameAround(page(0) { _, y -> y < 40 }, 0.5, 0.5))
        assertTrue(page(0).sameAround(page(0) { x, y -> x == 45 && y in 98..102 }, 0.5, 0.5))
    }

    /** Rows of 12 cells with a name on the left and nothing in the middle. [names] tells which cells of a name are dark. */
    private fun list(shift: Int = 0, badge: Boolean = false, names: (Int) -> Int) = Outline(
        90, 200, ByteArray(90 * 200) { i ->
            val (x, y) = i % 90 to i / 90 + shift
            val dark = y % 12 in 4..7 && x in 4..24 && (names(y / 12) shr (x / 4 + y % 2)) % 2 == 1
            (if (dark || badge && x in 80..82 && i / 90 in 99..101) 120 else 255).toByte()
        },
    )

    @Test fun `in the empty middle of a row its name decides`() {
        val before = list { it * 37 }
        assertTrue(list { it * 37 }.sameAround(before, 0.5, 0.5))
        assertTrue(list(badge = true) { 63 }.sameAround(list { 63 }, 0.5, 0.5), "a badge has come up at the end of the row")
        assertFalse(list(shift = 6) { it * 37 }.sameAround(before, 0.5, 0.5), "moved by half a row")
        assertFalse(list { (it + 1) * 37 }.sameAround(before, 0.5, 0.5), "another chat has taken this place")
    }

    @Test fun `nothing but black proves nothing`() {
        val forbidden = Outline(90, 200, ByteArray(90 * 200) { i -> (if (i / 90 < 10) 200 else 0).toByte() })
        assertTrue(forbidden.black)
        assertFalse(forbidden.sameAround(forbidden, 0.5, 0.5))
        assertFalse(page(0).black)
    }

    @Test fun `corners work and a turned phone is another page`() {
        assertTrue(page(0).sameAround(page(0), 0.0, 1.0))
        assertFalse(page(0).sameAround(Outline(200, 90, ByteArray(90 * 200)), 0.5, 0.5))
    }
}

class TypedTextTest {
    @Test fun `tidied up is still typed`() {
        assertEquals(Landed.Yes, landed("13800138000", "", "138 0013 8000"))
        assertEquals(Landed.Yes, landed("ＡＢＣ", "", "ABC"))
        assertEquals(Landed.Yes, landed("", "old", ""))
        assertEquals(Landed.Yes, landed("same", "same", "same"))
    }

    @Test fun `cut or changed is not, and nothing is nothing`() {
        assertEquals(Landed.Changed, landed("晚上八点开会", "", "晚上八点"))
        assertEquals(Landed.Changed, landed("-5", "", "5"))
        assertEquals(Landed.No, landed("hello", "old", "old"))
        assertEquals(Landed.Changed, landed("hello", "old", null))
    }
}

class PageValuesTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private fun at(s: String) = PageValues.moment(s, shanghai)

    @Test fun `times in the ways people and models write them`() {
        val three = PageValues.Moment(LocalDateTime.of(2026, 12, 26, 15, 0), false)
        for (s in listOf("2026-12-26T15:00", "2026-12-26 15:00:00", "2026/12/26 15:00", "2026年12月26日 15:00", "2026年12月26日15点", "2026-12-26T07:00:00Z", "2026-12-26T15:00:00+08:00")) {
            assertEquals(three, at(s), s)
        }
        assertEquals(30, at("2026年12月26日 15点30分")?.at?.minute)
        assertEquals(PageValues.Moment(LocalDateTime.of(2026, 12, 26, 0, 0), true), at("2026-12-26"))
    }

    @Test fun `what is not a time opens nothing`() {
        for (s in listOf("", "明天", "15:00", "2026-13-01", "2026-02-30 10:00", "2026-12-26 25:00", "2026-12-26 下午三点")) assertNull(at(s), s)
    }

    @Test fun `an end may leave out the day`() {
        assertEquals(LocalDateTime.of(2026, 12, 26, 16, 30), PageValues.end("16:30", at("2026-12-26T15:00"), shanghai)?.at)
        assertNull(PageValues.end("16:30", null, shanghai))
    }

    @Test fun `an end after midnight is on the next day, one before the start is refused`() {
        val late = at("2026-12-31T23:00")
        assertEquals(LocalDateTime.of(2027, 1, 1, 1, 0), PageValues.end("01:00", late, shanghai)?.at)
        assertEquals(LocalDateTime.of(2027, 1, 1, 1, 0), PageValues.end("2027-01-01T01:00", late, shanghai)?.at)
        assertNull(PageValues.end("2026-12-31T22:00", late, shanghai))
        assertNull(PageValues.end("2026-12-30", late, shanghai))
        assertNotNull(PageValues.end("2026-12-31", late, shanghai), "only the day again: nothing wrong with that")
        assertNull(PageValues.end("2026-12-31T22:00", null, shanghai), "an end alone can't be filled in")
    }

    @Test fun `days of the week`() {
        val work = DayOfWeek.entries.take(5).toSet()
        for (s in listOf("1,2,3,4,5", "1-5", "周一到周五", "工作日", "Mon-Fri", "weekdays")) assertEquals(work, PageValues.days(s), s)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY), PageValues.days("星期一、星期天"))
        assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY), PageValues.days("6-1"))
        assertEquals(emptySet(), PageValues.days(""))
        for (s in listOf("0", "8", "下周", "m", "1-2-3")) assertNull(PageValues.days(s), s)
    }

    @Test fun `numbers to dial but no secret codes`() {
        assertEquals("+86 138-0013-8000", PageValues.phoneNumber(" +86 138-0013-8000 "))
        for (s in listOf("*#06#", "**21*123#", "abc", "", "123\n456")) assertNull(PageValues.phoneNumber(s), s)
    }

    @Test fun `web addresses and nothing else`() {
        assertEquals("https://example.com/a?b=1", PageValues.webAddress("example.com/a?b=1"))
        assertEquals("http://例子.中国", PageValues.webAddress("http://例子.中国"))
        assertEquals("https://example.com:8080/x", PageValues.webAddress("example.com:8080/x"))
        for (s in listOf("", "javascript:alert(1)", "file:///sdcard/x", "intent://x#Intent;end", "tel:110", "content://a.b/c", "天气", "https://", "a b.com", "weixin://dl", "https://user@evil")) {
            assertNull(PageValues.webAddress(s), s)
        }
        for (s in listOf("https://bank.com@evil.com", "bank.com@evil.com/login", "https://bank.com:pw@evil.com", "https://bank.com\\@evil.com", "https://localhost@evil.com")) {
            assertNull(PageValues.webAddress(s), "$s looks like the bank and is not")
        }
        assertEquals("https://example.com/@someone?mail=a@b.c", PageValues.webAddress("https://example.com/@someone?mail=a@b.c"))
        assertEquals("http://localhost:8080/x", PageValues.webAddress("http://localhost:8080/x"))
    }
}

class FindAppTest {
    private fun app(id: String, name: String, vararg others: String, jobs: Set<String> = emptySet()) = NamedApp(AppInfo(id, name, others.toList()), jobs)
    private val phone = listOf(
        app("com.tencent.mm", "微信", "WeChat", "weixin"),
        app("com.baidu.BaiduMap", "百度地图"),
        app("com.google.android.deskclock", "时钟", "Clock", jobs = setOf("时钟", "闹钟", "Clock")),
        app("com.android.contacts", "联系人", "电话"),
        app("com.android.dialer", "电话", "Phone", jobs = setOf("电话")),
        app("a.browser", "极速浏览器"),
        app("b.browser", "安全浏览器", jobs = setOf("浏览器")),
        app("x.notes", "便签"), app("y.notes", "便签"),
    )
    private fun find(name: String) = findApp(name, phone)?.id

    @Test fun `by icon name, other language, nickname and package`() {
        assertEquals("com.tencent.mm", find("微信"))
        assertEquals("com.tencent.mm", find("we chat"))
        assertEquals("com.tencent.mm", find("微信App"))
        assertEquals("com.tencent.mm", find("com.tencent.mm"))
        assertEquals("com.google.android.deskclock", find("闹钟"))
    }

    @Test fun `the name under the icon wins over a nickname`() = assertEquals("com.android.dialer", find("电话"))

    @Test fun `the phone's own choice decides between equals`() = assertEquals("b.browser", find("浏览器"))

    @Test fun `no guessing`() {
        assertNull(find("便签"), "two apps with this name")
        assertNull(find("百度"), "a different app that is not installed")
        assertNull(find("微信读书"), "a different app that is not installed")
        assertNull(find("淘宝"))
        assertNull(find(""))
        assertNull(find("微"), "one character is not a name")
    }

    @Test fun `the table is complete and clean`() {
        assertEquals(267, otherAppNames.size)
        assertEquals("微信", assertNotNull(otherAppNames["com.tencent.mm"]).first())
        assertTrue(otherAppNames.values.all { names -> names.isNotEmpty() && names.none { it.isBlank() } })
    }
}

class NodeKindsTest {
    @Test fun kinds() {
        assertEquals(NodeKind.Toggle, nodeKind("android.widget.Switch", checkable = true, tappable = true))
        assertEquals(NodeKind.Radio, nodeKind("android.widget.RadioButton", checkable = true))
        assertEquals(NodeKind.Input, nodeKind("android.widget.AutoCompleteTextView", editable = true, tappable = true))
        assertEquals(NodeKind.Tab, nodeKind("androidx.appcompat.app.ActionBar\$Tab", tappable = true))
        assertEquals(NodeKind.Tab, nodeKind("android.view.View", roleName = "标签页", tappable = true))
        assertEquals(NodeKind.Item, nodeKind("android.widget.LinearLayout", tappable = true, inList = true))
        assertEquals(NodeKind.Text, nodeKind("android.widget.TextView", hasWords = true))
        assertEquals(NodeKind.Other, nodeKind("android.widget.FrameLayout"))
    }

    @Test fun `passwords stay secret, also while the app shows them`() {
        val text = 1
        assertTrue(isSecret(true, 0, false))
        assertTrue(isSecret(false, text or 0x80, true))
        assertTrue(isSecret(false, text or 0xe0, true))
        assertTrue(isSecret(false, 2 or 0x10, true))
        assertTrue(isSecret(false, text or 0x90, true, "", "请输入密码"))
        assertTrue(isSecret(false, text, true, "password", ""), "a web page turns the field into an ordinary one to show it")
        assertFalse(isSecret(false, text or 0x90, true, "com.x:id/search", "搜索"), "many search fields use this type to switch off suggestions")
        assertFalse(isSecret(false, text, true, "收件人"))
        assertFalse(isSecret(false, 0, false, "com.x:id/forgot_password", "忘记密码"), "a button is not a field")
    }
}
