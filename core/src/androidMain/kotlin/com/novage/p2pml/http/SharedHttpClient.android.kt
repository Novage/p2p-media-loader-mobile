package com.novage.p2pml.http

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import okhttp3.Dispatcher

private const val CONNECT_TIMEOUT_SECONDS = 10L

internal actual fun platformHttpClient(
    readTimeout: Duration,
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient =
    HttpClient(OkHttp) {
        configure()
        engine {
            config {
                connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                readTimeout(readTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
                // The core has its own timeouts, and aborts a request itself.
                writeTimeout(0, TimeUnit.SECONDS)
                callTimeout(0, TimeUnit.SECONDS)
                // OkHttp counts a request until its headers arrive, and an open WebSocket until it
                // closes (trackers are other hosts).
                dispatcher(Dispatcher().apply { maxRequestsPerHost = MAX_REQUESTS_PER_HOST })
            }
        }
    }
