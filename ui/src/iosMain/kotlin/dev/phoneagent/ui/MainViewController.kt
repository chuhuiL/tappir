package dev.phoneagent.ui

import androidx.compose.ui.window.ComposeUIViewController
import dev.phoneagent.core.contract.AppPorts
import platform.UIKit.UIViewController

/** Swift builds the ports once, together with one [PastTasks], and keeps both as long as the app lives. */
fun mainViewController(ports: AppPorts, past: PastTasks): UIViewController = ComposeUIViewController { App(ports, past) }
