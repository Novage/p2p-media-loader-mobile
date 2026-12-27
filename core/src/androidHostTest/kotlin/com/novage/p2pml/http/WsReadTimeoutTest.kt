package com.novage.p2pml.http

import com.novage.p2pml.testing.TestServer
import com.novage.p2pml.testing.echo
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

// A tracker can be silent for minutes: the read timeout of OkHttp does not count the time between
// frames. A client of its own, with a short timeout.
class WsReadTimeoutTest {
    @Test
    fun aSilentSocketOutlivesTheReadTimeout() {
        val client =
            HttpClient(OkHttp) {
                install(WebSockets)
                engine { config { readTimeout(TIMEOUT_MILLISECONDS, TimeUnit.MILLISECONDS) } }
            }
        TestServer { webSocket { echo() } }
            .use { server ->
                client.use {
                    runBlocking {
                        it.webSocket(server.url("/tracker", "ws")) {
                            delay(SILENCE_MILLISECONDS)
                            send("still")
                            assertEquals("still", (incoming.receive() as Frame.Text).readText())
                        }
                    }
                }
            }
    }

    private companion object {
        const val TIMEOUT_MILLISECONDS = 500L
        const val SILENCE_MILLISECONDS = 3 * TIMEOUT_MILLISECONDS
    }
}
