package com.novage.p2pml.http

import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestServer
import com.novage.p2pml.testing.echo
import io.ktor.client.HttpClient
import io.ktor.websocket.CloseReason
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlin.concurrent.Volatile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

// WsBridge over the production client (SharedHttpClient) and a real local server.
// One test for each rule of the bridge.
@Suppress("TooManyFunctions")
class WsBridgeTest {
    private var answer: suspend Exchange.() -> Unit = { webSocket { echo() } }
    private val server = TestServer { answer() }
    private val engineThread = EventThread()
    private val events = RecordedWsEvents()

    // A client of a test's own, in place of the shared one; stop() closes it.
    private var ownClient: HttpClient? = null

    private val bridge by lazy {
        WsBridge(
            { ownClient ?: SharedHttpClient.client },
            "test-agent",
            events,
            onEngine = { engineThread.execute(it) },
        )
    }

    @AfterTest
    fun stop() {
        bridge.close()
        ownClient?.close()
        engineThread.close()
        server.close()
    }

    private fun url() = server.url("/tracker", "ws")

    private fun open(protocols: List<String> = emptyList()) = engineThread.run {
        bridge.open(1, url(), protocols)
    }

    @Test
    fun textAndBinaryAreEchoedThenTheClientCloses() {
        open()
        assertEquals("open |", events.next())
        engineThread.run {
            bridge.send(1, false, "h\u00e9 \uD83D\uDE00".encodeToByteArray())
            bridge.send(1, true, byteArrayOf(1, 2))
        }
        assertEquals("text h\u00e9 \uD83D\uDE00", events.next())
        assertEquals("binary 01 02", events.next())
        engineThread.run { bridge.close(1, CLOSE_CODE, "bye".encodeToByteArray()) }
        assertEquals("close $CLOSE_CODE bye clean", events.next())
    }

    @Test
    fun theClientsCloseWithNoCodeSends1000() {
        open()
        events.next()
        engineThread.run { bridge.close(1, -1, ByteArray(0)) }
        assertEquals("close 1000  clean", events.next())
    }

    // The server's close, and the client's answer to it.
    private suspend fun WebSocketSession.closeAndWait() {
        close(CloseReason(CLOSE_CODE.toShort(), "done"))
        incoming.receiveCatching()
    }

    @Test
    fun theServerCloses() {
        answer = {
            webSocket {
                send("hi")
                closeAndWait()
            }
        }
        open()
        assertEquals(listOf("open |", "text hi", "close $CLOSE_CODE done clean"), events.all())
    }

    @Test
    fun aRefusedCleanCloseIsAFailedClose() {
        events.refuse = "clean"
        answer = { webSocket { closeAndWait() } }
        open()
        // Not nothing: JS would wait for a close for good.
        assertEquals(listOf("open |", "refused", "close 1006  failed"), events.all())
    }

    @Test
    fun theHandshakeSendsTheUserAgentAndTheSubprotocols() {
        answer = { webSocket("chat") { echo() } }
        open(listOf("chat", "other"))
        assertEquals("open chat|", events.next())
        val request = server.requests.single()
        assertEquals("test-agent", request.headers["User-Agent"])
        assertEquals("chat, other", request.headers["Sec-WebSocket-Protocol"])
    }

    @Test
    fun aRefusedConnectionIsAFailedClose() {
        val url = url()
        server.close()
        engineThread.run { bridge.open(1, url, emptyList()) }
        assertEquals(listOf("close 1006  failed"), events.all())
    }

    @Test
    fun aDroppedConnectionIsAFailedClose() {
        // The server drops the connection at the first message, so that the open comes first.
        answer = { webSocket { incoming.receive() } }
        open()
        assertEquals("open |", events.next())
        engineThread.run { bridge.send(1, false, "x".encodeToByteArray()) }
        assertEquals("close 1006  failed", events.next())
    }

    @Test
    fun aRefusedEventClosesTheSocketWithAFailure() {
        events.refuse = "text"
        answer = {
            webSocket {
                send("a")
                send("b")
                echo()
            }
        }
        open()
        // No message after the refused one: JS never misses a message and goes on.
        assertEquals(listOf("open |", "refused", "close 1006  failed"), events.all())
    }

    @Test
    fun aCancelClosesTheSocketAndStopsTheEvents() {
        val serverSaw = TestQueue<String>()
        answer = {
            try {
                webSocket { echo() }
            } finally {
                serverSaw.put("the end")
            }
        }
        open()
        events.next()
        engineThread.run {
            bridge.send(1, false, "x".encodeToByteArray())
            bridge.cancel(1)
        }
        serverSaw.next()
        // At most the echo that was already on its way, then nothing.
        events.queue.nextOrNull(WAIT)
        assertNull(events.queue.nextOrNull(WAIT))
    }

    // A tracker can be silent for minutes: the read timeout does not count the time between frames.
    @Test
    fun aSilentSocketOutlivesTheReadTimeout() {
        ownClient = newHttpClient(SHORT_TIMEOUT)
        open()
        events.next()
        assertNull(events.queue.nextOrNull(SHORT_TIMEOUT * 3))
        engineThread.run { bridge.send(1, false, "still".encodeToByteArray()) }
        assertEquals("text still", events.next())
    }

    private companion object {
        const val CLOSE_CODE = 4000
        val SHORT_TIMEOUT = 500.milliseconds
        val WAIT = 300.milliseconds
    }
}

// The events of the bridge, as lines such as "text hi", for the tests to read in order.
private class RecordedWsEvents : WsEvents {
    val queue = TestQueue<String>()
    // The kind of event that the engine refuses ("text", or "clean" for a clean close), as when it
    // is out of memory.
    @Volatile var refuse: String? = null

    fun next(): String = queue.next()

    // The events up to a close.
    fun all(): List<String> {
        val all = mutableListOf<String>()
        do all += next() while (!all.last().startsWith("close"))
        return all
    }

    override fun open(id: Int, protocol: String, extensions: String): Boolean =
        queue.put("open $protocol|$extensions")

    override fun message(id: Int, binary: Boolean, bytes: ByteArray): Boolean {
        val kind = if (binary) "binary" else "text"
        if (kind == refuse) {
            queue.put("refused")
            return false
        }
        val text =
            if (binary) bytes.joinToString(" ") { it.toUByte().toString(HEX).padStart(2, '0') }
            else bytes.decodeToString()
        return queue.put("$kind $text")
    }

    override fun close(
        id: Int,
        code: Int,
        reason: ByteArray,
        wasClean: Boolean,
        failed: Boolean,
    ): Boolean {
        val how = if (failed) "failed" else if (wasClean) "clean" else "not clean"
        if (refuse == how) {
            queue.put("refused")
            return false
        }
        return queue.put("close $code ${reason.decodeToString()} $how")
    }

    private companion object {
        const val HEX = 16
    }
}
