package dev.phoneagent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.phoneagent.core.contract.Lang
import platform.Foundation.NSUserDefaults

@Composable
actual fun Language(lang: Lang, content: @Composable () -> Unit) {
    // The way Apple's own per-app language setting works. It holds for this app only and survives a restart.
    remember(lang) { NSUserDefaults.standardUserDefaults.setObject(listOf(if (lang == Lang.Zh) "zh-Hans" else "en"), "AppleLanguages") }
    content()
}
