package com.novage.p2pml.http

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.websocket.WebSockets
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The HTTP client of every engine's `fetch` and `WebSocket`: one per process, so that the engines
 * share its connections. See specs/engine.md, "The platform's network clients".
 */
internal object SharedHttpClient {
    // Far above the core's default timeouts (3 s with no bytes, 10 s to the first byte): it ends a
    // read that stalled after the core gave up. On Android a cancel does not stop a blocked read,
    // so without it such a read holds its thread and socket for good. A core timeout set above it
    // is cut to it.
    private val READ_TIMEOUT = 30.seconds

    val client: HttpClient by lazy { newHttpClient(READ_TIMEOUT) }

    /** The local server's: the same client, but a redirect is a response as any other. */
    val withoutRedirects: HttpClient by lazy { client.config { followRedirects = false } }
}

/** A client whose requests fail after [readTimeout] with no bytes. */
internal fun newHttpClient(readTimeout: Duration): HttpClient =
    platformHttpClient(readTimeout) {
        // A response of any status is a response, as fetch gives it.
        expectSuccess = false
        followRedirects = true
        // A redirect to another host does not get the app's cookie, as in a browser.
        install(CookieHost)
        // With no pings, as a browser.
        install(WebSockets)
    }

// Requests at once to one host, as a browser.
internal const val MAX_REQUESTS_PER_HOST = 6

/**
 * Ktor's client over the platform's HTTP client, with [configure] for what is not the platform's.
 */
internal expect fun platformHttpClient(
    readTimeout: Duration,
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient
