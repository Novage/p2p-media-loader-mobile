package com.novage.p2pml.internal

import io.ktor.client.HttpClient

/**
 * The local server's HTTP client, one per process: it shares the connections of the core's own, and
 * does not follow redirects. Null when the platform has none (iOS: see KNOWN-ISSUES.md).
 */
@InternalP2pmlApi public expect fun sharedHttpClient(): HttpClient?
