package dev.phoneagent.ui

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.phoneagent.ui.resources.Res
import dev.phoneagent.ui.resources.app_name
import org.jetbrains.compose.resources.stringResource

@Composable
fun App() {
    MaterialTheme { Text(stringResource(Res.string.app_name), Modifier.safeDrawingPadding()) }
}
