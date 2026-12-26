package com.novage.p2pml.http

import io.ktor.client.request.get
import io.ktor.client.request.header
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

// The production client (SharedHttpClient) and a real local server.
class CookieHostTest {
    @Test
    fun aCookieDoesNotGoToAnotherHost() {
        MockWebServer().use { server ->
            server.start()
            // Two names of the same server: a cookie belongs to a host, not to a port.
            val first = server.url("/a").newBuilder().host("localhost").build()
            val other = server.url("/c").newBuilder().host("127.0.0.1").build()
            // A redirect to the same host keeps the cookie, whatever the case of its name.
            val same = "http://LOCALHOST:${server.port}/b"
            for (location in listOf(same, "$other")) {
                server.enqueue(
                    MockResponse.Builder().code(FOUND).addHeader("Location", location).build()
                )
            }
            server.enqueue(MockResponse())
            runBlocking {
                SharedHttpClient.client.get("$first") {
                    header("Cookie", "session=1")
                    header("X-App", "app")
                }
            }
            val requests = List(server.requestCount) { server.takeRequest() }
            assertEquals(listOf("/a", "/b", "/c"), requests.map { it.url.encodedPath })
            assertEquals(
                listOf("session=1", "session=1", null),
                requests.map { it.headers["Cookie"] },
            )
            assertEquals(listOf("app", "app", "app"), requests.map { it.headers["X-App"] })
        }
    }

    private companion object {
        const val FOUND = 302
    }
}
