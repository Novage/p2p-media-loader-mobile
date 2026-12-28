package com.novage.p2pml.proxy

import com.novage.p2pml.core.Core
import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.core.DynamicCoreConfig
import com.novage.p2pml.core.HttpRequest
import com.novage.p2pml.core.HttpRequestSetup
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TEST_PLAYER
import com.novage.p2pml.testing.TestConnection
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestRequest
import com.novage.p2pml.testing.TestServer
import com.novage.p2pml.testing.awaitClosed
import com.novage.p2pml.testing.currentThread
import com.novage.p2pml.testing.get
import com.novage.p2pml.testing.gzip
import com.novage.p2pml.testing.requestOf
import io.ktor.http.Url
import kotlin.concurrent.Volatile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.measureTime
import kotlin.time.measureTimedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException

// The public engine with the real core, a player on real sockets, and an origin.
@Suppress("TooManyFunctions", "MagicNumber")
@OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
class ProxyP2PEngineTest {
    private val segment = ByteArray(200_000) { (it % 251).toByte() }
    @Volatile private var isSegmentSlow = false
    // How long the origin sent the slow segment.
    @Volatile private var sendTime = Duration.ZERO
    // The origin refuses the core's requests: they have no header of the player.
    @Volatile private var isForAppOnly = false
    private val origin = TestServer { answer() }
    private val requests
        get() = origin.requests

    private val base = "http://127.0.0.1:${origin.port}"
    private val playerThread = newSingleThreadContext("player")
    private val states = TestQueue<Any>()
    private val delays = TestQueue<LiveDelay>()
    @Volatile private var buffer = 0.0
    @Volatile private var isAdapterBroken = false
    @Volatile private var placeTime = Duration.ZERO
    private val adapter =
        object : PlayerAdapter {
            override fun playbackState(): PlaybackState {
                states.put(currentThread())
                if (isAdapterBroken) TODO("an adapter that is not written")
                return PlaybackState(buffer, 1.0)
            }

            override fun setLiveDelay(delay: LiveDelay) {
                runBlocking { delay(placeTime) }
                delays.put(delay)
            }
        }
    private var engine = testEngine(playerThread)

    private suspend fun Exchange.answer() {
        if (isForAppOnly && !isPlayers(request)) return respond(status = 403)
        when (request.path) {
            "/master.m3u8" -> respond(MASTER)
            "/query.m3u8" -> respond(QUERY_MASTER)
            "/media.m3u8" -> respond(MEDIA)
            "/live.m3u8" -> respond(LIVE_MASTER)
            "/live/media.m3u8" -> respond(LIVE)
            "/live/short.m3u8" -> respond(LIVE.substringBefore("#EXTINF:4.0,\n8.ts"))
            "/0.ts",
            "/other.ts" -> answerSegment()
            "/cut.ts",
            "/short.ts",
            "/whole.ts",
            "/wrong.ts",
            "/busy.ts",
            "/packed.ts" -> answerCut()
            "/late.ts" -> answerLate()
            "/ranges.ts" -> {
                val range = assertNotNull(request.headers["Range"]).substringAfter('=').split('-')
                val part = segment.copyOfRange(range[0].toInt(), range[1].toInt() + 1)
                val name = "bytes ${range[0]}-${range[1]}/200000"
                respond(part, 206, listOf("Content-Range" to name))
            }
            else -> respond(status = 404)
        }
    }

    // Each time a part of the file, and then a cut. The rest is another one for each path.
    private suspend fun Exchange.answerCut() {
        val count = requests.count { it.path == request.path && isPlayers(it) }
        if (request.path == "/busy.ts" && count == 2) return respond(status = 503)
        val asked = request.headers["Range"].takeIf { request.path != "/whole.ts" }
        val range = asked?.substringAfter('=')?.split('-')
        val from = range?.first()?.toInt()?.takeIf { request.path != "/wrong.ts" } ?: 0
        val last = range?.last()?.toIntOrNull()?.plus(1)?.coerceAtMost(segment.size) ?: segment.size
        val isShort = range != null && request.path == "/short.ts"
        val part = segment.copyOfRange(from, if (isShort) minOf(last, from + CUT_BYTES) else last)
        val name = "Content-Range" to "bytes $from-${from + part.size - 1}/${segment.size}"
        start(if (range == null) 200 else 206, listOf("Content-Length" to "${part.size}", name))
        val size = minOf(part.size, CUT_BYTES)
        write(part.copyOfRange(0, size))
        delay(CUT_WAIT_MS)
        if (size < part.size) cut()
    }

