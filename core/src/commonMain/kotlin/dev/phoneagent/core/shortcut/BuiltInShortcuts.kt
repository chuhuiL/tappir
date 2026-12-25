package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.BlankKind
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Shortcut

/**
 * What is there on the first day: useful to anyone, no account, nothing private. Switches and menus differ from phone to
 * phone, so a route only opens the right page at once and leaves the rest to the model. The way the model went is saved
 * like any other, and from the second run on it needs no model.
 */
object BuiltInShortcuts {
    /** Names and values from the table of direct pages. A phone that doesn't have one simply starts with the model. */
    private object Pages {
        const val TIMER = "时钟/计时器"
        const val TEXT_SIZE = "设置/文字大小"
        const val BATTERY_SAVER = "设置/省电"
        const val DO_NOT_DISTURB = "设置/勿扰"
        const val SOUND = "设置/声音"
    }

    fun all(lang: Lang): List<Shortcut> = if (lang == Lang.Zh) chinese else english

    private val chinese = listOf(
        built("for-parents", "给爸妈用", "👴", Lang.Zh,
            "把文字和图标调到最大，打开粗体文字，把铃声和媒体音量调到最大",
            listOf("文字大小已经是最大", "图标或显示大小已经是最大", "粗体文字是开的", "铃声和媒体音量已经是最大"),
            "字大、图标大、声音大。没有粗体或图标大小的手机会跳过那一项。",
            startingAt(Pages.TEXT_SIZE)),
        built("bedtime", "睡前", "🌙", Lang.Zh,
            "打开勿扰，把屏幕亮度调到最低，定一个{几点}的闹钟，并确认闹钟在勿扰时也会响",
            listOf("勿扰是开的", "屏幕亮度是最低", "有一个{几点}的闹钟，而且是开的"),
            "闹钟时间每次可以改。",
            startingAt(Pages.DO_NOT_DISTURB),
            listOf(Blank("几点", BlankKind.Time, usual = "7:00"))),
        built("meeting", "开会静音", "🤫", Lang.Zh,
            "把手机调成静音，媒体音量也调到零，不要动闹钟音量",
            listOf("手机是静音", "媒体音量是零", "闹钟音量没有变"),
            "闹钟照样会响。散会后点「恢复声音」。",
            startingAt(Pages.SOUND)),
        built("back-to-normal", "恢复声音", "🔔", Lang.Zh,
            "关掉勿扰和静音，把铃声调到一半以上，把屏幕亮度改回自动",
            listOf("勿扰是关的", "手机不是静音", "铃声在一半以上", "自动亮度是开的"),
            "散会或者起床以后用。",
            startingAt(Pages.DO_NOT_DISTURB)),
        built("going-out", "出门", "🚪", Lang.Zh,
            "关掉勿扰，把铃声调到最大，打开蓝牙和定位，再告诉我还剩多少电",
            listOf("勿扰是关的", "铃声是最大", "蓝牙是开的", "定位是开的", "说出了剩余电量"),
            "路上听得见电话，耳机和地图都能用。",
            startingAt(Pages.DO_NOT_DISTURB)),
        built("save-battery", "省电", "🔋", Lang.Zh,
            "打开省电模式，把屏幕亮度调低，把自动锁屏改成三十秒",
            listOf("省电模式是开的", "屏幕亮度调低了", "自动锁屏是三十秒，或者这台手机能选的最短时间"),
            "不会关网络，电话和消息照常。",
            startingAt(Pages.BATTERY_SAVER)),
        built("timer", "倒计时", "⏱️", Lang.Zh,
            "倒计时{多久}",
            listOf("一个{多久}的倒计时正在走"),
            "煮面、敷面膜、午睡。",
            startingAt(Pages.TIMER, "seconds" to "{多久:sec}"),
            listOf(Blank("多久", BlankKind.Number, usual = "5分钟"))),
        built("safe-arrival", "报平安", "🏠", Lang.Zh,
            "给{谁}发短信说{内容}",
            listOf("给{谁}的短信「{内容}」已经发出"),
            "发出去之前会先给你看。",
            blanks = listOf(Blank("谁", BlankKind.Person), Blank("内容", BlankKind.Text, usual = "我到了，放心")),
            risk = Risk.ReachOut),
    )

