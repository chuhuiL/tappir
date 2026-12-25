package app.tappir.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.tappir.core.contract.Lang
import java.util.Locale

@Composable
actual fun Language(lang: Lang, chosen: Boolean, content: @Composable () -> Unit) {
    remember(lang) { Locale.setDefault(Locale.forLanguageTag(lang.tag)) }
    content()
}
