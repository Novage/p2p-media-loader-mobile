package com.novage.p2pml.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.test.platform.app.InstrumentationRegistry
import com.novage.p2pml.core.ByteRange
import com.novage.p2pml.core.Core
import java.io.File
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer

// The HLS data sources, and DASH's chunk data source, with the real core and a local server on the
// device. Upstream sends its own user agent, so the server tells the core's requests from
// upstream's.
@OptIn(UnstableApi::class)
class DataSourcesDeviceTest {
    private val segment = ByteArray(SEGMENT_BYTES) { (it % PATTERN).toByte() }
    private val requests = ConcurrentLinkedQueue<Request>()
    private val server =
        MockWebServer().apply {
            dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.url.encodedPath
                        val agent = request.headers["User-Agent"]
                        requests += Request(path, request.url.encodedQuery, agent)
                        return when (path) {
                            "/hls/master.m3u8" -> MockResponse.Builder().body(MASTER).build()
                            "/hls/media.m3u8" -> MockResponse.Builder().body(MEDIA).build()
                            "/r/media.m3u8" ->
                                MockResponse.Builder()
                                    .code(FOUND)
                                    .addHeader("Location", "/hls/media.m3u8")
                                    .build()
                            "/hls/seg0.ts",
                            "/hls/init.mp4",
                            "/hls/other.ts" -> bytes(segment)
                            "/hls/seg1.ts" -> MockResponse.Builder().code(SERVER_ERROR).build()
                            // Only with what upstream sends, as with an app's own headers.
                            "/hls/auth.ts" ->
                                if (agent == UPSTREAM) bytes(segment)
                                else MockResponse.Builder().code(FORBIDDEN).build()
                            // The core waits for it longer than any test; upstream gets it.
                            "/hls/held.ts" ->
                                if (agent == UPSTREAM) bytes(segment)
                                else
                                    MockResponse.Builder()
                                        .headersDelay(SLOW_SECONDS, TimeUnit.SECONDS)
                                        .build()
                            "/hls/slow.m3u8" ->
                                MockResponse.Builder()
                                    .body(SLOW_MEDIA)
                                    .bodyDelay(BODY_DELAY_SECONDS, TimeUnit.SECONDS)
                                    .build()
                            // Longer than any test waits.
                            "/hls/seg2.ts" ->
                                MockResponse.Builder()
                                    .headersDelay(SLOW_SECONDS, TimeUnit.SECONDS)
                                    .build()
                            "/hls/range.ts" ->
                                MockResponse.Builder()
                                    .code(PARTIAL)
                                    .addHeader("Content-Range", "bytes 0-999/5000")
                                    .body(Buffer().write(segment.copyOf(RANGE_BYTES)))
                                    .build()
                            "/dash/vod.mpd" -> MockResponse.Builder().body(SEGMENT_BASE_MPD).build()
                            // An MPD at a new URL at each refresh, as a live MPD with a Location
                            // that has a token, and the time of its UTCTiming.
                            "/dash/a.mpd" -> MockResponse.Builder().body(MPD_A).build()
                            "/dash/b.mpd" -> MockResponse.Builder().body(MPD_B).build()
                            "/dash/time" -> MockResponse.Builder().body(TIME).build()
                            "/dash/video.mp4" -> rangeOf(VIDEO, request.headers["Range"])
                            else -> MockResponse.Builder().code(NOT_FOUND).build()
                        }
                    }
                }
            start()
        }
    private val core = Core(testConfig())
    private val link = TestLink()
    private val factory =
        P2pHlsDataSourceFactory(core, DefaultHttpDataSource.Factory().setUserAgent(UPSTREAM), link)

    @AfterTest
    fun stop() {
        core.close()
        server.close()
    }

    private fun url(path: String) = server.url(path).toString()

    private fun bytes(data: ByteArray) = MockResponse.Builder().body(Buffer().write(data)).build()

    // The part of [data] that a Range header of "bytes=start-end" asks for.
    private fun rangeOf(data: ByteArray, header: String?): MockResponse {
        val (start, end) = checkNotNull(header).removePrefix("bytes=").split('-').map(String::toInt)
        return MockResponse.Builder()
            .code(PARTIAL)
            .addHeader("Content-Range", "bytes $start-$end/${data.size}")
            .body(Buffer().write(data.copyOfRange(start, end + 1)))
            .build()
    }

    // Reads [range] of /dash/video.mp4 through a DASH source's chunk data source.
    private fun readChunk(range: ByteRange): ByteArray {
        val upstream = DefaultHttpDataSource.Factory().setUserAgent(UPSTREAM)
        val source = P2pDashChunkDataSourceFactory(core, upstream, link).createDataSource()
        val spec = DataSpec(Uri.parse(url("/dash/video.mp4")), range.start, range.length())
        try {
            source.open(spec)
            return DataSourceUtil.readToEnd(source)
        } finally {
            source.close()
        }
    }

    private fun ByteRange.length() = end - start + 1

    // The DASH manifest of SEGMENT_BASE_MPD: the core gets it, and the link its index requests.
    private fun giveMpd() {
        read(C.DATA_TYPE_MANIFEST, "/dash/vod.mpd")
        val parsed =
            DashManifestParser()
                .parse(Uri.parse(url("/dash/vod.mpd")), SEGMENT_BASE_MPD.byteInputStream())
        link.indexes = indexesOf(parsed)
    }

    // Reads [spec] through a data source of [dataType]: its bytes and its URI while it is open.
    private fun read(
        dataType: Int,
        spec: DataSpec,
        listener: TransferListener? = null,
    ): Pair<ByteArray, Uri?> {
        val source = factory.createDataSource(dataType)
        listener?.let(source::addTransferListener)
        try {
            source.open(spec)
            return DataSourceUtil.readToEnd(source) to source.uri
        } finally {
            source.close()
        }
    }

    private fun read(dataType: Int, path: String, listener: TransferListener? = null) =
        read(dataType, DataSpec(Uri.parse(url(path))), listener)

    private fun giveManifests() {
        read(C.DATA_TYPE_MANIFEST, "/hls/master.m3u8")
        read(C.DATA_TYPE_MANIFEST, "/hls/media.m3u8")
    }

    // The user agents of the requests of [path].
    private fun agentsOf(path: String) = requests.filter { it.path == path }.map { it.agent }

    // The queries of the requests of [path].
    private fun queriesOf(path: String) = requests.filter { it.path == path }.map { it.query }

    // The core asked for [path] first, and upstream once, after it.
    private fun assertCoreThenUpstream(path: String) {
        val agents = agentsOf(path)
        assertTrue(agents.firstOrNull().let { it != null && it != UPSTREAM }, "$agents")
        assertEquals(listOf<String?>(UPSTREAM), agents.filter { it == UPSTREAM }, "$agents")
        assertEquals(UPSTREAM, agents.last(), "$agents")
    }

    @Test
    fun aPlaylistReachesTheCoreWithItsUrlAfterRedirects() {
        val (bytes, uri) = read(C.DATA_TYPE_MANIFEST, "/r/media.m3u8")
        assertEquals(MEDIA, String(bytes))
        assertEquals(url("/hls/media.m3u8"), uri.toString())
        // Its segments resolve against the URL after the redirect.
        assertTrue(core.canLoad(url("/hls/seg0.ts")))
    }

    @Test
    fun aSourceWithoutTheCoreKeepsItsPlaylistsAndLoadsFromUpstream() {
        link.isServed = false
        read(C.DATA_TYPE_MANIFEST, "/r/media.m3u8")
        assertEquals(emptyList(), blocking { core.getStreams() }, "not for the core")
        // Kept for a hand-over, by the URL asked for, with its URL after the redirect.
        val kept = assertNotNull(link.kept[url("/r/media.m3u8")])
        assertEquals(url("/hls/media.m3u8"), kept.url)
        assertEquals(url("/r/media.m3u8"), kept.requestedUrl)
        assertEquals(MEDIA, kept.text)
        // The core knows the segment, from when the source had it.
        link.isServed = true
        giveManifests()
        link.isServed = false
        read(C.DATA_TYPE_MEDIA, "/hls/seg0.ts")
        assertEquals(listOf<String?>(UPSTREAM), agentsOf("/hls/seg0.ts"), "upstream only")
    }

    @Test
    fun aServedSourceAsksForADeltaUpdateAsMedia3Does() {
        read(C.DATA_TYPE_MANIFEST, "/hls/media.m3u8?_HLS_msn=5&_HLS_skip=YES&a=b%20c")
        assertEquals(
            listOf<String?>("_HLS_msn=5&_HLS_skip=YES&a=b%20c"),
            queriesOf("/hls/media.m3u8"),
        )
        assertTrue(core.canLoad(url("/hls/seg0.ts")))
        // Kept with no parameters of the reload: each reload replaces the last.
        assertEquals(setOf(url("/hls/media.m3u8?a=b%20c")), link.kept.keys)
    }

    @Test
    fun aSourceThatWaitsForTheCoreAsksForWholePlaylists() {
        link.isServed = false
        read(C.DATA_TYPE_MANIFEST, "/hls/media.m3u8?_HLS_msn=5&_HLS_skip=YES&a=b%20c")
        assertEquals(listOf<String?>("_HLS_msn=5&a=b%20c"), queriesOf("/hls/media.m3u8"))
        assertEquals(setOf(url("/hls/media.m3u8?a=b%20c")), link.kept.keys)
    }

    @Test
    fun aPlaylistOfACancelledLoadDoesNotReachTheCore() {
        val result = CompletableFuture<Result<Pair<ByteArray, Uri?>>>()
        val loader = thread {
            result.complete(runCatching { read(C.DATA_TYPE_MANIFEST, "/hls/slow.m3u8") })
        }
        awaitUntil("upstream requests /hls/slow.m3u8") { agentsOf("/hls/slow.m3u8").isNotEmpty() }
        loader.interrupt()
        result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        assertFalse(core.canLoad(url("/hls/slow0.ts")))
    }

    @Test
    fun aLocalPlaylistDoesNotReachTheCore() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val playlist = File(context.cacheDir, "local.m3u8").apply { writeText(MEDIA) }
        try {
            val source =
                P2pHlsDataSourceFactory(core, DefaultDataSource.Factory(context), link)
                    .createDataSource(C.DATA_TYPE_MANIFEST)
            try {
                source.open(DataSpec(Uri.fromFile(playlist)))
                assertEquals(MEDIA, String(DataSourceUtil.readToEnd(source)))
            } finally {
                source.close()
            }
            val segmentUrl = Uri.fromFile(File(context.cacheDir, "seg0.ts")).toString()
            assertFalse(core.canLoad(segmentUrl))
        } finally {
            playlist.delete()
        }
    }

    @Test
    fun aKnownSegmentComesThroughTheCore() {
        giveManifests()
        val transfers = TransferCounter()
        val (bytes, uri) = read(C.DATA_TYPE_MEDIA, "/hls/seg0.ts", transfers)
        assertContentEquals(segment, bytes)
        assertEquals(url("/hls/seg0.ts"), uri.toString())
        assertFalse(UPSTREAM in agentsOf("/hls/seg0.ts"), "no request from upstream")
        assertEquals(listOf(1, 1, SEGMENT_BYTES, 1), transfers.counts())
    }

    @Test
    fun theEngineMeterGetsTheCoreBandwidthInPlaceOfTheTransfer() {
        giveManifests()
        val inner = FixedMeter()
        val meter = CoreBandwidthMeter(inner)
        val transfers = TransferCounter()
        val source = factory.createDataSource(C.DATA_TYPE_MEDIA)
        source.addTransferListener(meter.transferListener)
        source.addTransferListener(transfers)
        try {
            source.open(DataSpec(Uri.parse(url("/hls/seg0.ts"))))
            DataSourceUtil.readToEnd(source)
        } finally {
            source.close()
        }
        assertEquals(listOf(1, 1, SEGMENT_BYTES, 1), transfers.counts(), "a plain listener")
        assertTrue(inner.ends.isEmpty(), "the inner meter did not time it")
        val estimate = meter.bitrateEstimate
        assertTrue(
            estimate > 0 && estimate != FixedMeter.BITRATE,
            "the core's bandwidth: $estimate",
        )
    }

    @Test
    fun aByteRangeSegmentReachesTheCoreWithItsRange() {
        giveManifests()
        val spec = DataSpec(Uri.parse(url("/hls/range.ts")), 0, RANGE_BYTES.toLong())
        assertContentEquals(segment.copyOf(RANGE_BYTES), read(C.DATA_TYPE_MEDIA, spec).first)
        assertFalse(UPSTREAM in agentsOf("/hls/range.ts"), "no request from upstream")
    }

    @Test
    fun anInitSegmentAndAnUnknownSegmentGoUpstream() {
        giveManifests()
        for (path in listOf("/hls/init.mp4", "/hls/other.ts")) {
            assertContentEquals(segment, read(C.DATA_TYPE_MEDIA, path).first)
            assertEquals(listOf<String?>(UPSTREAM), agentsOf(path), path)
        }
    }

    @Test
    fun aSegmentThatTheCoreFailsComesFromUpstream() {
        giveManifests()
        val transfers = TransferCounter()
        assertContentEquals(segment, read(C.DATA_TYPE_MEDIA, "/hls/auth.ts", transfers).first)
        assertCoreThenUpstream("/hls/auth.ts")
        assertTrue(transfers.balanced(), "each transfer ends: ${transfers.counts()}")
        assertEquals(SEGMENT_BYTES, transfers.counts()[2])
    }

    @Test
    fun aSegmentThatTheCoreAbortsComesFromUpstream() {
        giveManifests()
        val held = CompletableFuture<Result<Pair<ByteArray, Uri?>>>()
        thread { held.complete(runCatching { read(C.DATA_TYPE_MEDIA, "/hls/held.ts") }) }
        awaitUntil("the core requests /hls/held.ts") { agentsOf("/hls/held.ts").isNotEmpty() }
        // A load of the same stream type, as of a second rendition: the core aborts the first.
        assertContentEquals(segment, read(C.DATA_TYPE_MEDIA, "/hls/seg0.ts").first)
        assertContentEquals(segment, held.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).getOrThrow().first)
        assertCoreThenUpstream("/hls/held.ts")
    }

    @Test
    fun aSegmentThatFailsEverywhereFailsTheOpen() {
        giveManifests()
        val transfers = TransferCounter()
        assertFailsWith<HttpDataSource.InvalidResponseCodeException> {
            read(C.DATA_TYPE_MEDIA, "/hls/seg1.ts", transfers)
        }
        assertCoreThenUpstream("/hls/seg1.ts")
        assertTrue(transfers.balanced(), "each transfer ends: ${transfers.counts()}")
    }

    @Test
    fun anInterruptAbortsTheCoreLoad() {
        giveManifests()
        val result = CompletableFuture<Result<Pair<ByteArray, Uri?>>>()
        val loader = thread {
            result.complete(runCatching { read(C.DATA_TYPE_MEDIA, "/hls/seg2.ts") })
        }
        awaitUntil("the core requests /hls/seg2.ts") { agentsOf("/hls/seg2.ts").isNotEmpty() }
        loader.interrupt()
        val failure = result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()
        assertIs<InterruptedIOException>(failure)
    }

    @Test
    fun aDashSourceKeepsItsLatestMpdOnly() {
        val responses = listOf("/dash/a.mpd" to MPD_A, "/dash/time" to TIME, "/dash/b.mpd" to MPD_B)
        for ((path, body) in responses + ("/dash/time" to TIME)) {
            val source =
                ManifestDataSource(
                    core,
                    DefaultHttpDataSource.Factory().createDataSource(),
                    link,
                    isDash = true,
                )
            try {
                source.open(DataSpec(Uri.parse(url(path))))
                // Media3 gets each response whole, the time too.
                assertEquals(body, String(DataSourceUtil.readToEnd(source), Charsets.UTF_8), path)
            } finally {
                source.close()
            }
        }
        assertEquals(listOf(MPD_B), link.kept.values.map { it.text }, "one MPD, the latest")
    }

    @Test
    fun anIndexThatLeftTheManifestIsDropped() {
        val video = url("/dash/video.mp4")
        val other = url("/dash/other.mp4")
        val indexes =
            mutableMapOf(
                (video to INIT_AND_INDEX) to SegmentIndex(video, INIT_AND_INDEX, ByteArray(0)),
                (other to INIT_AND_INDEX) to SegmentIndex(other, INIT_AND_INDEX, ByteArray(0)),
            )
        val requests = listOf(IndexRequest(video, INDEX_START, SIDX_BYTES.toLong()))
        retainIndexesOf(indexes, requests)
        assertEquals(listOf(video to INIT_AND_INDEX), indexes.keys.toList())
    }

    @Test
    fun aSegmentBaseIndexLoadsWholeAndReachesTheCore() {
        giveMpd()
        val video = url("/dash/video.mp4")
        assertFalse(core.canLoad(video, FIRST_SUBSEGMENT), "before the index")
        // Media3 loads the init segment and the index in one request.
        assertContentEquals(
            VIDEO.copyOf(INIT_AND_INDEX.length().toInt()),
            readChunk(INIT_AND_INDEX),
        )
        assertEquals(listOf<String?>(UPSTREAM), agentsOf("/dash/video.mp4"), "once, upstream")
        val index = link.keptIndexes.single()
        assertEquals(video to INIT_AND_INDEX, index.url to index.range, "kept for the hand-over")
        assertEquals(2, link.manifests.last().streams.single().segmentCount, "the core's answer")
        assertTrue(core.canLoad(video, FIRST_SUBSEGMENT), "after the index")
        // A segment of it, then, through the core.
        assertContentEquals(
            VIDEO.copyOfRange(FIRST_SUBSEGMENT.start.toInt(), FIRST_SUBSEGMENT.end.toInt() + 1),
            readChunk(FIRST_SUBSEGMENT),
        )
        assertTrue(agentsOf("/dash/video.mp4").last() != UPSTREAM, "the segment from the core")
    }

    @Test
    fun aSourceWithoutTheCoreKeepsItsIndex() {
        giveMpd()
        // The core's answer to the MPD.
        val answers = link.manifests.size
        link.isServed = false
        readChunk(INIT_AND_INDEX)
        assertEquals(1, link.keptIndexes.size, "kept for the hand-over")
        assertEquals(answers, link.manifests.size, "not given to the core")
        assertFalse(core.canLoad(url("/dash/video.mp4"), FIRST_SUBSEGMENT))
    }

    @Test
    fun anInitSegmentAloneIsNotAnIndex() {
        giveMpd()
        readChunk(ByteRange(0, INDEX_START - 1))
        assertEquals(emptyList(), link.keptIndexes.toList())
        assertEquals(listOf<String?>(UPSTREAM), agentsOf("/dash/video.mp4"))
    }

    @Test
    fun otherRequestsGoUpstreamUntouched() {
        for (type in listOf(C.DATA_TYPE_DRM, C.DATA_TYPE_STEERING_MANIFEST, C.DATA_TYPE_UNKNOWN)) {
            assertIs<DefaultHttpDataSource>(factory.createDataSource(type), "type $type")
        }
    }

    // Counts a data source's reports: initializing, start, bytes, end.
    private class TransferCounter : TransferListener {
        private var initializing = 0
        private var start = 0
        private var bytes = 0
        private var end = 0

        fun counts() = listOf(initializing, start, bytes, end)

        fun balanced() = start == end

        override fun onTransferInitializing(
            source: DataSource,
            dataSpec: DataSpec,
            isNetwork: Boolean,
        ) {
            if (isNetwork) initializing++
        }

        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            if (isNetwork) start++
        }

        override fun onBytesTransferred(
            source: DataSource,
            dataSpec: DataSpec,
            isNetwork: Boolean,
            bytesTransferred: Int,
        ) {
            if (isNetwork) bytes += bytesTransferred
        }

        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            if (isNetwork) end++
        }
    }

    private data class Request(val path: String, val query: String?, val agent: String?)

    private companion object {
        const val UPSTREAM = "upstream"
        const val BODY_DELAY_SECONDS = 1L
        const val FORBIDDEN = 403
        const val SLOW_SECONDS = 60L
        const val SEGMENT_BYTES = 100_000
        const val RANGE_BYTES = 1000
        const val PATTERN = 251
        const val FOUND = 302
        const val PARTIAL = 206
        const val SERVER_ERROR = 500
        const val MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-MAP:URI=\"init.mp4\"\n" +
                "#EXTINF:4.0,\nseg0.ts\n#EXTINF:4.0,\nseg1.ts\n#EXTINF:4.0,\nseg2.ts\n" +
                "#EXTINF:4.0,\n#EXT-X-BYTERANGE:1000@0\nrange.ts\n#EXTINF:4.0,\nauth.ts\n" +
                "#EXTINF:4.0,\nheld.ts\n#EXT-X-ENDLIST\n"
        // DASH: video.mp4 of one SegmentBase representation, whose index (a sidx box of two 4 s
        // segments of 1000 bytes, 56 bytes) follows its init segment, here one free box.
        const val INDEX_START = 100L
        const val SIDX_BYTES = 56
        // The sidx's timescale, and each subsegment's size, length (4 s) and stream access point.
        const val TIMESCALE = 1000
        const val SUBSEGMENT_BYTES = 1000
        const val SUBSEGMENT_TICKS = 4000
        const val SAP = 0x90000000.toInt()
        val INIT_AND_INDEX = ByteRange(0, INDEX_START + SIDX_BYTES - 1)
        val FIRST_SUBSEGMENT =
            ByteRange(INIT_AND_INDEX.end + 1, INIT_AND_INDEX.end + SUBSEGMENT_BYTES)
        val VIDEO: ByteArray =
            ByteBuffer.allocate(INIT_AND_INDEX.end.toInt() + 1 + 2 * SUBSEGMENT_BYTES)
                .apply {
                    putInt(INDEX_START.toInt()).put("free".toByteArray())
                    position(INDEX_START.toInt())
                    putInt(SIDX_BYTES).put("sidx".toByteArray()).putInt(0)
                    // reference_ID, timescale, earliest presentation time, first offset, count.
                    putInt(1).putInt(TIMESCALE).putInt(0).putInt(0).putShort(0).putShort(2)
                    repeat(2) { putInt(SUBSEGMENT_BYTES).putInt(SUBSEGMENT_TICKS).putInt(SAP) }
                    while (hasRemaining()) put((position() % PATTERN).toByte())
                }
                .array()
        val SEGMENT_BASE_MPD =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT8S" minBufferTime="PT2S">
              <Period><AdaptationSet mimeType="video/mp4">
                <Representation id="v" bandwidth="1000000" codecs="avc1.4d401f" width="1280" height="720">
                  <BaseURL>video.mp4</BaseURL>
                  <SegmentBase indexRange="100-155"><Initialization range="0-99"/></SegmentBase>
                </Representation>
              </AdaptationSet></Period>
            </MPD>
            """
                .trimIndent()
        val MPD_A = SEGMENT_BASE_MPD.replace("<Period>", "<Period id=\"a\">")
        val MPD_B = SEGMENT_BASE_MPD.replace("<Period>", "<Period id=\"b\">")
        const val TIME = "2026-12-18T10:00:00.000Z"
        const val SLOW_MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:4.0,\nslow0.ts\n#EXT-X-ENDLIST\n"
    }
}
