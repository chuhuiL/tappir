package app.tappir.core.model

import io.ktor.client.engine.HttpClientEngine

/** NSURLSession watches the network itself. */
internal actual fun lively(): HttpClientEngine? = null