    private val english = listOf(
        built("for-parents", "For my parents", "👴", Lang.En,
            "Set text and icons to the largest size, turn on bold text, and turn the ringtone and media volume all the way up",
            listOf("Text size is at its largest", "Icon or display size is at its largest", "Bold text is on", "Ringtone and media volume are at their loudest"),
            "Big text, big icons, loud sound. Phones without bold text or icon size skip that part.",
            startingAt(Pages.TEXT_SIZE)),
        built("bedtime", "Bedtime", "🌙", Lang.En,
            "Turn on Do Not Disturb, set the screen brightness to the lowest, set an alarm for {time}, and make sure alarms still ring in Do Not Disturb",
            listOf("Do Not Disturb is on", "Screen brightness is at its lowest", "There is an alarm at {time} and it is on"),
            "You can change the time of the alarm on every run.",
            startingAt(Pages.DO_NOT_DISTURB),
            listOf(Blank("time", BlankKind.Time, usual = "7:00"))),
        built("meeting", "In a meeting", "🤫", Lang.En,
            "Set the phone to silent and the media volume to zero, but leave the alarm volume alone",
            listOf("The phone is silent", "Media volume is zero", "Alarm volume has not changed"),
            "Alarms still ring. Tap “Sound back on” afterwards.",
            startingAt(Pages.SOUND)),
        built("back-to-normal", "Sound back on", "🔔", Lang.En,
            "Turn off Do Not Disturb and silent mode, set the ringtone to at least half, and turn automatic brightness back on",
            listOf("Do Not Disturb is off", "The phone is not silent", "Ringtone volume is at least half", "Automatic brightness is on"),
            "For after the meeting, or the morning.",
            startingAt(Pages.DO_NOT_DISTURB)),
        built("going-out", "Heading out", "🚪", Lang.En,
            "Turn off Do Not Disturb, set the ringtone to the loudest, turn on Bluetooth and location, and tell me how much battery is left",
            listOf("Do Not Disturb is off", "Ringtone volume is at its loudest", "Bluetooth is on", "Location is on", "The remaining battery was reported"),
            "You hear calls on the street, and headphones and maps work.",
            startingAt(Pages.DO_NOT_DISTURB)),
        built("save-battery", "Save battery", "🔋", Lang.En,
            "Turn on battery saver, lower the screen brightness, and set the screen to lock after thirty seconds",
            listOf("Battery saver is on", "Screen brightness is low", "The screen locks after thirty seconds, or the shortest time this phone offers"),
            "It leaves the network on, so calls and messages still arrive.",
            startingAt(Pages.BATTERY_SAVER)),
        built("timer", "Timer", "⏱️", Lang.En,
            "Start a timer for {how long}",
            listOf("A timer for {how long} is running"),
            "Pasta, laundry, a nap.",
            startingAt(Pages.TIMER, "seconds" to "{how long:sec}"),
            listOf(Blank("how long", BlankKind.Number, usual = "5 minutes"))),
        built("safe-arrival", "I'm there", "🏠", Lang.En,
            "Text {who}: {text}",
            listOf("The text “{text}” was sent to {who}"),
            "You see it before it is sent.",
            blanks = listOf(Blank("who", BlankKind.Person), Blank("text", BlankKind.Text, usual = "I got here safely")),
            risk = Risk.ReachOut),
    )

    /** Opens the right page at once, then lets the model do the part that differs from phone to phone. */
    private fun startingAt(page: String, vararg values: Pair<String, String>) =
        Route(Platform.Android, app = "", steps = listOf(RouteStep(PageMark(""), Move.OpenPage(page, mapOf(*values))), RouteStep(PageMark(""), Move.ReadList)))

    private fun built(
        id: String, name: String, icon: String, lang: Lang, sentence: String, goals: List<String>, about: String,
        route: Route? = null, blanks: List<Blank> = emptyList(), risk: Risk = Risk.Edit,
    ) = Shortcut(
        id = "builtin-$id", name = name, icon = icon, sentence = sentence, lang = lang, blanks = blanks, goals = goals,
        routes = listOfNotNull(route), risk = risk, origin = Origin.BuiltIn, about = about,
    )
}
