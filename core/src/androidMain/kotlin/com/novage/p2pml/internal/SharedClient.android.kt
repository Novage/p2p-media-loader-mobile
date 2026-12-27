package com.novage.p2pml.internal

import com.novage.p2pml.http.SharedHttpClient
import io.ktor.client.HttpClient

@InternalP2pmlApi
public actual fun sharedHttpClient(): HttpClient? = SharedHttpClient.withoutRedirects
