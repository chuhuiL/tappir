package dev.phoneagent.core.features

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimeReaderTest {
    private val here = TimeZone.of("Asia/Shanghai")

    private fun read(vararg lines: String, now: String = FRIDAY) = TimeReader(LocalDateTime.parse(now)).read(lines.map(::fold))

    /** "start/end", "day/day" for whole days, "?" behind it when the hour is unclear, null when there is no usable date. */
    private fun say(line: String, now: String = FRIDAY): String? = say(read(line, now = now).firstOrNull())

    private fun say(m: TimeMention?): String? {
        val moment = m?.on(null, here) ?: return null
        val end = moment.end
        if (moment.wholeDay) return "${moment.start.date}/${end!!.date}" + if (moment.unclear) "?" else ""
        return moment.start.toString() + if (end == null) "" else "/$end"
    }

    private fun check(vararg cases: Pair<String, String?>, now: String = FRIDAY) =
        assertEquals(cases.joinToString("\n") { "${it.first} = ${it.second}" }, cases.joinToString("\n") { "${it.first} = ${say(it.first, now)}" })

    @Test
    fun plainDates() = check(
        "2026年12月31日 19:30" to "2026-12-31T19:30",
        "2026-12-31 19:30:00" to "2026-12-31T19:30",
        "2026-12-31T19:30" to "2026-12-31T19:30",
        "2026/12/31（周四）19：30" to "2026-12-31T19:30",
        "二〇二六年十二月三十一日晚七点半" to "2026-12-31T19:30",
        "十二月三十一日 晚上七点四十五分" to "2026-12-31T19:45",
        "26年12月31日 8时30分" to "2026-12-31T08:30",
        "Thu, Dec 31, 2026 at 7:30 PM" to "2026-12-31T19:30",
        "31 December 2026, 19:30" to "2026-12-31T19:30",
        "7:30 p.m. on Thursday, December 31st" to "2026-12-31T19:30",
        "Dec. 31 7pm" to "2026-12-31T19:00",
        "12月31日 PM 7:30" to "2026-12-31T19:30",
        "12月31日 7:30 晚上" to "2026-12-31T19:30",
        "12.31 19:30" to "2026-12-31T19:30",
        "28DEC 08:30" to "2026-12-28T08:30",
        "Thursday the 31st at 8pm" to "2026-12-31T20:00",
        "Friday the 31st at 8pm" to null,
        "12-31 周四 19:30" to "2026-12-31T19:30",
        "12/31(四) 19:30" to "2026-12-31T19:30",
        "12月31日（三）19:30" to null,
        "12月31日" to "2026-12-31/2027-01-01",
        // Right behind a label.
        "时间：3月12日10:00" to "2027-03-12T10:00",
        "开始：2026-12-31 19:30" to "2026-12-31T19:30",
        "时间:12-31 19:30" to "2026-12-31T19:30",
        "Date:31 December Time:19:30" to "2026-12-31/2027-01-01",
    )

    @Test
    fun anHourRightBehindItsLabel() {
        assertEquals(19 * 60 + 30, read("开始时间：19:30").single().start)
        assertEquals(19 * 60, read("Doors:7 PM").single().start)
        assertEquals(19 * 60 + 30, read("开场：七点半", "晚上").first().let { it.start ?: if (it.unclear) 19 * 60 + 30 else 0 })
    }

    @Test
    fun relativeDaysAreCountedFromTheClock() = check(
        "明天下午三点" to "2026-12-26T15:00",
        "明早8点" to "2026-12-26T08:00",
        "今晚 21:30" to "2026-12-25T21:30",
        "后天上午10点一刻" to "2026-12-27T10:15",
        "大后天中午12点半" to "2026-12-28T12:30",
        "3天后 09:00" to "2026-12-28T09:00",
        "tomorrow at 9am" to "2026-12-26T09:00",
        "tonight at 9" to "2026-12-25T21:00",
        "Friday at 9?" to "2026-12-25/2026-12-26?",
        "tomorrow at 20 Main Street" to "2026-12-26/2026-12-27",
        "tonight 9:15" to "2026-12-25T21:15",
        "the day after tomorrow, noon" to "2026-12-27T12:00",
        "tomorrow evening at 7:30" to "2026-12-26T19:30",
        "in 7 days" to "2027-01-01/2027-01-02",
        "See you at 5 tomorrow" to "2026-12-26/2026-12-27?",
        // The night before or the night after?
        "明晚凌晨1点" to "2026-12-26/2026-12-27?",
        "明天凌晨1点" to "2026-12-26T01:00",
    )

    @Test
    fun theYearRollsOverInDecember() {
        check(
            "1月3日 14:00" to "2027-01-03T14:00",
            "Jan 3, 2pm" to "2027-01-03T14:00",
            "明天 23:00" to "2026-12-26T23:00",
            "12月31日 23:59" to "2026-12-31T23:59",
            // Five days ago, not in a year.
            "12月20日 10:00" to "2026-12-20T10:00",
            "12月30日至1月2日" to "2026-12-30/2027-01-03",
            "Dec 30 – Jan 2, 2027" to "2026-12-30/2027-01-03",
            "12月31日 22:00 - 1月1日 01:00" to "2026-12-31T22:00/2027-01-01T01:00",
            "下个月3号 10:00" to "2027-01-03T10:00",
            "3号下午2点" to "2027-01-03T14:00",
            // Neither last summer nor next one is certain. The past is the safe reading, because it is not offered.
            "7月10日 10:00" to "2026-07-10T10:00",
        )
        check("明天上午9点" to "2027-01-01T09:00", "今晚12点" to "2027-01-01T00:00", "1月1日 8:00" to "2027-01-01T08:00", now = "2026-12-31T18:00")
        // In January, an old message about December is not a plan for next December.
        check("12月20日 10:00" to null, "12月31日 10:00" to null, "1月8日 10:00" to "2027-01-08T10:00", now = "2027-01-05T10:00")
        check("2月29日 10:00" to null, "2028年2月29日 10:00" to "2028-02-29T10:00", "2月30日 10:00" to null)
    }

    @Test
    fun theWeekdayMustAgreeAndTellsTheYear() = check(
        "12月31日 周四 10:00" to "2026-12-31T10:00",
        "12月31日 周五 10:00" to null,
        "2026年12月31日（星期五）10:00" to null,
        "Friday, Dec 31, 10:00 AM" to null,
        // 1 June 2027 is a Tuesday. Without the weekday this would be too far to guess.
        "6月1日 周二 10:00" to "2027-06-01T10:00",
        "明天（周六）10:00" to "2026-12-26T10:00",
        "明天（周日）10:00" to null,
        "明天（12月26日）10:00" to "2026-12-26T10:00",
        // A forwarded message: "tomorrow" was another day.
        "明天（12月24日）10:00" to null,
    )

    @Test
    fun weekdaysOnAFriday() = check(
        "周五 21:00 聚餐" to "2026-12-25T21:00",
        "周五聚餐" to "2026-12-25/2026-12-26",
        "本周五 21:00" to "2026-12-25T21:00",
        "下周五 21:00" to "2027-01-01T21:00",
        "下下周五 21:00" to "2027-01-08T21:00",
        "上周五 21:00" to "2026-12-18T21:00",
        "周日下午两点 见" to "2026-12-27T14:00",
        "周一上午9点 例会" to "2026-12-28T09:00",
        "下周一上午9点" to "2026-12-28T09:00",
        // This Wednesday is over, the next one is "下周三".
        "周三 10:00 开会" to null,
        "这周三 10:00" to "2026-12-23T10:00",
        "See you Friday 9 PM" to "2026-12-25T21:00",
        "next Friday 9 PM" to "2027-01-01T21:00",
        "Friday next week, 9 PM" to "2027-01-01T21:00",
        "a week from Friday at 9 PM" to null,
        "Friday after next, 9 PM" to null,
        "last Friday 9 PM" to "2026-12-18T21:00",
    )

    @Test
    fun weekdaysOnOtherDays() {
        check("周一 9:00 例会" to "2026-12-28T09:00", "周日 9:00 跑步" to "2026-12-27T09:00", "下周日 9:00" to "2027-01-03T09:00", now = "2026-12-27T08:00")
        check("next Friday 3pm" to "2026-12-25T15:00", "this Friday 3pm" to "2026-12-18T15:00", "周日 9:00 跑步" to "2026-12-20T09:00", now = "2026-12-14T08:00")
    }

    @Test
    fun twelveOClock() = check(
        "Dec 31 12 am" to "2026-12-31T00:00",
        "Dec 31 12 pm" to "2026-12-31T12:00",
        "Dec 31 12:30 AM" to "2026-12-31T00:30",
        "Dec 31 12:30 PM" to "2026-12-31T12:30",
        "Dec 31, 11 am - 12 pm" to "2026-12-31T11:00/2026-12-31T12:00",
        "Dec 31, 11 pm - 12 am" to "2026-12-31T23:00/2027-01-01T00:00",
        "12月31日中午12点" to "2026-12-31T12:00",
        "12月31日下午12点半" to "2026-12-31T12:30",
        "12月31日凌晨12点" to "2026-12-31T00:00",
        "12月31日0点" to "2026-12-31T00:00",
        "12月31日24:00" to "2027-01-01T00:00",
        "12月31日晚上12点" to "2027-01-01T00:00",
        "今晚0点开抢" to "2026-12-26T00:00",
        // Which of the two midnights?
        "Dec 31, midnight" to "2026-12-31/2027-01-01?",
        "12月31日午夜12点" to "2026-12-31/2027-01-01?",
    )

    @Test
    fun anUnclearHourIsNotGuessed() = check(
        "明天3点开会" to "2026-12-26/2026-12-27?",
        "明天8点" to "2026-12-26/2026-12-27?",
        "明天3:30见" to "2026-12-26/2026-12-27?",
        "明天3时30分" to "2026-12-26T03:30",
        "明天8:30见" to "2026-12-26T08:30",
        "明天下午" to "2026-12-26/2026-12-27?",
        "Dec 31 7:30" to "2026-12-31/2027-01-01?",
        "Dec 31 at 07:30" to "2026-12-31T07:30",
        "12月31日上午15:00" to "2026-12-31/2027-01-01?",
        "明天25:00" to "2026-12-26/2026-12-27",
        "明天15点" to "2026-12-26T15:00",
    )

    @Test
    fun fromUntil() = check(
        "12月31日 19:30-21:30" to "2026-12-31T19:30/2026-12-31T21:30",
        "12月31日 22:00—01:00" to "2026-12-31T22:00/2027-01-01T01:00",
        "12月31日 22:00至次日02:00" to "2026-12-31T22:00/2027-01-01T02:00",
        "明天下午2点到4点半" to "2026-12-26T14:00/2026-12-26T16:30",
        "明天上午10点到2点" to "2026-12-26T10:00/2026-12-26T14:00",
        "明天上午9点到下午5点" to "2026-12-26T09:00/2026-12-26T17:00",
        "今晚10点到明早6点" to "2026-12-25T22:00/2026-12-26T06:00",
        "Dec 31, 7-9 pm" to "2026-12-31T19:00/2026-12-31T21:00",
        "Dec 31, 11:30 - 1 pm" to "2026-12-31T11:30/2026-12-31T13:00",
        "Dec 31, 9:00 AM to 5:30 PM" to "2026-12-31T09:00/2026-12-31T17:30",
        "1月1日至3日" to "2027-01-01/2027-01-04",
        "Jan 1-3" to "2027-01-01/2027-01-04",
        // Opening hours on three days are not one event of 56 hours.
        "1月1日至3日 9:00-17:00" to "2027-01-01/2027-01-04?",
        // An end before the start is a misprint. The start still stands.
        "12月31日 14:00-10:00" to "2026-12-31T14:00",
        "1月5日-1月2日" to null,
    )

    @Test
    fun numbersThatAreNoDate() = check(
        "三点建议" to null, "3号楼501室" to null, "地铁10号线" to null, "第1/3页" to null, "评分 9.5" to null,
        "版本 12.10" to null, "每周一次" to null, "一周三次" to null, "比分 2:1" to null, "3小时" to null,
        "You may 5 times" to null, "农历十二月初八 10:00" to null, "正月初五 10:00" to null, "10-12 岁" to null,
        "周末 10:00" to null, "每月15号 10:00" to null, "明后天" to null,
    )

    @Test
    fun ambiguousNumbers() {
        check("01/02/2027 14:00" to null, "12/31/2026 14:00" to "2026-12-31T14:00", "31/12/2026 14:00" to "2026-12-31T14:00", "31.12.2026 14:00" to "2026-12-31T14:00")
        // The weekday decides: 2 January 2027 is a Saturday, 1 February a Monday.
        check("Sat 01/02/2027 14:00" to "2027-01-02T14:00", "Mon 01/02/2027 14:00" to "2027-02-01T14:00", "1/2 14:00" to null, "1/2 10:00 出发" to "2027-01-02T10:00")
    }

    @Test
    fun otherTimeZones() = check(
        "Dec 31, 8:00 PM PST" to "2027-01-01T12:00",
        "Dec 31, 8 PM - 9 PM ET" to "2027-01-01T09:00/2027-01-01T10:00",
        "Dec 31 14:00 UTC" to "2026-12-31T22:00",
        "2026-12-31T19:30:00Z" to "2027-01-01T03:30",
        "Thu, 31 Dec 2026 14:00:00 +0000" to "2026-12-31T22:00",
        "2026-12-31T14:00:00+09:00" to "2026-12-31T13:00",
        "2026-12-31 09:00:00-12:30:00" to "2026-12-31T09:00/2026-12-31T12:30",
        "Dec 31 14:00 (GMT+1)" to "2026-12-31T21:00",
        "北京时间12月31日20:00" to "2026-12-31T20:00",
        "Thu Dec 31 ⋅ 10:00am – 11:00am (Eastern Standard Time)" to "2026-12-31T23:00/2027-01-01T00:00",
        "Dec 31, 10:00 AM (Greenland Time)" to null,
        // China or Chicago, India or Ireland.
        "Dec 31, 8 PM CST" to null,
        "Dec 31, 8 PM IST" to null,
        "当地时间12月31日20:00" to null,
    )

    @Test
    fun tomorrowInAnOldMessageIsCountedFromThatMessage() {
        assertEquals("2026-12-25T21:00", say(read("昨天 14:20", "明天晚上9点开会").last()))
        assertEquals("2026-12-25T21:00", say(read("发布于 2026-12-24 08:00", "记者获悉，明天21:00将开放").last()))
        assertEquals("2026-12-26T09:00", say(read("昨天 14:20", "好的", "09:12", "明天上午9点开会").last()))
        // The chat says 周一 for last Monday, so 明天 was last Tuesday.
        assertEquals("2026-12-22T09:00", say(read("周一 10:00", "明天上午9点开会").last()))
        // The list shows 昨天 below or above the message it belongs to. Nobody can tell, so nothing is offered.
        assertNull(say(read("王伟", "明天上午9点开会", "昨天").first { it.start != null }))
    }

    @Test
    fun aChatTimeStampIsNoEvent() {
        assertNull(say("周一 09:12"))
        assertNull(say("Wed 9:12 AM"))
        assertEquals("2026-12-28T09:12", say("例会改到了下周一 09:12"))
    }

    @Test
    fun repeats() {
        fun days(s: String) = read(s).first().let { it.days to it.start }
        assertEquals((1..7).toSet() to 480, days("每天早上8点吃药"))
        assertEquals(setOf(1, 3, 5) to 1170, days("每周一、三、五 19:30 瑜伽"))
        assertEquals((1..5).toSet() to 540, days("周一至周五 9:00-18:00"))
        assertEquals(setOf(2, 4) to 1140, days("every Tuesday and Thursday 7 PM"))
        assertEquals(setOf(5) to 1140, days("Fridays 7 PM"))
        assertNull(say("每周五 19:00"))
        assertNull(say("every other Friday 7 PM"))
    }

    @Test
    fun severalInOneLine() {
        val m = read("12月30日 14:00 彩排，12月31日 19:30 首演")
        assertEquals(listOf("2026-12-30T14:00", "2026-12-31T19:30"), m.map(::say))
        val shows = read("12月31日 14:00、19:30 两场")
        assertEquals("2026-12-31T14:00", say(shows[0]))
        assertTrue(shows[1].timeOnly && shows[1].start == 19 * 60 + 30)
        // The hour belongs to the sentence before, not to the date behind it.
        assertNull(say(read("开场19:30，12月31日截止售票").first()))
    }
}
