package dev.phoneagent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import dev.phoneagent.core.contract.Lang
import java.util.Locale

@Composable
actual fun Language(lang: Lang, chosen: Boolean, content: @Composable () -> Unit) {
    // Android puts its own language back on every configuration change, so this runs again then.
    val configuration = LocalConfiguration.current
    remember(lang, configuration) { Locale.setDefault(Locale.forLanguageTag(lang.tag)) }
    content()
}
