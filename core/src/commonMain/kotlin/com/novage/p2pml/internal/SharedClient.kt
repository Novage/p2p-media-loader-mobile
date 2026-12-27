package com.novage.p2pml.internal

import com.novage.p2pml.http.SharedHttpClient
import io.ktor.client.HttpClient

/**
 * The local server's HTTP client, one per process: it shares the connections of the core's own, and
 * does not follow redirects.
 */
@InternalP2pmlApi public fun sharedHttpClient(): HttpClient = SharedHttpClient.withoutRedirects
