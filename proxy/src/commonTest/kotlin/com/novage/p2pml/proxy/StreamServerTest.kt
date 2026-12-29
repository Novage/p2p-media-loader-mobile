package com.novage.p2pml.proxy

import com.novage.p2pml.core.HttpRequest
import com.novage.p2pml.core.HttpRequestSetup
import com.novage.p2pml.core.HttpRequestSetupContext
import com.novage.p2pml.core.RequestByteRange
import com.novage.p2pml.internal.sharedHttpClient
import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TestConnection
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestServer
import com.novage.p2pml.testing.awaitClosed
import com.novage.p2pml.testing.get
import com.novage.p2pml.testing.gzip
import com.novage.p2pml.testing.isApple
import com.novage.p2pml.testing.requestOf
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking

// Real sockets: a player, the local server, and two origins. The numbers are HTTP statuses.
@Suppress("TooManyFunctions", "MagicNumber")
class StreamServerTest {
    private val answers = HashMap<String, suspend Exchange.() -> Unit>()
    private val a = newOrigin()
    private val b = newOrigin()
    private val aUrl = "http://127.0.0.1:${a.port}"
    private val bUrl = "http://127.0.0.1:${b.port}"

    // What the core gets, and the segments that it has.
    private val playlists = TestQueue<List<String?>>()
    private var segment: suspend (LocalRequest, LocalResponse) -> Boolean = { _, _ -> false }
    private val core =
        object : StreamCore {
            override suspend fun takePlaylist(url: String, requestedUrl: String?, text: String) {
                playlists.put(listOf(url, requestedUrl, text))
            }

            override suspend fun answerSegment(
                request: LocalRequest,
                response: LocalResponse,
                fromOrigin: suspend (HttpStatusCode, BodyWriter) -> Unit,
            ) = segment(request, response)
        }

    private val warnings = TestQueue<String>()
    private var setup: HttpRequestSetup? = null
    private var isOwn = true
    private var check: PlayerCheck = PlayerCheck { _, _, _ -> isOwn }
    private var server: StreamServer? = null

    private fun newOrigin() = TestServer {
        val answer = answers[request.path]
        if (answer == null) respond("none", 404) else answer()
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
        status: Int = 200,
        headers: List<Pair<String, String>> = emptyList(),
    ) {
        answers[path] = { respond(body, status, headers) }
    }

    private fun open(url: String): String {
        val opened =
            StreamServer(
                assertNotNull(httpUrlOf(url)),
                Origin(sharedHttpClient()) { setup },
                core,
                check,
                @Suppress("InjectDispatcher") Dispatchers.IO,
                { warnings.put(it) },
            )
        server = opened
        return runBlocking { opened.open() }
    }

    @Test
    fun aStreamOfTwoOriginsStaysOnTheServer() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n$bUrl/hd/index.m3u8?t=1\n"
        val media = "#EXTM3U\n#EXTINF:4,\n1.ts\n#EXTINF:4,\n$aUrl/2.ts\n"
        val headers =
            listOf(
                "Content-Type" to "application/x-mpegURL",
                "ETag" to "\"1\"",
                "Cache-Control" to "max-age=60",
            )
        answer("/master.m3u8", master, headers = headers)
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
        val asked = a.requests.single()
        assertNull(asked.headers["Range"])
        assertNull(asked.headers["If-None-Match"])

