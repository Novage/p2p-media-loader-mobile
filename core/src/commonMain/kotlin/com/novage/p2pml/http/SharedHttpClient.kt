package com.novage.p2pml.http

import io.ktor.client.HttpClient

/**
 * The HTTP client of every engine's `fetch` and `WebSocket`: one per process, so that the engines
 * share its connections. See specs/engine.md, "The platform's network clients".
 */
internal expect object SharedHttpClient {
    val client: HttpClient

    /** The local server's: the same client, but a redirect is a response as any other. */
    val withoutRedirects: HttpClient
}