    // All the bytes, and a cut before the last chunk.
    private suspend fun Exchange.answerLate() {
        val part = segment.copyOfRange(1000, 151_000)
        start(206, listOf("Transfer-Encoding" to "chunked"))
        write("${part.size.toString(16)}\r\n".encodeToByteArray() + part)
        delay(CUT_WAIT_MS)
        cut()
    }

    private suspend fun Exchange.answerSegment() {
        val isPacked = isForAppOnly && "gzip" in request.headers["Accept-Encoding"].orEmpty()
        when {
            isPacked -> respond(gzip(segment), headers = listOf("Content-Encoding" to "gzip"))
            isSegmentSlow -> {
                start(200, listOf("Content-Length" to "${segment.size}"))
                val start = TimeSource.Monotonic.markNow()
                for (offset in segment.indices step 20_000) {
                    // Before the write: the test goes on when it has the last part.
                    sendTime = start.elapsedNow()
                    write(segment.copyOfRange(offset, offset + 20_000))
                    delay(100)
                }
            }
            else -> respond(segment, if (request.headers["Range"] == "bytes=0-") 206 else 200)
        }
    }

    @AfterTest
    fun stop() {
        engine.close()
        origin.close()
        playerThread.close()
    }

    // As a player: it opens the master, and the playlist in it.
    private fun play(path: String = "/master.m3u8"): String {
        val local = engine.openStream(base + path, adapter).localUrl
        val media = get(local).text.lines()[2]
        val mediaUrl = local.sibling(media)
        assertEquals(200, get(mediaUrl).status)
        return mediaUrl
    }

    private fun isPlayers(request: TestRequest) = request.headers["User-Agent"] == TEST_PLAYER

    private fun asked(path: String) = requests.count { it.path == path }

    @Test
    fun theCoreLoadsTheSegmentsOfTheStream() {
        val loaded = TestQueue<Unit>()
        engine.addEventListener(CoreEvent.OnSegmentLoaded) { loaded.put(Unit) }
        val media = play()
        val first = get(media.sibling("0.ts"))
        assertEquals(200, first.status)
        assertContentEquals(segment, first.body)
        loaded.next()
        // Again: the core has it.
        assertContentEquals(segment, get(media.sibling("0.ts")).body)
        assertEquals(1, asked("/0.ts"))

        val whole = get(media.sibling("0.ts"), mapOf("Range" to "bytes=0-"))
        assertEquals(listOf<Any?>(200, null), listOf(whole.status, whole["Content-Range"]))
        assertContentEquals(segment, whole.body)

        val part = get(media.sibling("ranges.ts"), mapOf("Range" to "bytes=1000-1999"))
        assertEquals(
            listOf<Any?>(206, "bytes 1000-1999/*"),
            listOf(part.status, part["Content-Range"]),
        )
        assertContentEquals(segment.copyOfRange(1000, 2000), part.body)
        assertEquals(1, asked("/0.ts"))
    }

    @Test
    fun aVariantWithAValueOfTheMastersQueryHasP2P() {
        val local = engine.openStream("$base/query.m3u8?token=abc", adapter).localUrl
        get(local)
        // The player puts the value in.
        val media = local.sibling("media.m3u8?token=abc")
        get(media)
        repeat(2) { assertContentEquals(segment, get(media.sibling("0.ts")).body) }
        // The second time from the core.
        assertEquals(1, asked("/0.ts"))
    }

    @Test
    fun theOriginAnswersWhatTheCoreCannot() {
        val media = play()
        // Not in the playlist.
        assertContentEquals(segment, get(media.sibling("other.ts")).body)
        // In it, and nobody has it: the body breaks off, and the next answer is the origin's own.
        val missing = media.sibling("missing.ts")
        assertFailsWith<IOException> { get(missing) }
        assertEquals(404, get(missing).status)
        // And the core gets the next chance.
        assertFailsWith<IOException> { get(missing) }
        // The core knows no part of its segment.
        get(media.sibling("0.ts"), mapOf("Range" to "bytes=5-"))
        assertEquals("bytes=5-", requests.last().headers["Range"])
        get(media.sibling("0.ts"), method = "HEAD")
        assertEquals("HEAD", requests.last().method)
    }

