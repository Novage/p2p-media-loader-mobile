package com.novage.p2pml.testing

import io.ktor.http.websocket.websocketServerAccept
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import io.ktor.websocket.Frame
import io.ktor.websocket.RawWebSocket
import io.ktor.websocket.WebSocketSession
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.io.IOException

private const val OK = 200
private const val SWITCHING_PROTOCOLS = 101

/** A request, and what a test needs to answer it. */
class Exchange
internal constructor(
    val request: TestRequest,
    private val input: ByteReadChannel,
    private val output: ByteWriteChannel,
) {
    /** A whole answer, with its length. */
    suspend fun respond(
        body: ByteArray = ByteArray(0),
        status: Int = OK,
        headers: List<Pair<String, String>> = emptyList(),
    ) {
        start(status, headers + ("Content-Length" to "${body.size}"))
        if (request.method != "HEAD") write(body)
    }

    suspend fun respond(
        body: String,
        status: Int = OK,
        headers: List<Pair<String, String>> = emptyList(),
    ) = respond(body.encodeToByteArray(), status, headers)

    /** The start of an answer: nothing is added or checked, and [write] sends the body. */
    suspend fun start(status: Int, headers: List<Pair<String, String>>) {
        val lines = headers.joinToString("") { (name, value) -> "$name: $value\r\n" }
        write("HTTP/1.1 $status Status\r\n$lines\r\n".encodeToByteArray())
    }

    suspend fun write(bytes: ByteArray) {
        output.writeFully(bytes)
        output.flush()
    }

    /** Ends the connection after what is written, also in the middle of a body. */
    fun cut(): Nothing = throw IOException("The test cuts the connection")

    /** Accepts a WebSocket. The connection ends after [talk], which sends the close itself. */
    suspend fun webSocket(
        protocol: String? = null,
        talk: suspend WebSocketSession.() -> Unit,
    ): Nothing {
        val key = checkNotNull(request.headers["Sec-WebSocket-Key"])
        val accept =
            listOf(
                "Upgrade" to "websocket",
                "Connection" to "Upgrade",
                "Sec-WebSocket-Accept" to websocketServerAccept(key),
            )
        start(
            SWITCHING_PROTOCOLS,
            accept + listOfNotNull(protocol?.let { "Sec-WebSocket-Protocol" to it }),
        )
        coroutineScope {
            RawWebSocket(input, output, masking = false, coroutineContext = coroutineContext)
                .apply {
                    talk()
                    flush()
                }
            coroutineContext.job.cancelChildren()
        }
        cut()
    }
}

/** Sends each message back, and answers the client's close, as a tracker does. */
suspend fun WebSocketSession.echo() {
    for (frame in incoming) {
        when (frame) {
            is Frame.Ping -> send(Frame.Pong(frame.data))
            is Frame.Pong -> Unit
            else -> send(frame)
        }
        if (frame is Frame.Close) break
    }
}