        // A refresh of low-latency HLS: the origin gets its parameter, and the core does not.
        val lines = get("$variant&_HLS_msn=5").text.lines()
        assertEquals("/hd/index.m3u8?t=1&_HLS_msn=5", b.requests.single().target)
        assertEquals("one", get(variant.sibling(lines[2])).text)
        assertEquals("two", get(lines[4]).text)
        assertEquals(
            listOf<List<String?>>(
                listOf("$aUrl/master.m3u8?token=x", null, master),
                listOf("$bUrl/hd/index.m3u8?t=1", null, media),
            ),
            playlists.all(),
        )
    }

    @Test
    fun aRequestThatTheCoreDoesNotTakeIsTheOriginsOwn() {
        val local = open("$aUrl/master.m3u8").substringBefore("/master")
        val headers =
            listOf(
                "Content-Range" to "bytes 0-3/9",
                "ETag" to "\"1\"",
                "Set-Cookie" to "a=b",
                "Access-Control-Allow-Origin" to "*",
                "Connection" to "X-Hop",
                "X-Hop" to "1",
            )
        answer("/init.mp4", "0123", 206, headers)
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
        val request = a.requests.single()
        assertEquals("/init.mp4?a=b&c", request.target)
        assertEquals("bytes=0-3", request.headers["Range"])
        assertEquals("https://app", request.headers["Referer"])
        assertEquals("1", request.headers["X-App"])
        assertNull(request.headers["Content-Type"])
        assertEquals("identity", request.headers["Accept-Encoding"])
        assertEquals("127.0.0.1:${a.port}", request.headers["Host"])
        assertNull(request.headers["Cookie"])
        assertEquals(emptyList(), playlists.all())

        answer("/size", "four")
        val head = get("$local/size", method = "HEAD")
        assertEquals("4", head["Content-Length"])
        assertEquals("HEAD", a.requests.last().method)

        assertEquals("none", get("$local/missing").also { assertEquals(404, it.status) }.text)

        val packed = gzip("text".encodeToByteArray())
        answers["/zipped"] = { respond(packed, headers = listOf("Content-Encoding" to "gzip")) }
        val zipped = get("$local/zipped", mapOf("Accept-Encoding" to "gzip"))
        // Apple's client gives it decoded, whatever the request asked for.
        assertEquals(if (isApple) null else "gzip", zipped["Content-Encoding"])
        assertContentEquals(if (isApple) "text".encodeToByteArray() else packed, zipped.body)

        answers["/chunks"] = {
            start(200, listOf(CHUNKED))
            for (part in "in chunks".chunked(2)) writeChunk(part)
            writeChunk("")
        }
        assertEquals("in chunks", get("$local/chunks").text)
        answers["/unchanged"] = { start(304, emptyList()) }
        assertEquals(304, get("$local/unchanged").status)
        // With a body, the next answer would be wrong.
        assertEquals("in chunks", get("$local/chunks").text)
    }

    @Test
    fun aRedirectGoesToThePlayerAndTheCoreKnowsTheFirstUrl() {
        val moved = listOf("Location" to "../cdn/master.m3u8?u=1", "Cache-Control" to "max-age=60")
        answer("/live/master.m3u8", status = 301, headers = moved)
        answer(
            "/cdn/master.m3u8",
            status = 307,
            headers = listOf("Location" to "$bUrl/master.m3u8"),
        )
        answer("/master.m3u8", PLAYLIST)
        answer("/1.ts", status = 302, headers = listOf("Location" to "/2.ts"))
        val local = open("$aUrl/live/master.m3u8")
        val first = get("$local?_HLS_msn=5")
        assertEquals(302, first.status)
        assertEquals("no-store", first["Cache-Control"])
        val port = local.substringBefore("/live")
        assertEquals("$port/cdn/master.m3u8?u=1", first["Location"])
        val second = assertNotNull(get("$port/cdn/master.m3u8?u=1")["Location"])
        assertTrue(!second.startsWith(port) && !second.startsWith(bUrl), second)
        assertEquals(PLAYLIST, get(second).text)
        assertEquals(
            listOf<List<String?>>(listOf("$bUrl/master.m3u8", "$aUrl/live/master.m3u8", PLAYLIST)),
            playlists.all(),
        )
        assertEquals("$port/2.ts", get("$port/1.ts")["Location"])
    }

    // Opens a stream whose steering server answers with [manifest], and gives the local URLs of its
    // variant and of that server.
    private fun openSteered(manifest: String): Pair<String, String> {
        answer(
            "/master.m3u8",
            "#EXTM3U\n#EXT-X-CONTENT-STEERING:SERVER-URI=\"$bUrl/steer?s=1\",PATHWAY-ID=\"A\"\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=1,PATHWAY-ID=\"A\"\n$aUrl/v.m3u8?token=0&q=1\n",
        )
        answer("/steer", manifest, headers = listOf("Cache-Control" to "max-age=60"))
        answer("/v.m3u8", PLAYLIST)
        val lines = get(open("$aUrl/master.m3u8")).text.lines()
        playlists.all()
        return lines[3] to lines[1].substringAfter('"').substringBefore('"')
    }

    @Test
    fun aSteeringServerLeadsThePlayerToANewHost() {
        val host = "\"HOST\":\"127.0.0.1:${b.port}\""
        val (variant, steer) =
            openSteered(manifest(clone("""$host,"PARAMS":{"token":"1&2","a":"é"}""")))
        assertTrue(!steer.startsWith(bUrl) && steer.endsWith("/steer?s=1"), steer)
        val given = get("$steer&_HLS_pathway=A")
        assertEquals("no-store", given["Cache-Control"])
        assertEquals(manifest(clone(""""PARAMS":{"p2pml-pathway":"C"}""")), given.text)
        assertEquals("/steer?s=1&_HLS_pathway=A", b.requests.single().target)

        // The player puts the parameter in the URL that it has: the old server gets no request.
        val moved = get("$variant&p2pml-pathway=C&_HLS_msn=5")
        assertEquals(302, moved.status)
        val target = assertNotNull(moved["Location"])
        val query = "?q=1&_HLS_msn=5&a=%C3%A9&token=1%262"
        assertEquals(steer.substringBefore("/steer") + "/v.m3u8$query", target)
        assertEquals(PLAYLIST, get(target).text)
        assertEquals("/v.m3u8$query", b.requests.last().target)
        assertEquals(listOf("/master.m3u8"), a.requests.map { it.path })
        // As the same playlist of the core, from another place.
        assertEquals(
            listOf<List<String?>>(
                listOf(
                    "$bUrl/v.m3u8?q=1&a=%C3%A9&token=1%262",
                    "$aUrl/v.m3u8?token=0&q=1",
                    PLAYLIST,
                )
            ),
            playlists.all(),
        )
    }

    @Test
    fun aSteeringServerCanNameItsNextUrl() {
        val (_, steer) = openSteered("""{"VERSION":1,"RELOAD-URI":"$aUrl/next"}""")
        answer("/next", status = 302, headers = listOf("Location" to "/last"))
        answer("/last", """{"RELOAD-URI":"steer"}""")
        val next = get(steer).text.substringAfter("RELOAD-URI\":\"").substringBefore('"')
        assertTrue(!next.startsWith(aUrl) && next.endsWith("/next"), next)
        val last = assertNotNull(get(next)["Location"])
        // Known as its answer: another one keeps its headers.
        assertEquals("no-store", get(last)["Cache-Control"])
        assertEquals("""{"RELOAD-URI":"steer"}""", get(last).text)
    }

    @Test
    fun anEmptySteeringUrlKeepsTheMasterAPlaylist() {
        // It resolves to the URL of the master.
        val text =
            "#EXTM3U\n#EXT-X-CONTENT-STEERING:SERVER-URI=\"\"\n#EXT-X-STREAM-INF:BANDWIDTH=1\n"
        answer("/master.m3u8", "$text$bUrl/v.m3u8\n")
        val local = open("$aUrl/master.m3u8")
        val first = get(local).text
        assertTrue(bUrl !in first, first)
        assertEquals(first, get(local).text)
        assertEquals(2, playlists.all().size)
    }

    @Test
    fun whatIsNotASteeringManifestPassesAsItIs() {
        for (text in listOf("<html>", "[1]", """{"PATHWAY-CLONES":[1,{"ID":2},{}],"X":null}""")) {
            assertEquals(text, get(openSteered(text).second).text)
            server?.close()
        }
        val (_, steer) = openSteered("")
        answer("/steer", "gone", status = 410, headers = listOf("Retry-After" to "9"))
        val gone = get(steer)
        assertEquals(
            listOf("410", "gone", "9"),
            listOf("${gone.status}", gone.text, gone["Retry-After"]),
        )
    }

    @Test
    fun theAppSetsUpEachRequest() {
        val contexts = TestQueue<HttpRequestSetupContext>()
        setup = HttpRequestSetup { context ->
            contexts.put(context)
            check(!context.segmentUrl.endsWith("/fails")) { "no token" }
            HttpRequest(
                context.segmentUrl.replace(aUrl, bUrl) + "?signed",
                mapOf("X-Token" to "t", "User-Agent" to "app"),
            )
        }
        answer("/master.m3u8", PLAYLIST)
        answer("/moved", status = 302, headers = listOf("Location" to "next"))
        val local = open("$aUrl/master.m3u8")
        assertEquals(PLAYLIST, get(local, mapOf("User-Agent" to "player")).text)
        val request = b.requests.single()
        assertEquals("/master.m3u8?signed", request.target)
        assertEquals("t", request.headers["X-Token"])
        assertEquals(listOf("app"), request.headers.getAll("User-Agent"))
        // The core knows the player's URL, not the signed one.
        assertEquals("$aUrl/master.m3u8", playlists.all().single().first())

        val port = local.substringBefore("/master")
        get("$port/a.key", mapOf("Range" to "bytes=5-"))
        assertEquals(
            HttpRequestSetupContext("$aUrl/a.key", null, RequestByteRange(5, null)),
            contexts.all().last(),
        )
        // A relative redirect of the host that the app chose.
        val moved = assertNotNull(get("$port/moved")["Location"])
        assertTrue(moved.endsWith("/next") && !moved.startsWith("$port/"), moved)
        assertEquals(502, get("$port/fails").status)
        val warning = warnings.all().single()
        assertTrue(warning.endsWith("no token"), warning)
        assertEquals(emptyList(), a.requests)
    }

    @Test
    fun whatIsNotAPlaylistPassesAsItIs() {
        answer("/manifest", "<MPD>$bUrl</MPD>", headers = listOf("ETag" to "\"1\""))
        val local = open("$aUrl/manifest")
        val mpd = get(local)
        assertEquals("<MPD>$bUrl</MPD>", mpd.text)
        assertEquals("\"1\"", mpd["ETag"])
        answer("/manifest", "#EXTM3U\n$bUrl/a.ts", 503)
        val error = get(local)
        assertEquals(503, error.status)
        assertEquals("#EXTM3U\n$bUrl/a.ts", error.text)
        assertEquals(emptyList(), playlists.all())
        // The player gets the start of a film before its end.
        answers["/manifest"] = { breakOff() }
        assertBreaksOff(local)
    }

    @Test
    fun aHeaderNameThatIsNotCorrectCostsOneAnswerAtMost() {
        answer("/odd", "x", headers = listOf("X-Cache(edge)" to "hit"))
        val local = open("$aUrl/master.m3u8").substringBefore("/master")
        // Ktor refuses it on Apple platforms: see ResponseCheck of :core.
        val odd = get("$local/odd")
        assertEquals(if (isApple) 502 else 200, odd.status)
        assertEquals(if (isApple) null else "hit", odd["X-Cache(edge)"])
        assertEquals(404, get("$local/other").status)
    }

    @Test
    fun aBodyThatBreaksOffIsNotWhole() {
        val local = open("$aUrl/master.m3u8").substringBefore("/master")
        answers["/length"] = { breakOff() }
        assertBreaksOff("$local/length")
        answers["/chunked"] = {
            start(200, listOf(CHUNKED))
            // In the middle of a chunk: Apple's client does not see a cut between two.
            write("${LONG.toString(16)}\r\n${"x".repeat(LONG / 3)}".encodeToByteArray())
            delay(BREAK_WAIT)
            cut()
        }
        assertBreaksOff("$local/chunked")
        a.close()
        assertEquals(502, get("$local/gone").status)
    }

    // In the middle of the body, and a moment after its start, so that the server reads the start
    // before the break.
    private suspend fun Exchange.breakOff() {
        start(200, listOf("Content-Length" to "$LONG"))
        write("x".repeat(LONG / 3).encodeToByteArray())
        delay(BREAK_WAIT)
        cut()
    }

    private suspend fun Exchange.writeChunk(text: String) =
        write("${text.length.toString(16)}\r\n$text\r\n".encodeToByteArray())

    // The player has the start of the body, and sees at once that the rest does not come.
    private fun assertBreaksOff(url: String) {
        val target = Url(url)
        TestConnection(target.port).use { connection ->
            connection.write(requestOf(target.port, "GET ${target.encodedPath}"))
            val head = connection.readHead()
            assertEquals(200, head.status)
            val body = connection.readRest().decodeToString()
            assertTrue("x" in body, "No start of the body")
            val length = head["Content-Length"]?.toInt()
            if (length != null) {
                assertTrue(body.length < length, "${body.length} of $length")
            } else {
                assertEquals("chunked", head["Transfer-Encoding"])
                assertFalse(body.endsWith("0\r\n\r\n"), "The last chunk came")
            }
        }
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
        assertEquals("/2.ts", a.requests.single().target)
    }

    @Test
    fun aThrowOfTheAppsFunctionIsABadGateway() {
        setup = HttpRequestSetup {
            throw NotImplementedError("$aUrl/master.m3u8?ip=1,2&token=x failed")
        }
        assertEquals(502, get(open("$aUrl/master.m3u8")).status)
        val warning = warnings.all().single()
        assertTrue("/master.m3u8?... failed" in warning, warning)
    }

    @Test
    fun aBodyShorterThanItsLengthBreaksOff() {
        segment = { _, response ->
            response.send(200, emptyList(), length = 9) { it.write("x".encodeToByteArray(), 0, 1) }
            true
        }
        assertBreaksOff(open("$aUrl/master.m3u8").replace("master.m3u8", "1.ts"))
    }

    @Test
    fun aPlaylistThatBreaksOffIsNotGiven() {
        answers["/master.m3u8"] = {
            start(200, listOf("Content-Length" to "$LONG"))
            write(("#EXTM3U\n" + "#\n".repeat(50_000)).encodeToByteArray())
            cut()
        }
        // A 200 that breaks off, when the network broke before the server read the start.
        val status = runCatching { get(open("$aUrl/master.m3u8")).status }.getOrDefault(502)
        assertEquals(502, status)
        assertEquals(emptyList(), playlists.all())
    }

    @Test
    fun aPlaylistCanStartWithBlankLines() {
        answer("/master.m3u8", "\r\n".repeat(50) + PLAYLIST)
        get(open("$aUrl/master.m3u8"))
        assertEquals(1, playlists.all().size)
    }

    @Test
    fun aHeaderCannotStartAnotherOne() {
        segment = { _, response ->
            response.send(200, listOf("X-A" to "1\r\nX-B: 2", "X-C" to "3"))
            true
        }
        val got = get(open("$aUrl/master.m3u8").replace("master.m3u8", "1.ts"))
        assertEquals(listOf(null, null, "3"), listOf(got["X-A"], got["X-B"], got["X-C"]))
    }

    @Test
    fun aHeadRequestForAPlaylistHasNoLengthOfTheOrigin() {
        answer("/master.m3u8", PLAYLIST, headers = listOf("ETag" to "\"1\""))
        val head = get(open("$aUrl/master.m3u8"), method = "HEAD")
        assertEquals(
            listOf<Any?>(200, null, null),
            listOf(head.status, head["Content-Length"], head["ETag"]),
        )
        assertEquals("no-store", head["Cache-Control"])
        assertEquals(emptyList(), playlists.all())
    }

    @Test
    fun aRequestForAPlaylistAsksForItsWholeText() {
        answer("/master.m3u8", PLAYLIST)
        val ranges = TestQueue<RequestByteRange?>()
        setup = HttpRequestSetup {
            ranges.put(it.requestByteRange)
            HttpRequest(it.segmentUrl, mapOf("Accept-Encoding" to "gzip", "X-App" to "1"))
        }
        get(open("$aUrl/master.m3u8"), mapOf("Range" to "bytes=0-"))
        assertEquals(listOf<RequestByteRange?>(null), ranges.all())
        val asked = a.requests.single()
        assertEquals("1", asked.headers["X-App"])
        // The client's own, which it also decodes.
        assertTrue("gzip" in asked.headers["Accept-Encoding"].orEmpty())
        assertEquals(1, playlists.all().size)
    }

    @Test
    fun aPlayerThatLeavesEndsItsRequest() {
        val events = TestQueue<String>()
        segment = { _, _ ->
            events.put("started")
            currentCoroutineContext().job.invokeOnCompletion { events.put("ended") }
            awaitCancellation()
        }
        val port = Url(open("$aUrl/master.m3u8")).port
        TestConnection(port).use {
            it.write(requestOf(port, "GET /1.ts"))
            assertEquals("started", events.next())
        }
        assertEquals("ended", events.next())
    }

    // On Apple platforms, a write to a closed socket can end the process.
    @Test
    fun aPlayerThatLeavesInTheMiddleOfABodyEndsItsRequest() {
        val ended = TestQueue<Unit>()
        segment = { _, response ->
            try {
                response.send(200, length = null) { body ->
                    while (true) body.write(ByteArray(LONG), 0, LONG)
                }
            } finally {
                ended.put(Unit)
            }
            true
        }
        val local = open("$aUrl/master.m3u8")
        repeat(5) {
            TestConnection(Url(local).port).use { player ->
                player.write(requestOf(Url(local).port, "GET /1.ts"))
                player.readHead()
            }
            ended.next()
        }
        assertEquals(404, get(local).status)
    }

    // Everything that the server sends until it closes the connection.
    private fun raw(port: Int, vararg requests: ByteArray): String =
        TestConnection(port).use { connection ->
            for (request in requests) connection.write(request)
            connection.readRest().decodeToString()
        }

    @Test
    fun aConnectionHasManyRequests() {
        answer("/a", "one")
        answer("/b", "two")
        val port = Url(open("$aUrl/master.m3u8")).port
        // The second one comes while the first one is open.
        val answers =
            raw(
                port,
                requestOf(port, "GET /a"),
                requestOf(port, "GET /b", mapOf("Connection" to "close")),
            )
        assertEquals(2, answers.split("HTTP/1.1 200").size - 1, answers)
        assertTrue(answers.contains("one") && answers.endsWith("two"), answers)
    }

    @Test
    fun theServerRefusesWhatIsNotAPlayersRequest() {
        val port = Url(open("$aUrl/master.m3u8")).port
        fun statusOf(request: ByteArray) = raw(port, request).substringBefore("\r\n")
        val page = "GET /a HTTP/1.1\r\nHost: page.example:$port\r\n\r\n".encodeToByteArray()
        assertEquals("HTTP/1.1 403 Forbidden", statusOf(page))
        assertEquals("HTTP/1.1 405 Method Not Allowed", statusOf(requestOf(port, "POST /a")))
        assertEquals("HTTP/1.1 400 Bad Request", statusOf(requestOf(port, "GET http://x.example/")))
        assertEquals("", raw(port, "\u0000\r\n\r\n".encodeToByteArray()))
        isOwn = false
        repeat(2) {
            assertEquals("", runCatching { raw(port, requestOf(port, "GET /a")) }.getOrDefault(""))
        }
        assertEquals(1, warnings.all().size)
        assertEquals(emptyList(), a.requests)
    }

    @Test
    fun aRequestHasALimitedLength() {
        answer("/a", "one")
        val port = Url(open("$aUrl/master.m3u8")).port
        fun ask(lines: Int, length: Int): String {
            val headers = (1..lines).associate { "X-$it" to "x".repeat(length) }
            // The server can close before it has read all, which can break the connection off.
            return runCatching { raw(port, requestOf(port, "GET /a", headers + CLOSE)) }
                .getOrDefault("")
        }
        assertContains(ask(8, 8_000), "HTTP/1.1 200 OK")
        assertEquals("", ask(9, 8_000))
        // With the line of the request, Host, Connection, and the empty line at the end.
        assertContains(ask(96, 1), "HTTP/1.1 200 OK")
        assertEquals("", ask(97, 1))
        assertEquals(2, a.requests.size)
    }

    @Test
    fun aConnectionCannotAskWithoutTheSecretForever() {
        check = SecretCheck()
        answer("/a")
        val local = Url(open("$aUrl/master.m3u8"))
        TestConnection(local.port).use { stranger ->
            fun ask(headers: Map<String, String>): Int {
                stranger.write(requestOf(local.port, "GET /a", headers))
                return stranger.readHead().status
            }
            assertEquals(401, ask(emptyMap()))
            // A request with the secret does not count, and one without it can still come.
            assertEquals(200, ask(basic(local.credentials())))
            repeat(7) { assertEquals(401, ask(emptyMap())) }
            assertEquals(0, stranger.readRest().size)
        }
    }

    private fun Url.credentials() = "$user:$password"

    private fun basic(credentials: String) =
        mapOf("Authorization" to "Basic ${Base64.encode(credentials.encodeToByteArray())}")

    @Test
    fun aSecretInTheUrlLetsOnlyThePlayerIn() {
        check = SecretCheck()
        answer("/master.m3u8", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n$bUrl/v.m3u8\n")
        answer("/moved", status = 302, headers = listOf("Location" to "$bUrl/new"))
        val local = Url(open("$aUrl/master.m3u8"))
        val user = local.credentials()
        fun request(path: String, credentials: String?, port: Int = local.port) =
            get("http://127.0.0.1:$port$path", credentials?.let(::basic).orEmpty())
        for (wrong in listOf(null, "p2p:", "${user}0", "x:${local.password}")) {
            val refusal = request("/master.m3u8", wrong)
            assertEquals(401, refusal.status)
            assertEquals("Basic realm=\"p2p\"", refusal["WWW-Authenticate"])
        }
        assertEquals(emptyList(), a.requests)

        // The other origin's port has its own, also in a redirect. No origin gets one.
        val other = Url(request("/master.m3u8", user).text.lines()[2])
        assertEquals("$other".replace("/v.m3u8", "/new"), request("/moved", user)["Location"])
        assertNotEquals(local.port, other.port)
        assertEquals(401, request("/v.m3u8", user, other.port).status)
        assertEquals(emptyList(), b.requests)
        assertEquals(404, request("/v.m3u8", other.credentials(), other.port).status)
        assertEquals(listOf(2, 1), listOf(a, b).map { it.requests.size })
        for (request in a.requests + b.requests) assertNull(request.headers["Authorization"])
    }

    @Test
    fun connectionsWithNoSecretDoNotStopThePlayer() {
        check = SecretCheck()
        answer("/a", "one")
        val local = Url(open("$aUrl/master.m3u8"))
        val headers = basic(local.credentials())
        val request = requestOf(local.port, "GET /a", headers)
        TestConnection(local.port).use { player ->
            player.write(request)
            assertEquals(200, player.readHead().status)
            val others = List(17) { TestConnection(local.port) }
            try {
                // A new one closed the oldest one, but not the player's.
                assertEquals(0, others.first().readRest().size)
                others.last().write(request)
                assertEquals(200, others.last().readHead().status)
                player.write(requestOf(local.port, "GET /a", headers + CLOSE))
                assertContains(player.readRest().decodeToString(), "HTTP/1.1 200 OK")
            } finally {
                others.forEach { it.close() }
            }
        }
    }

    @Test
    fun theClosedServerHasNoPorts() {
        val port = Url(open("$aUrl/master.m3u8")).port
        TestConnection(port).use {
            assertNotNull(server).close()
            // A reset, when the server did not accept it yet.
            assertEquals(0, runCatching { it.readRest().size }.getOrDefault(0))
        }
        awaitClosed(port)
    }

    private companion object {
        const val PLAYLIST = "#EXTM3U\n#EXTINF:4,\n1.ts\n"
        const val LONG = 300_000
        val BREAK_WAIT = 200.milliseconds
        val CHUNKED = "Transfer-Encoding" to "chunked"
        val CLOSE = "Connection" to "close"
    }
}
