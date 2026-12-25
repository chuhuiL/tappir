package dev.phoneagent.app

import dev.phoneagent.core.contract.Lang

/** What a newcomer to an app has to be told. At most five short lines each, shown to the model while the app is in front. */
object AppHints {
    fun of(app: String, lang: Lang): List<String> = HINTS[app].orEmpty().map { (zh, en) -> if (lang == Lang.Zh) zh else en }

    private val HINTS = mapOf(
        "com.android.settings" to listOf(
            // Seen on Android 16: Do Not Disturb > Turn on now.
            "有的按钮只在图里、不在列表里，点了也没反应：安卓不让别的应用按它。勿扰、省电、手电筒这类开关改用 open_page「系统/快捷开关」。" to
                "A button that is in the picture but not in the list can't be pressed by another app. For Do Not Disturb, battery saver or the torch use open_page \"系统/快捷开关\" instead.",
        ),
    )
}
