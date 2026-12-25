package dev.phoneagent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.phoneagent.core.contract.Lang
import platform.Foundation.NSUserDefaults

@Composable
actual fun Language(lang: Lang, chosen: Boolean, content: @Composable () -> Unit) {
    // The way Apple's own per-app language setting works. It holds for this app only and survives a restart. So it is
    // taken away again when the owner wants to follow the phone, but only if it came from here and not from iOS Settings.
    remember(lang, chosen) {
        val defaults = NSUserDefaults.standardUserDefaults
        if (chosen) {
            defaults.setObject(listOf(if (lang == Lang.Zh) "zh-Hans" else "en"), LANGUAGES)
            defaults.setBool(true, SET_HERE)
        } else if (defaults.boolForKey(SET_HERE)) {
            defaults.removeObjectForKey(LANGUAGES)
            defaults.removeObjectForKey(SET_HERE)
        }
    }
    content()
}

private const val LANGUAGES = "AppleLanguages"
private const val SET_HERE = "languageChosenInApp"
