package app.tappir.ui

import androidx.compose.runtime.Composable
import app.tappir.core.contract.Lang

/**
 * Shows [content] in the owner's language. [chosen] is false when it only follows the phone. The resources library follows the language of the process and has no
 * switch of its own, so each platform sets that first. [AppTheme] puts it above [LocalLang], whose change makes
 * every text inside read its string again.
 */
@Composable
expect fun Language(lang: Lang, chosen: Boolean, content: @Composable () -> Unit)

internal val Lang.tag: String get() = if (this == Lang.Zh) "zh-CN" else "en-US"
