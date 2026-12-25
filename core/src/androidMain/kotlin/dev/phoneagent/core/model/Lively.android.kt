package dev.phoneagent.core.model

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool

internal actual fun lively(): HttpClientEngine? = OkHttp.create {
    config {
        pingInterval(5, TimeUnit.SECONDS)
        // Steps follow each other quickly. A connection that rests longer than this is only a chance to be a dead one.
        connectionPool(ConnectionPool(2, 30, TimeUnit.SECONDS))
    }
}
