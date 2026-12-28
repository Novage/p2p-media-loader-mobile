package com.novage.p2pml.internal

import com.novage.p2pml.core.ioDispatcher
import com.novage.p2pml.http.SharedHttpClient
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher

/**
 * The local server's HTTP client, one per process: it shares the connections of the core's own, and
 * does not follow redirects.
 */
@InternalP2pmlApi public fun sharedHttpClient(): HttpClient = SharedHttpClient.withoutRedirects

/** The dispatcher for background work that can block. Take a limited view of it. */
@InternalP2pmlApi public fun sharedIoDispatcher(): CoroutineDispatcher = ioDispatcher
