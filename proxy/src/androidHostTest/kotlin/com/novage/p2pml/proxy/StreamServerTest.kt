package com.novage.p2pml.proxy

import com.novage.p2pml.core.HttpRequest
import com.novage.p2pml.core.HttpRequestSetup
import com.novage.p2pml.core.HttpRequestSetupContext
import com.novage.p2pml.core.RequestByteRange
import com.novage.p2pml.internal.sharedHttpClient
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.Buffer

// Real sockets: a player, the local server, and two origins. The numbers are HTTP statuses.
@Suppress("TooManyFunctions", "MagicNumber")
class StreamServerTest {
    private val responses = HashMap<String, MockResponse>()
    private val a = newOrigin()
    private val b = newOrigin()
    private val aUrl = "http://127.0.0.1:${a.port}"
    private val bUrl = "http://127.0.0.1:${b.port}"

    // What the core gets, and the segments that it has.
    private val playlists = CopyOnWriteArrayList<List<String?>>()
    private var segment: suspend (LocalRequest, LocalResponse) -> Boolean = { _, _ -> false }
    private val core =
        object : StreamCore {
            override suspend fun takePlaylist(url: String, requestedUrl: String?, text: String) {
                playlists += listOf(url, requestedUrl, text)
            }

            override suspend fun answerSegment(request: LocalRequest, response: LocalResponse) =
                segment(request, response)
        }

    private val warnings = CopyOnWriteArrayList<String>()
    private var setup: HttpRequestSetup? = null
    private var isOwn = true
    private var server: StreamServer? = null

