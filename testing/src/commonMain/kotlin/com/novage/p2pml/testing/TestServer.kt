package com.novage.p2pml.testing

import io.ktor.http.Headers
import io.ktor.http.cio.CIOHeaders
import io.ktor.http.cio.parseRequest
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.network.sockets.port
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException

/** A request that a [TestServer] got; [target] is the path and the query, as they came. */
class TestRequest(val method: String, val target: String, val headers: Headers) {
    val path
        get() = target.substringBefore('?')
}

/**
 * An HTTP and WebSocket server on 127.0.0.1, on each platform. [answer] writes the answer to each
 * request, and can wait, or break the rules of HTTP. An exception of it that is not an
 * `IOException` is a mistake in the test, and is not caught.
 */
class TestServer(private val answer: suspend Exchange.() -> Unit) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob())
    private val selector = SelectorManager()
    private val socket: ServerSocket = runBlocking {
        aSocket(selector).tcp().bind(InetSocketAddress(HOST, 0))
    }
    private val received = MutableStateFlow(emptyList<TestRequest>())

    val port = socket.port

    /** The requests until now, in the order in which they came. */
    val requests: List<TestRequest>
        get() = received.value

    /** Waits for a request of [path], also one that came before. */
    suspend fun awaitRequest(path: String) {
        received.first { requests -> requests.any { it.path == path } }
    }

    init {
        scope.launch {
            while (true) {
                val client = socket.accept()
                launch { client.use { serve(it) } }
            }
        }
    }

    fun url(path: String, scheme: String = "http", host: String = HOST) =
        "$scheme://$host:$port$path"

    private suspend fun serve(client: Socket) {
        val input = client.openReadChannel()
        val output = client.openWriteChannel()
        try {
            while (true) {
                val request =
                    parseRequest(input)?.use {
                        // A copy: the parser's own does not outlive the request.
                        val headers = Headers.build { appendAll(CIOHeaders(it.headers)) }
                        TestRequest(it.method.value, it.uri.toString(), headers)
                    } ?: break
                received.update { it + request }
                Exchange(request, input, output).answer()
            }
        } catch (_: IOException) {
            // The client left, or the answer ends the connection.
        } finally {
            output.flushAndClose()
        }
    }

    /** Ends every connection too. */
    override fun close() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        socket.close()
        selector.close()
    }

    private companion object {
        const val HOST = "127.0.0.1"
    }
}