    @Test
    fun theOriginContinuesWhatTheCoreFailedToLoad() {
        isForAppOnly = true
        val media = play()
        var coreTries = 0
        for (headers in listOf(emptyMap(), mapOf("Range" to "bytes=0-"))) {
            val more = mapOf("Accept-Encoding" to "gzip", "If-None-Match" to "\"1\"")
            val whole = get(media.sibling("0.ts"), headers + more)
            assertEquals(200, whole.status)
            val sent = requests.last { it.path == "/0.ts" }.headers
            assertEquals(listOf(null, null), listOf(sent["If-None-Match"], sent["Range"]))
            assertContentEquals(segment, whole.body)
            // The core tried it first, each time.
            val tried = requests.count { it.path == "/0.ts" && !isPlayers(it) }
            assertTrue(tried > coreTries, "$tried after $coreTries")
            coreTries = tried
        }
        val part = get(media.sibling("ranges.ts"), mapOf("Range" to "bytes=1000-1999"))
        assertEquals(206, part.status)
        assertContentEquals(segment.copyOfRange(1000, 2000), part.body)
    }

    // The player cannot ask for the rest: the response has no length.
    @Test
    fun theServerAsksForTheRestOfABodyThatTheOriginCuts() {
        isForAppOnly = true
        val media = play()
        val whole = get(media.sibling("cut.ts"))
        assertEquals(200, whole.status)
        assertContentEquals(segment, whole.body)
        val part = get(media.sibling("cut.ts"), mapOf("Range" to "bytes=1000-150999"))
        assertEquals(206, part.status)
        assertContentEquals(segment.copyOfRange(1000, 151_000), part.body)
        assertEquals(
            listOf(
                null,
                "bytes=80000-",
                "bytes=160000-",
                "bytes=1000-150999",
                "bytes=81000-150999",
            ),
            requests.filter { it.path == "/cut.ts" && isPlayers(it) }.map { it.headers["Range"] },
        )
    }

    @Test
    fun theServerKnowsTheEndOfTheSegment() {
        isForAppOnly = true
        val media = play()
        fun asked(path: String) = requests.count { it.path == path && isPlayers(it) }
        assertContentEquals(segment, get(media.sibling("short.ts")).body)
        assertEquals(3, asked("/short.ts"))
        val late = get(media.sibling("late.ts"), mapOf("Range" to "bytes=1000-150999"))
        assertContentEquals(segment.copyOfRange(1000, 151_000), late.body)
        assertEquals(1, asked("/late.ts"))
        assertContentEquals(segment, get(media.sibling("busy.ts")).body)
        assertEquals(4, asked("/busy.ts"))
        // The playlist names more bytes than the file has.
        val beyond = get(media.sibling("short.ts"), mapOf("Range" to "bytes=150000-249999"))
        assertContentEquals(segment.copyOfRange(150_000, 200_000), beyond.body)
        assertEquals(4, asked("/short.ts"))
        // The origin has no ranges, or sends other bytes: there is no rest.
        for (path in listOf("/whole.ts", "/wrong.ts")) {
            assertTrue(runCatching { get(media.sibling(path.drop(1))) }.isFailure)
            assertEquals(2, asked(path))
        }
    }

    @Test
    fun theHeadersComeBeforeTheSegment() {
        isSegmentSlow = true
        val url = play().sibling("0.ts")
        val port = Url(url).port
        TestConnection(port).use { connection ->
            val close = mapOf("Connection" to "close")
            connection.write(requestOf(port, "GET ${Url(url).encodedPath}", close))
            val (head, headers) = measureTimedValue { connection.readHead() }
            assertEquals(200, head.status)
            val body = measureTime { assertContentEquals(segment, connection.readBody(head)) }
            assertTrue(headers < body / 2, "$headers, then $body")
        }
    }