    private fun newOrigin() =
        MockWebServer().apply {
            dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) =
                        responses[request.target.substringBefore('?')]
                            ?: MockResponse.Builder().code(404).body("none").build()
                }
            start()
        }

    @AfterTest
    fun close() {
        server?.close()
        a.close()
        b.close()
    }

    private fun answer(
        path: String,
        body: String = "",
        build: MockResponse.Builder.() -> Unit = {},
    ) {
        responses[path] = MockResponse.Builder().body(body).apply(build).build()
    }

    private fun open(url: String): String {
        val opened =
            StreamServer(
                assertNotNull(httpUrlOf(url)),
                Origin(assertNotNull(sharedHttpClient())) { setup },
                core,
                { _, _, _ -> isOwn },
                @Suppress("InjectDispatcher") Dispatchers.IO,
                warnings::add,
            )
        server = opened
        return runBlocking { opened.open() }
    }

    private class Got(
        val status: Int,
        val headers: Map<String?, List<String>>,
        val body: ByteArray,
    ) {
        val text
            get() = body.decodeToString()

        operator fun get(name: String) =
            headers.entries.find { it.key.equals(name, ignoreCase = true) }?.value?.single()
    }

    // As a player: with no redirect followed, unless the test follows it.
    private fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        method: String = "GET",
    ): Got {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.readTimeout = TIMEOUT_MS
        headers.forEach(connection::setRequestProperty)
        val status = connection.responseCode
        val body =
            (if (status >= 400) connection.errorStream else connection.inputStream)?.readBytes()
        return Got(status, connection.headerFields, body ?: ByteArray(0))
    }

    @Test
    fun aStreamOfTwoOriginsStaysOnTheServer() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n$bUrl/hd/index.m3u8?t=1\n"
        val media = "#EXTM3U\n#EXTINF:4,\n1.ts\n#EXTINF:4,\n$aUrl/2.ts\n"
        answer("/master.m3u8", master) {
            addHeader("Content-Type", "application/x-mpegURL")
            addHeader("ETag", "\"1\"")
            addHeader("Cache-Control", "max-age=60")
        }
        answer("/hd/index.m3u8", media)
        answer("/hd/1.ts", "one")
        answer("/2.ts", "two")

        val local = open("$aUrl/master.m3u8?token=x")
        assertTrue(local.endsWith("/master.m3u8?token=x"), local)
        val given = get(local, mapOf("Range" to "bytes=0-", "If-None-Match" to "\"1\""))
        assertEquals(200, given.status)
        assertEquals("application/x-mpegURL", given["Content-Type"])
        assertEquals("no-store", given["Cache-Control"])
        assertNull(given["ETag"])
        val variant = given.text.lines()[2]
        assertEquals(master.replace("$bUrl/hd/index.m3u8?t=1", variant), given.text)
        assertTrue(variant.endsWith("/hd/index.m3u8?t=1") && !variant.startsWith(bUrl), variant)
        val asked = a.takeRequest()
        assertNull(asked.headers["Range"])
        assertNull(asked.headers["If-None-Match"])

        // A refresh of low-latency HLS: the origin gets its parameter, and the core does not.
        val lines = get("$variant&_HLS_msn=5").text.lines()
        assertEquals("/hd/index.m3u8?t=1&_HLS_msn=5", b.takeRequest().target)
        assertEquals("one", get(URL(URL(variant), lines[2]).toString()).text)
        assertEquals("two", get(lines[4]).text)
        assertEquals(
            listOf<List<String?>>(
                listOf("$aUrl/master.m3u8?token=x", null, master),
                listOf("$bUrl/hd/index.m3u8?t=1", null, media),
            ),
            playlists.toList(),
        )
    }

    @Test
    fun aRequestThatTheCoreDoesNotTakeIsTheOriginsOwn() {
        val local = open("$aUrl/master.m3u8").substringBefore("/master")
        answer("/init.mp4", "0123") {
            code(206)
            addHeader("Content-Range", "bytes 0-3/9")
            addHeader("ETag", "\"1\"")
            addHeader("Set-Cookie", "a=b")
            addHeader("Access-Control-Allow-Origin", "*")
            addHeader("Connection", "X-Hop")
            addHeader("X-Hop", "1")
        }
        val sent =
            mapOf(
                "Range" to "bytes=0-3",
                "Cookie" to "c=d",
                "Referer" to "https://app",
                "Content-Type" to "text/plain",
                "X-App" to "1",
            )
        val part = get("$local/init.mp4?a=b&c", sent)
        assertEquals(206, part.status)
        assertEquals("0123", part.text)
        assertEquals("bytes 0-3/9", part["Content-Range"])
        assertEquals("\"1\"", part["ETag"])
        assertEquals("sandbox", part["Content-Security-Policy"])
        for (name in listOf("Set-Cookie", "Access-Control-Allow-Origin", "X-Hop")) {
            assertNull(part[name], name)
        }
        val request = a.takeRequest()
        assertEquals("/init.mp4?a=b&c", request.target)
        assertEquals("bytes=0-3", request.headers["Range"])
        assertEquals("https://app", request.headers["Referer"])
        assertEquals("1", request.headers["X-App"])
        assertNull(request.headers["Content-Type"])
        assertEquals("identity", request.headers["Accept-Encoding"])
        assertEquals("127.0.0.1:${a.port}", request.headers["Host"])
        assertNull(request.headers["Cookie"])
        assertTrue(playlists.isEmpty())

        answer("/size") { setHeader("Content-Length", "4") }
        val head = get("$local/size", method = "HEAD")
        assertEquals("4", head["Content-Length"])
        assertEquals("HEAD", a.takeRequest().method)

        assertEquals("none", get("$local/missing").also { assertEquals(404, it.status) }.text)

        answer("/zipped", "") {
            addHeader("Content-Encoding", "gzip")
            body(Buffer().writeUtf8("as sent"))
        }
        val zipped = get("$local/zipped", mapOf("Accept-Encoding" to "gzip"))
        assertEquals("gzip", zipped["Content-Encoding"])
        assertEquals("as sent", zipped.text)

        responses["/chunks"] = MockResponse.Builder().chunkedBody("in chunks", 2).build()
        assertEquals("in chunks", get("$local/chunks").text)
        answer("/unchanged") {
            code(304)
            removeHeader("Content-Length")
        }
        assertEquals(304, get("$local/unchanged").status)
        // With a body, the next answer would be wrong.
        assertEquals("in chunks", get("$local/chunks").text)
    }

    @Test
    fun aRedirectGoesToThePlayerAndTheCoreKnowsTheFirstUrl() {
        answer("/live/master.m3u8") {
            code(301)
            addHeader("Location", "../cdn/master.m3u8?u=1")
            addHeader("Cache-Control", "max-age=60")
        }
        answer("/cdn/master.m3u8") {
            code(307)
            addHeader("Location", "$bUrl/master.m3u8")
        }
        answer("/master.m3u8", "#EXTM3U\n")
        answer("/1.ts") {
            code(302)
            addHeader("Location", "/2.ts")
        }
        val local = open("$aUrl/live/master.m3u8")
        val first = get("$local?_HLS_msn=5")
        assertEquals(302, first.status)
        assertEquals("no-store", first["Cache-Control"])
        val port = local.substringBefore("/live")
        assertEquals("$port/cdn/master.m3u8?u=1", first["Location"])
        val second = assertNotNull(get("$port/cdn/master.m3u8?u=1")["Location"])
        assertTrue(!second.startsWith(port) && !second.startsWith(bUrl), second)
        assertEquals("#EXTM3U\n", get(second).text)
        assertEquals(
            listOf<List<String?>>(
                listOf("$bUrl/master.m3u8", "$aUrl/live/master.m3u8", "#EXTM3U\n")
            ),
            playlists.toList(),
        )
        assertEquals("$port/2.ts", get("$port/1.ts")["Location"])
    }

    @Test
    fun theAppSetsUpEachRequest() {
        val contexts = CopyOnWriteArrayList<HttpRequestSetupContext>()
        setup = HttpRequestSetup { context ->
            contexts += context
            check(!context.segmentUrl.endsWith("/fails")) { "no token" }
            HttpRequest(
                context.segmentUrl.replace(aUrl, bUrl) + "?signed",
                mapOf("X-Token" to "t", "User-Agent" to "app"),
            )
        }
        answer("/master.m3u8", "#EXTM3U\n")
        answer("/moved") {
            code(302)
            addHeader("Location", "next")
        }
        val local = open("$aUrl/master.m3u8")
        assertEquals("#EXTM3U\n", get(local, mapOf("User-Agent" to "player")).text)
        val request = b.takeRequest()
        assertEquals("/master.m3u8?signed", request.target)
        assertEquals("t", request.headers["X-Token"])
        assertEquals(listOf("app"), request.headers.values("User-Agent"))
        // The core knows the player's URL, not the signed one.
        assertEquals("$aUrl/master.m3u8", playlists.single().first())

        val port = local.substringBefore("/master")
        get("$port/a.key", mapOf("Range" to "bytes=5-"))
        assertEquals(
            HttpRequestSetupContext("$aUrl/a.key", null, RequestByteRange(5, null)),
            contexts.last(),
        )
        // A relative redirect of the host that the app chose.
        val moved = assertNotNull(get("$port/moved")["Location"])
        assertTrue(moved.endsWith("/next") && !moved.startsWith("$port/"), moved)
        assertEquals(502, get("$port/fails").status)
        assertTrue(warnings.single().endsWith("no token"), warnings.single())
        assertEquals(0, a.requestCount)
    }

    @Test
    fun whatIsNotAPlaylistPassesAsItIs() {
        answer("/manifest", "<MPD>$bUrl</MPD>") { addHeader("ETag", "\"1\"") }
        val local = open("$aUrl/manifest")
        val mpd = get(local)
        assertEquals("<MPD>$bUrl</MPD>", mpd.text)
        assertEquals("\"1\"", mpd["ETag"])
        answer("/manifest", "#EXTM3U\n$bUrl/a.ts") { code(503) }
        val error = get(local)
        assertEquals(503, error.status)
        assertEquals("#EXTM3U\n$bUrl/a.ts", error.text)
        assertTrue(playlists.isEmpty())
    }

    @Test
    fun aBodyThatBreaksOffIsNotWhole() {
        val local = open("$aUrl/master.m3u8").substringBefore("/master")
        val long = "x".repeat(LONG)
        answer("/length", long) { onResponseBody(SocketEffect.CloseSocket()) }
        assertBreaksOff("$local/length")
        responses["/chunked"] =
            MockResponse.Builder()
                .chunkedBody(long, 1000)
                .onResponseBody(SocketEffect.CloseSocket())
                .build()
        assertBreaksOff("$local/chunked")
        a.close()
        assertEquals(502, get("$local/gone").status)
    }

    // The player has the start of the body, and sees at once that the rest does not come.
    private fun assertBreaksOff(url: String) {
        val body = URL(url).openConnection().apply { readTimeout = TIMEOUT_MS }.getInputStream()
        assertEquals('x'.code, body.read())
        val error = assertFailsWith<IOException> { body.readBytes() }
        assertTrue(error !is SocketTimeoutException, "$error")
    }

    @Test
    fun theCoreAnswersItsSegments() {
        val data = ByteArray(LONG) { it.toByte() }
        segment = { request, response ->
            val isKnown = request.url.toString() == "$aUrl/1.ts"
            if (isKnown) response.send(200, emptyList(), data)
            isKnown
        }
        val local = open("$aUrl/master.m3u8").substringBefore("/master")
        assertContentEquals(data, get("$local/1.ts").body)
        assertEquals(404, get("$local/2.ts").status)
        assertEquals("/2.ts", a.takeRequest().target)
    }

    @Test
    fun aPlayerThatLeavesEndsItsRequest() {
        val started = CountDownLatch(1)
        val ended = CountDownLatch(1)
        segment = { _, _ ->
            started.countDown()
            try {
                awaitCancellation()
            } finally {
                ended.countDown()
            }
        }
        val port = URL(open("$aUrl/master.m3u8")).port
        Socket("127.0.0.1", port).use {
            it.getOutputStream().write(request(port, "GET /1.ts"))
            assertTrue(started.await(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS))
        }
        assertTrue(ended.await(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS))
    }

    private fun request(port: Int, line: String, headers: String = "") =
        "$line HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n$headers\r\n".encodeToByteArray()

    // Everything that the server sends until it closes the connection.
    private fun raw(port: Int, vararg requests: ByteArray): String =
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = TIMEOUT_MS
            for (request in requests) socket.getOutputStream().write(request)
            socket.getInputStream().readBytes().decodeToString()
        }

    @Test
    fun aConnectionHasManyRequests() {
        answer("/a", "one")
        answer("/b", "two")
        val port = URL(open("$aUrl/master.m3u8")).port
        // The second one comes while the first one is open.
        val answers =
            raw(port, request(port, "GET /a"), request(port, "GET /b", "Connection: close\r\n"))
        assertEquals(2, answers.split("HTTP/1.1 200").size - 1, answers)
        assertTrue(answers.contains("one") && answers.endsWith("two"), answers)
    }

    @Test
    fun theServerRefusesWhatIsNotAPlayersRequest() {
        val port = URL(open("$aUrl/master.m3u8")).port
        fun statusOf(request: ByteArray) = raw(port, request).substringBefore("\r\n")
        val page = "GET /a HTTP/1.1\r\nHost: page.example:$port\r\n\r\n".encodeToByteArray()
        assertEquals("HTTP/1.1 403 Forbidden", statusOf(page))
        assertEquals("HTTP/1.1 405 Method Not Allowed", statusOf(request(port, "POST /a")))
        assertEquals("HTTP/1.1 400 Bad Request", statusOf(request(port, "GET http://x.example/")))
        assertEquals("", raw(port, "\u0000\r\n\r\n".encodeToByteArray()))
        isOwn = false
        assertEquals("", runCatching { raw(port, request(port, "GET /a")) }.getOrDefault(""))
        assertEquals(0, a.requestCount)
    }

    @Test
    fun theClosedServerHasNoPorts() {
        val port = URL(open("$aUrl/master.m3u8")).port
        Socket("127.0.0.1", port).use { open ->
            open.soTimeout = TIMEOUT_MS
            assertNotNull(server).close()
            // A reset, when the server did not accept it yet.
            assertEquals(-1, runCatching { open.getInputStream().read() }.getOrDefault(-1))
        }
        // The system closes a port a moment later.
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS.toLong())
        while (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) {
            assertTrue(System.nanoTime() < end, "The port is still open")
        }
    }

    private companion object {
        const val TIMEOUT_MS = 5_000
        const val LONG = 300_000
    }
}
