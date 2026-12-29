package com.novage.p2pml.proxy

import com.novage.p2pml.testing.TestConnection
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.requestOf
import io.ktor.http.Headers
import io.ktor.http.Url
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** The rules of a port with a secret, for connections of this process and of others. */
@Suppress("InjectDispatcher")
class LocalServerTest {
    private var isOwn = false
    private val requests = TestQueue<Headers>()
    private val server =
        LocalServer(SecretCheck { _, _, _ -> isOwn }, Dispatchers.Default, {}) { request, answer ->
            requests.put(request.headers)
            answer.send(204)
        }
    private val local = Url(runBlocking { server.localOf("http://a.example") })
    private val withSecret = basic(local.credentials())

    @AfterTest fun close() = server.close()

    private fun TestConnection.ask(headers: Map<String, String> = emptyMap()): Int {
        write(requestOf(local.port, "GET /a", headers))
        return readHead().status
    }

    private fun withConnections(count: Int, test: (List<TestConnection>) -> Unit) {
        val connections = List(count) { TestConnection(local.port) }
        try {
            test(connections)
        } finally {
            connections.forEach { it.close() }
        }
    }

    @Test
    fun aConnectionOfTheAppNeedsNoSecret() {
        isOwn = true
        // More of them than a port keeps of the others.
        withConnections(17) { players ->
            for (player in players) assertEquals(204, player.ask(basic("x:y")))
        }
        assertNull(requests.next()["Authorization"])
        isOwn = false
        TestConnection(local.port).use { assertEquals(401, it.ask()) }
    }

    @Test
    fun aConnectionCannotAskWithoutTheSecretForever() {
        TestConnection(local.port).use { stranger ->
            assertEquals(401, stranger.ask())
            // A request with the secret does not count, and one without it can still come.
            assertEquals(204, stranger.ask(withSecret))
            repeat(7) { assertEquals(401, stranger.ask()) }
            assertEquals(0, stranger.readRest().size)
        }
    }

    @Test
    fun connectionsWithNoSecretDoNotStopThePlayer() {
        TestConnection(local.port).use { player ->
            assertEquals(204, player.ask(withSecret))
            withConnections(17) { others ->
                // A new one closed the oldest one, but not the player's.
                assertEquals(0, others.first().readRest().size)
                assertEquals(204, others.last().ask(withSecret))
                player.write(requestOf(local.port, "GET /a", withSecret + CLOSE))
                assertContains(player.readRest().decodeToString(), "HTTP/1.1 204")
            }
        }
    }
}