    @Test
    fun thePlayerMeasuresTheCoresBandwidth() {
        isSegmentSlow = true
        buffer = 100.0
        val url = play().sibling("0.ts")
        get(url)
        // Not the time of get(url): on a busy computer, the way to the origin takes long too, and
        // the core does not count it.
        val load = sendTime
        // From the core's memory now, but not faster than the core loaded it.
        val again = measureTime { get(url) }
        val times = "$load, then $again, with ${requests.map { it.path }}"
        assertTrue(again > load / 2, times)
        // The time that the core took counts.
        assertTrue(load < again * 1.6, times)
        // With a buffer that is shorter than that, at once. On a busy computer, one answer can take
        // long too, but a server that waits is never fast.
        buffer = 0.0
        repeat(2) { states.all().also { states.next() } }
        val tries = generateSequence { measureTime { get(url) } }.take(30)
        assertTrue(tries.any { it < load / 4 }, "$load, and never at once")
        assertEquals(1, asked("/0.ts"))
    }

    @Test
    fun aStateThatIsNoNumberCostsNoSegment() {
        buffer = Double.NaN
        val url = play().sibling("0.ts")
        repeat(3) { assertContentEquals(segment, get(url).body) }
    }

    @Test
    fun aSegmentGoesAtOnceWhenTheBufferGetsShort() {
        // The viewer seeks after half of the segment.
        val writes = mutableListOf<Int>()
        val body = BodyWriter { _, _, size -> writes += size }
        val time = measureTime {
            runBlocking {
                body.writeIn(10.seconds, segment) {
                    if (writes.size < 4) 30.seconds else Duration.ZERO
                }
            }
        }
        assertEquals(segment.size, writes.sum())
        assertTrue(time in 150.milliseconds..5.seconds, "$time")
    }

    @Test
    fun theAdapterIsAskedOnItsOwnThreadAlsoAfterAFailure() {
        isAdapterBroken = true
        play()
        val own = runBlocking(playerThread) { currentThread() }
        repeat(2) { assertEquals(own, states.next()) }
    }

    @Test
    fun aLivePlayerIsPlaced() {
        val media = play("/live.m3u8")
        assertEquals(LiveDelay(36.0, 4.0, 32.0, 44.0), delays.next())
        // The same place again is no news.
        get(media)
        assertNull(delays.nextOrNull(300.milliseconds))
    }

    @Test
    fun thePlayerGetsThePlaylistAfterItsPlace() {
        placeTime = 500.milliseconds
        val media = engine.openStream("$base/live/media.m3u8", adapter).localUrl
        val start = TimeSource.Monotonic.markNow()
        fun CoroutineScope.playlistTime() =
            async(@Suppress("InjectDispatcher") Dispatchers.IO) {
                get(media)
                start.elapsedNow()
            }
        // Also the second one, which brings no news.
        val times = runBlocking { awaitAll(playlistTime(), playlistTime()) }
        assertEquals(1, delays.all().size)
        assertTrue(times.all { it >= placeTime }, "$times")
    }

    @Test
    fun anAdapterThatHangsDelaysOnePlaylistOnly() {
        placeTime = 4.seconds
        // The second one has another place.
        val time = measureTime { get(play("/live.m3u8").sibling("short.m3u8")) }
        assertTrue(time < placeTime, "$time")
        assertTrue(delays.all().isEmpty())
    }

    @Test
    fun aClosedStreamHasNoServer() {
        val first = engine.openStream("$base/master.m3u8", adapter)
        val port = Url(first.localUrl).port
        TestConnection(port).close()
        engine.openStream("$base/live.m3u8", adapter)
        awaitClosed(port)
        // The first stream's end is not the second's.
        first.close()
        val second = engine.openStream("$base/master.m3u8", adapter)
        assertEquals(200, get(second.localUrl).status)
        second.close()
        second.close()
        awaitClosed(Url(second.localUrl).port)
        states.all()
        assertNull(states.nextOrNull(1500.milliseconds), "the adapter of a closed stream")
    }

    @Test
    fun aPlaylistAfterTheCloseIsNotTheNextStreams() {
        Core(testConfig()).use { core ->
            val session = StreamSession(core, adapter, playerThread)
            runBlocking {
                session.takePlaylist("$base/master.m3u8", null, MASTER)
                assertEquals(1, core.getStreams().size)
                session.close()
                assertEquals(0, core.getStreams().size)
                session.takePlaylist("$base/master.m3u8", null, MASTER)
                assertEquals(0, core.getStreams().size)
            }
        }
    }

