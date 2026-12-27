package com.novage.p2pml.proxy

import com.novage.p2pml.core.Core
import com.novage.p2pml.core.CoreConfig
import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.core.DynamicCoreConfig
import com.novage.p2pml.core.HttpRequest
import com.novage.p2pml.core.HttpRequestSetup
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import okio.GzipSink
import okio.buffer

// The public engine with the real core, a player on real sockets, and an origin.
@Suppress("TooManyFunctions", "MagicNumber")
class ProxyP2PEngineTest {
    private val segment = ByteArray(200_000) { (it % 251).toByte() }
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private var segmentThrottle = false
    // The origin refuses the core's requests: they have no header of the player.
    private var isForAppOnly = false
    private val origin =
        MockWebServer().apply {
            dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        requests += request
                        return answer(request)
                    }
                }
            start()
        }
    private val base = "http://127.0.0.1:${origin.port}"
    private val playerThread = Executors.newSingleThreadExecutor { Thread(it, "player") }
    private val states = LinkedBlockingQueue<String>()
    private val delays = LinkedBlockingQueue<LiveDelay>()
    @Volatile private var buffer = 0.0
    @Volatile private var isAdapterBroken = false
    private val adapter =
        object : PlayerAdapter {
            override fun playbackState(): PlaybackState {
                states.put(Thread.currentThread().name)
                if (isAdapterBroken) TODO("an adapter that is not written")
                return PlaybackState(buffer, 1.0)
            }

            override fun setLiveDelay(delay: LiveDelay) {
                delays.put(delay)
            }
        }
    private var engine = newEngine()

    private fun newEngine(isOwn: Boolean? = true, core: CoreConfig = testConfig()): ProxyP2PEngine {
        val config = ProxyP2PEngineConfig(core)
        return ProxyP2PEngine(
            config,
            Core(core),
            isOwn?.let { { _, _, _ -> it } },
            { playerThread.asCoroutineDispatcher() },
        )
    }

    private fun answer(request: RecordedRequest): MockResponse {
        val body = MockResponse.Builder()
        if (isForAppOnly && !isPlayers(request)) return body.code(403).build()
        when (request.url.encodedPath) {
            "/master.m3u8" -> body.body(MASTER)
            "/query.m3u8" -> body.body(QUERY_MASTER)
            "/media.m3u8" -> body.body(MEDIA)
            "/live.m3u8" -> body.body(LIVE_MASTER)
            "/live/media.m3u8" -> body.body(LIVE)
            "/0.ts",
            "/other.ts" -> answerSegment(request, body)
            "/ranges.ts" -> {
                val range = assertNotNull(request.headers["Range"]).substringAfter('=').split('-')
                val part = segment.copyOfRange(range[0].toInt(), range[1].toInt() + 1)
                body.code(206).addHeader("Content-Range", "bytes ${range[0]}-${range[1]}/200000")
                body.body(Buffer().write(part))
            }
            else -> body.code(404)
        }
        return body.build()
    }

    private fun answerSegment(request: RecordedRequest, body: MockResponse.Builder) {
        body.body(Buffer().write(segment))
        if (request.headers["Accept-Encoding"] == "gzip" && isForAppOnly) {
            val packed = Buffer()
            GzipSink(packed).buffer().use { it.write(segment) }
            body.addHeader("Content-Encoding", "gzip").body(packed)
        }
        if (request.headers["Range"] == "bytes=0-") body.code(206)
        if (segmentThrottle) body.throttleBody(20_000, 100, TimeUnit.MILLISECONDS)
    }

    @AfterTest
    fun stop() {
        engine.close()
        origin.close()
        playerThread.shutdownNow()
    }

    // As a player: it opens the master, and the playlist in it.
    private fun play(path: String = "/master.m3u8"): String {
        val local = engine.openStream(base + path, adapter).localUrl
        val media = get(local).text.lines()[2]
        val mediaUrl = local.sibling(media)
        assertEquals(200, get(mediaUrl).status)
        return mediaUrl
    }

    // The URL that [uri] in this playlist leads to.
    private fun String.sibling(uri: String) = URL(URL(this), uri).toString()

    private fun isPlayers(request: RecordedRequest) =
        request.headers["User-Agent"].orEmpty().startsWith("Java")

    private fun asked(path: String) = requests.count { it.url.encodedPath == path }

    @Test
    fun theCoreLoadsTheSegmentsOfTheStream() {
        val loaded = LinkedBlockingQueue<Unit>()
        engine.addEventListener(CoreEvent.OnSegmentLoaded) { loaded.put(Unit) }
        val media = play()
        val first = get(media.sibling("0.ts"))
        assertEquals(200, first.status)
        assertContentEquals(segment, first.body)
        assertNotNull(loaded.poll(5, TimeUnit.SECONDS), "the core did not load it")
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
            val sent = requests.last { it.url.encodedPath == "/0.ts" }.headers
            assertEquals(listOf(null, null), listOf(sent["If-None-Match"], sent["Range"]))
            assertContentEquals(segment, whole.body)
            // The core tried it first, each time.
            val tried = requests.count { it.url.encodedPath == "/0.ts" && !isPlayers(it) }
            assertTrue(tried > coreTries, "$tried after $coreTries")
            coreTries = tried
        }
        val part = get(media.sibling("ranges.ts"), mapOf("Range" to "bytes=1000-1999"))
        assertEquals(206, part.status)
        assertContentEquals(segment.copyOfRange(1000, 2000), part.body)
    }

    @Test
    fun theHeadersComeBeforeTheSegment() {
        segmentThrottle = true
        val url = play().sibling("0.ts")
        val connection = URL(url).openConnection() as HttpURLConnection
        val headers = measureTime { assertEquals(200, connection.responseCode) }
        val body = measureTime { assertContentEquals(segment, connection.inputStream.readBytes()) }
        assertTrue(headers < body / 2, "$headers, then $body")
    }

    @Test
    fun thePlayerMeasuresTheCoresBandwidth() {
        segmentThrottle = true
        buffer = 100.0
        val url = play().sibling("0.ts")
        val load = measureTime { get(url) }
        // From the core's memory now, but not faster than the core loaded it.
        val again = measureTime { get(url) }
        assertTrue(again > load / 2, "$load, then $again")
        // The time that the core took counts.
        assertTrue(load < again * 1.6, "$load, then $again")
        // With a buffer that is shorter than that, at once.
        buffer = 0.0
        repeat(2) { states.clear().also { states.poll(5, TimeUnit.SECONDS) } }
        val now = measureTime { get(url) }
        assertTrue(now < load / 4, "$load, then $now")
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
        val writes = CopyOnWriteArrayList<Int>()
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
        repeat(2) {
            assertTrue(assertNotNull(states.poll(5, TimeUnit.SECONDS)).startsWith("player"))
        }
    }

    @Test
    fun aLivePlayerIsPlaced() {
        val media = play("/live.m3u8")
        assertEquals(LiveDelay(36.0, 4.0, 32.0, 44.0), delays.poll(5, TimeUnit.SECONDS))
        // The same place again is no news.
        get(media)
        assertNull(delays.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun aClosedStreamHasNoServer() {
        val first = engine.openStream("$base/master.m3u8", adapter)
        val port = URL(first.localUrl).port
        Socket("127.0.0.1", port).close()
        engine.openStream("$base/live.m3u8", adapter)
        awaitClosed(port)
        // The first stream's end is not the second's.
        first.close()
        val second = engine.openStream("$base/master.m3u8", adapter)
        assertEquals(200, get(second.localUrl).status)
        second.close()
        second.close()
        awaitClosed(URL(second.localUrl).port)
        states.clear()
        assertNull(states.poll(1500, TimeUnit.MILLISECONDS), "the adapter of a closed stream")
    }

    @Test
    fun theEngineKeepsNoPlayerOfAClosedStream() {
        // A function of its own, so that no variable here holds the adapter.
        fun openAndClose(): WeakReference<PlayerAdapter> {
            val own = PlayerAdapter { PlaybackState(buffer, 1.0) }
            engine.openStream("$base/master.m3u8", own).close()
            return WeakReference(own)
        }
        val player = openAndClose()
        repeat(50) {
            if (player.get() == null) return
            System.gc()
            Thread.sleep(20)
        }
        fail("the engine holds the adapter")
    }

    @Test
    fun aPlaylistAfterTheCloseIsNotTheNextStreams() {
        Core(testConfig()).use { core ->
            val session = StreamSession(core, adapter, playerThread.asCoroutineDispatcher())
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
        // A network whose proxy also takes the requests to this device.
        val selector = ProxySelector.getDefault()
        try {
            ProxySelector.setDefault(EveryHostByProxy)
            val url = engine.openStream("$base/master.m3u8", adapter).localUrl
            assertEquals("$base/master.m3u8", url)
        } finally {
            ProxySelector.setDefault(selector)
        }
        engine.close()
        assertEquals("$base/master.m3u8", engine.openStream("$base/master.m3u8", adapter).localUrl)
        engine = newEngine(isOwn = null)
        assertEquals("$base/master.m3u8", engine.openStream("$base/master.m3u8", adapter).localUrl)
    }

    @Test
    fun theAppsFunctionSetsUpTheRequests() {
        engine.close()
        fun setupOf(value: String) = HttpRequestSetup { context ->
            HttpRequest(context.segmentUrl, mapOf("X-App" to value))
        }
        engine = newEngine(core = testConfig().apply { httpRequestSetup = setupOf("1") })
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

    private object EveryHostByProxy : ProxySelector() {
        override fun select(uri: URI) =
            listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.example", 80)))

        override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = Unit
    }

    private companion object {
        fun testConfig() =
            CoreConfig().apply {
                httpDownloadTimeWindow = 0.0
                p2pDownloadTimeWindow = 0.0
                announceTrackers = emptyList()
                swarmId = "proxy-test"
            }

        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8\n"
        const val QUERY_MASTER =
            "#EXTM3U\n#EXT-X-DEFINE:QUERYPARAM=\"token\"\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8?token={\$token}\n"
        const val MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:4.0,\n0.ts\n#EXTINF:4.0,\nmissing.ts\n" +
                "#EXTINF:4.0,\n#EXT-X-BYTERANGE:1000@1000\nranges.ts\n#EXT-X-ENDLIST\n"
        const val LIVE_MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nlive/media.m3u8\n"
        val LIVE =
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:100\n" +
                (0..9).joinToString("") { "#EXTINF:4.0,\n$it.ts\n" }
    }
}
