package app.tappir.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.tappir.core.contract.Lang
import app.tappir.ui.resources.Res
import app.tappir.ui.resources.app_name
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

/** The screens in a window on a PC, with made-up data and an agent that acts out one task: ./gradlew :ui:run */
fun main() {
    val lang = if (Locale.getDefault().language == "zh") Lang.Zh else Lang.En
    application {
        Window(::exitApplication, rememberWindowState(size = DpSize(430.dp, 900.dp)), title = stringResource(Res.string.app_name)) {
            val scope = rememberCoroutineScope()
            App(remember { FakePorts(lang, stage = scope) })
        }
    }
}