    @Test
    fun withNoServerThePlayerGetsTheRealUrl() {
        assertEquals("file:///a.m3u8", engine.openStream("file:///a.m3u8", adapter).localUrl)
        engine.close()
        assertEquals("$base/master.m3u8", engine.openStream("$base/master.m3u8", adapter).localUrl)
        engine = testEngine(playerThread, isOwn = null)
        assertEquals("$base/master.m3u8", engine.openStream("$base/master.m3u8", adapter).localUrl)
    }

    @Test
    fun theAppsFunctionSetsUpTheRequests() {
        engine.close()
        fun setupOf(value: String) = HttpRequestSetup { context ->
            HttpRequest(context.segmentUrl, mapOf("X-App" to value))
        }
        val config = testConfig().apply { httpRequestSetup = setupOf("1") }
        engine = testEngine(playerThread, core = config)
        val local = engine.openStream("$base/master.m3u8", adapter).localUrl
        get(local)
        assertEquals("1", requests.last().headers["X-App"])
        engine.applyDynamicConfig(
            DynamicProxyP2PEngineConfig(
                DynamicCoreConfig().apply { httpRequestSetup = setupOf("2") }
            )
        )
        get(local)
        assertEquals("2", requests.last().headers["X-App"])
        // A change of something else keeps it.
        engine.applyDynamicConfig(
            DynamicProxyP2PEngineConfig(DynamicCoreConfig().apply { isP2PDisabled = true })
        )
        get(local)
        assertEquals("2", requests.last().headers["X-App"])
    }

    // Such as a file that has many segments.
    @Test
    fun theAppsFunctionCanAskForOtherBytes() {
        isForAppOnly = true
        fun openWith(shift: Int): String {
            engine.close()
            val config = testConfig()
            config.httpRequestSetup = HttpRequestSetup { context ->
                val range =
                    context.requestByteRange?.let {
                        "bytes=${it.start + shift}-${checkNotNull(it.end) + shift}"
                    }
                HttpRequest(context.segmentUrl, range?.let { mapOf("range" to it) }.orEmpty())
            }
            engine = testEngine(playerThread, core = config)
            return play()
        }
        val range = mapOf("Range" to "bytes=1000-1999")
        val part = get(openWith(shift = 5000).sibling("ranges.ts"), range)
        assertEquals(206, part.status)
        assertContentEquals(segment.copyOfRange(6000, 7000), part.body)
        // The size of the app's file says nothing about the end of the player's range: this body,
        // which the origin cuts, is not whole.
        val cut = openWith(shift = -150_000).sibling("packed.ts")
        assertFailsWith<IOException> { get(cut, mapOf("Range" to "bytes=250000-349999")) }
    }

    private companion object {
        const val CUT_BYTES = 80_000
        // So that the server has the bytes before the cut.
        const val CUT_WAIT_MS = 100L

        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8\n"
        const val QUERY_MASTER =
            "#EXTM3U\n#EXT-X-DEFINE:QUERYPARAM=\"token\"\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8?token={\$token}\n"
        const val MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:4.0,\n0.ts\n#EXTINF:4.0,\nmissing.ts\n" +
                "#EXTINF:4.0,\n#EXT-X-BYTERANGE:1000@1000\nranges.ts\n#EXTINF:4.0,\ncut.ts\n" +
                "#EXTINF:4.0,\n#EXT-X-BYTERANGE:150000@1000\ncut.ts\n#EXTINF:4.0,\nshort.ts\n" +
                "#EXTINF:4.0,\nwhole.ts\n#EXTINF:4.0,\nwrong.ts\n" +
                "#EXTINF:4.0,\n#EXT-X-BYTERANGE:150000@1000\nlate.ts\n" +
                "#EXTINF:4.0,\nbusy.ts\n#EXTINF:4.0,\n#EXT-X-BYTERANGE:100000@150000\nshort.ts\n" +
                "#EXTINF:4.0,\n#EXT-X-BYTERANGE:100000@250000\npacked.ts\n" +
                "#EXT-X-ENDLIST\n"
        const val LIVE_MASTER =
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nlive/media.m3u8\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=640000\nlive/short.m3u8\n"
        val LIVE =
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:100\n" +
                (0..9).joinToString("") { "#EXTINF:4.0,\n$it.ts\n" }
    }
}
