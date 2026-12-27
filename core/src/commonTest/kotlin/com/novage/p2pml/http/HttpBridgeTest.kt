package com.novage.p2pml.http

import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestServer
import io.ktor.client.HttpClient
import kotlin.concurrent.Volatile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

// HttpBridge over the production client (SharedHttpClient) and a real local server.
class HttpBridgeTest {
    private var answer: suspend Exchange.() -> Unit = { respond() }
    private val server = TestServer { answer() }
    private val engineThread = EventThread()
    private val events = RecordedEvents()

    // A client of a test's own, in place of the shared one; stop() closes it.
    private var ownClient: HttpClient? = null

    private val bridge =
        HttpBridge(
            { ownClient ?: SharedHttpClient.client },
            events,
            onEngine = { engineThread.execute(it) },
        )

    @AfterTest
    fun stop() {
        bridge.close()
        ownClient?.close()
        engineThread.close()
        server.close()
    }

    private fun start(url: String, headers: List<String> = emptyList(), method: String = "GET") =
        engineThread.run {
            bridge.start(1, method, url, headers)
        }

    private suspend fun Exchange.respondSlowly(partBytes: Int) {
        start(OK, listOf("Content-Length" to "$BODY_BYTES"))
        repeat(BODY_BYTES / partBytes) {
            write(ByteArray(partBytes))
            delay(PERIOD)
        }
    }

    @Test
    fun aThrottledBodyArrivesInChunks() {
        answer = { respondSlowly(BODY_BYTES / CHUNKS) }
        start(server.url("/segment"))
        val all = events.all()
        assertEquals("response 200 ${server.url("/segment")}", all.first())
        assertEquals("end", all.last())
        assertTrue(all.count { it.startsWith("data") } > 1, "$all")
        assertEquals(BODY_BYTES, events.bytes)
    }

    @Test
    fun theHeadersOfTheRequestAreSent() {
        answer = { respond("x", PARTIAL_CONTENT) }
        start(server.url("/a"), listOf("Range", "bytes=0-9", "User-Agent", "agent"))
        events.all()
        val request = server.requests.single()
        assertEquals("bytes=0-9", request.headers["Range"])
        assertEquals("agent", request.headers["User-Agent"])
    }

    @Test
    fun aCancelStopsTheEvents() {
        answer = { respondSlowly(SLOW_BYTES) }
        start(server.url("/slow"))
        assertTrue(events.next().startsWith("response"))
        assertTrue(events.next().startsWith("data"))
        engineThread.run { bridge.cancel(1) }
        // At most one chunk that was already on its way, then nothing.
        events.queue.nextOrNull(CANCEL_WAIT)
        assertNull(events.queue.nextOrNull(CANCEL_WAIT))
        assertTrue(events.bytes < BODY_BYTES)
    }

    @Test
    fun aRefusedEventStopsTheRequestWithAFailure() {
        // No event after the refused one: JS never gets a body with a gap.
        for ((refused, expected) in
            listOf(
                "data" to listOf("refused", "fail"),
                "end" to listOf("data 1", "refused", "fail"),
            )) {
            events.refuse = refused
            answer = { respond("x") }
            start(server.url("/segment"))
            assertEquals(listOf("response 200 ${server.url("/segment")}") + expected, events.all())
        }
    }

    @Test
    fun aBodyThatTheNetworkCutsOffIsAFailure() {
        // The end comes while the engine takes a chunk, so the next read finds the channel closed.
        events.dataTime = CUT_WAIT
        // Chunked, and with a length.
        for (framing in
            listOf("Transfer-Encoding" to "chunked", "Content-Length" to "$BODY_BYTES")) {
            answer = {
                start(OK, listOf(framing))
                if (framing.second == "chunked") write("400\r\n".encodeToByteArray())
                write(ByteArray(CUT_BYTES))
                cut()
            }
            start(server.url("/cut"))
            // Not an end: the core would take a truncated body as complete.
            assertEquals("fail", events.all().last(), "$framing")
        }
    }

    @Test
    fun aRedirectIsFollowed() {
        answer = {
            if (request.path == "/a") respond(status = FOUND, headers = listOf("Location" to "/b"))
            else respond("b")
        }
        start(server.url("/a"))
        assertEquals(listOf("response 200 ${server.url("/b")}", "data 1", "end"), events.all())
    }

    @Test
    fun a404IsAResponse() {
        answer = { respond(status = NOT_FOUND) }
        start(server.url("/missing"), method = "HEAD")
        assertEquals(listOf("response 404 ${server.url("/missing")}", "end"), events.all())
    }

    // A CDN signs the query, and reads a "+" in it as a space.
    @Test
    fun theEscapesOfTheUrlStayAsTheyAre() {
        answer = {
            if (request.path == "/moved") {
                respond(status = 302, headers = listOf("Location" to "/b[2]%2B?$SIGNED"))
            } else {
                respond("x")
            }
        }
        start(server.url("/a[1]%2F%2B;1?$SIGNED"))
        events.all()
        start(server.url("/moved"))
        events.all()
        val targets = server.requests.map { it.target.replace("%5B", "[").replace("%5D", "]") }
        assertEquals(listOf("/a[1]%2F%2B;1?$SIGNED", "/moved", "/b[2]%2B?$SIGNED"), targets)
    }

    @Test
    fun aRequestWithNoBytesFailsAfterTheReadTimeout() {
        ownClient = newHttpClient(SHORT_TIMEOUT)
        answer = { awaitCancellation() }
        start(server.url("/silent"))
        assertEquals(listOf("fail"), events.all())
    }

    @Test
    fun aRefusedConnectionIsAFailure() {
        val url = server.url("/a")
        server.close()
        start(url)
        assertEquals(listOf("fail"), events.all())
    }

    private companion object {
        const val BODY_BYTES = 200 * 1024
        val CANCEL_WAIT = 300.milliseconds
        val CUT_WAIT = 100.milliseconds
        const val CHUNKS = 8
        const val CUT_BYTES = 1024
        const val SLOW_BYTES = 1024
        val PERIOD = 20.milliseconds
        const val SIGNED = "ids[]=1&sig=a%2Bb+c%3D&k"
        val SHORT_TIMEOUT = 500.milliseconds
        const val OK = 200
        const val PARTIAL_CONTENT = 206
        const val FOUND = 302
        const val NOT_FOUND = 404
    }
}

// The events of the bridge, as lines such as "data 1024", for the tests to read in order.
private class RecordedEvents : HttpEvents {
    val queue = TestQueue<String>()
    @Volatile var bytes = 0
    // The kind of event that the engine refuses ("data" or "end"), as when it is out of memory.
    @Volatile var refuse: String? = null

    // How long the engine takes for a chunk.
    @Volatile var dataTime = Duration.ZERO

    fun next(): String = queue.next()

    // The events up to an end or a failure.
    fun all(): List<String> {
        val all = mutableListOf<String>()
        do all += next() while (all.last() != "end" && all.last() != "fail")
        return all
    }

    override fun response(
        id: Int,
        status: Int,
        statusText: String,
        url: String,
        headers: List<String>,
    ): Boolean = queue.put("response $status $url")

    override fun data(id: Int, bytes: ByteArray, length: Int): Boolean {
        if (refuse == "data") return refused()
        runBlocking { delay(dataTime) }
        this.bytes += length
        return queue.put("data $length")
    }

    override fun end(id: Int): Boolean = if (refuse == "end") refused() else queue.put("end")

    override fun fail(id: Int, message: String): Boolean = queue.put("fail")

    private fun refused(): Boolean {
        queue.put("refused")
        return false
    }
}
