package dev.phoneagent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.phoneagent.core.contract.Lang
import java.util.Locale

@Composable
actual fun Language(lang: Lang, chosen: Boolean, content: @Composable () -> Unit) {
    remember(lang) { Locale.setDefault(Locale.forLanguageTag(lang.tag)) }
    content()
}
