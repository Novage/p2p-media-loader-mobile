package com.novage.p2pml.http

import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TestServer
import io.ktor.client.request.get
import io.ktor.client.request.header
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

// The production client (SharedHttpClient) and a real local server.
class CookieHostTest {
    private suspend fun Exchange.redirect(url: String) =
        respond(status = FOUND, headers = listOf("Location" to url))

    @Test
    fun aCookieDoesNotGoToAnotherHost() {
        // Two names of the same server: a cookie belongs to a host, not to a port. A redirect to
        // the same host keeps the cookie, whatever the case of its name.
        val server = TestServer {
            val port = request.headers["Host"]?.substringAfter(':')
            when (request.path) {
                "/a" -> redirect("http://LOCALHOST:$port/b")
                "/b" -> redirect("http://127.0.0.1:$port/c")
                else -> respond()
            }
        }
        server.use { _ ->
            runBlocking {
                SharedHttpClient.client.get(server.url("/a", host = "localhost")) {
                    header("Cookie", "session=1")
                    header("X-App", "app")
                }
            }
            val requests = server.requests
            assertEquals(listOf("/a", "/b", "/c"), requests.map { it.path })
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
