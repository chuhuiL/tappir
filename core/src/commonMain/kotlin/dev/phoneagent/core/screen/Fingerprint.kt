package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Role

/** The same page in the same state gives the same text, on every look. [now] is the phone's time in seconds of the day. */
internal fun fingerprint(app: String, dialogOpen: Boolean, elements: List<Element>, now: Int): String {
    var hash = -3750763034362895579L // FNV-1a, 64 bit
    fun add(s: String) {
        for (c in s) hash = (hash xor c.code.toLong()) * 1099511628211L
        hash = (hash xor 0x1F) * 1099511628211L
    }
    add(app)
    add(dialogOpen.toString())
    for (e in elements) {
        add("${e.role}${e.number > 0}${e.on}${e.selected}")
        add(steady(e, now))
        add(if (isTime(e.content) && e.role == Role.Slider) "#" else e.content)
    }
    return hash.toULong().toString(16).padStart(16, '0')
}

/** The text without the parts that change by themselves: clocks, countdowns, and search hints that take turns. */
internal fun steady(e: Element, now: Int): String = when {
    e.role == Role.Input && e.text == clean(e.hint) -> "#"
    e.number == 0 -> e.text.split(SEP).joinToString(SEP) { if (isTime(it)) "#" else if (RELATIVE.containsMatchIn(it)) it.replace(NUMBER, "#") else it.replace(SECONDS, "#") }
    // The time of an alarm counts. Only a text that shows the present time is a clock.
    else -> e.text.split(SEP).joinToString(SEP) { part ->
        val t = timeOf(part)
        when {
            t != null && isClock(t, now) -> "#"
            e.role != Role.Item && COUNTDOWN.containsMatchIn(part) -> part.replace(NUMBER, "#")
            else -> part
        }
    }
}

/** A clock shows the minute that has begun, give or take a slow page. 12:01 at 12:00:30 is a time that someone set. */
internal fun isClock(time: Int, now: Int): Boolean = (now - time + 5).mod(DAY) <= 70

private const val DAY = 24 * 3600
internal val NUMBER = Regex("""\d+""")

// The repeats have limits: without them a page with some thousand digits would keep the phone busy for hours.
internal val SECONDS = Regex("""\d{1,6}\s?(秒|s\b|sec\b|seconds?\b)""", RegexOption.IGNORE_CASE)
internal val RELATIVE = Regex("""\d{1,6}\s?(秒|分钟|小时|天)(钟)?(前|后)|剩余|还剩|响铃|\d{1,6}\s?[a-z]{1,10} (ago|left|from now)\b""", RegexOption.IGNORE_CASE)
private val COUNTDOWN = Regex("""^(跳过|重新(发送|获取)|获取验证码|关闭|skip|close|resend).{0,40}\d|^\d{1,6}\s?s?\s?(跳过|后|关闭|skip|close)""", RegexOption.IGNORE_CASE)
