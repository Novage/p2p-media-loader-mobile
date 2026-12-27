package com.novage.p2pml.http

import io.ktor.client.HttpClient

// None yet: see KNOWN-ISSUES.md, "No engine on iOS".
internal actual object SharedHttpClient {
    actual val client: HttpClient
        get() = error("No HTTP client")

    actual val withoutRedirects: HttpClient
        get() = client
}
