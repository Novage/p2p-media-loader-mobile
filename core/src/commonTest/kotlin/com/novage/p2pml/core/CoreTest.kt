package com.novage.p2pml.core

import com.novage.p2pml.engine.JsEngine
import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TIMEOUT
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestServer
import com.novage.p2pml.testing.currentThread
import com.novage.p2pml.testing.get
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.io.writeString

// The public Core end to end: the engine's glue around the real core, and a local
// server. The rules of the glue are tested in native/test/js/player_test.js.
// One test for each rule of the core.
@Suppress("TooManyFunctions", "LargeClass")
class CoreTest {
    private val segment = ByteArray(SEGMENT_BYTES) { (it % PATTERN).toByte() }
    private val server = TestServer {
        when (request.path) {
            "/seg0.ts",
            "/audio0.ts" -> respond(segment)
            "/seg1.ts" -> respond(status = SERVER_ERROR)
            // Longer than any test waits.
            "/seg2.ts" -> awaitCancellation()
            "/range.ts" -> respondRange()
            // Only with the app's token, and the core's range.
            "/signed.ts" ->
                if (
                    request.headers["X-Token"] == "1" && request.headers["Range"] == "bytes=0-999"
                ) {
                    respondRange()
                } else {
                    respond(status = FORBIDDEN)
                }
            else -> respond(status = NOT_FOUND)
        }
    }

    private suspend fun Exchange.respondRange() =
        respond(ByteArray(RANGE_BYTES), PARTIAL, listOf("Content-Range" to "bytes 0-999/5000"))

    private val lines = TestQueue<String>()
    private var engine: JsEngine? = null

    private val core =
        Core(testConfig()) {
            JsEngine("test-agent") { _, message -> lines.put(message) }.also { engine = it }
        }

    @AfterTest
    fun stop() {
        core.close()
        assertTrue(assertNotNull(engine).awaitClosed(TIMEOUT))
        server.close()
        assertEquals(emptyList(), lines.all(), "no engine line")
    }

    private fun url(path: String) = server.url(path)

    // As a player: the master and the media playlist as they came.
    private fun giveManifests(target: Core = core): Unit = runBlocking {
        target.processManifest(url("/master.m3u8"), data = MASTER)
        target.processManifest(url("/media.m3u8"), data = MEDIA)
    }

    // Loads in the background, so that the test can abort or destroy; it ends with the test's core.
    private fun loadInBackground(path: String): Deferred<Result<SegmentResponse>> =
        CoroutineScope(ioDispatcher).async { runCatching { core.loadSegment(url(path)) } }

    private fun Deferred<Result<SegmentResponse>>.failure(): Throwable =
        assertNotNull(get().exceptionOrNull())

    // The thread on which the engine runs JS and its tasks.
    private fun threadOf(engine: JsEngine?): Any {
        val thread = CompletableDeferred<Any>()
        assertNotNull(engine).post { thread.complete(currentThread()) }
        return thread.get()
    }

    @Test
    fun theCoresEventsReachItsListenersOffTheEngineThread() {
        val added = TestQueue<Pair<Any, StreamAddedDetails>>()
        val loaded = TestQueue<SegmentLoadDetails>()
        val config = CompletableDeferred<CoreConfig>()
        core.addEventListener(CoreEvent.OnStreamAdded) {
            added.put(currentThread() to it)
        }
        core.addEventListener(CoreEvent.OnSegmentLoaded) { details ->
            // Not on the core's thread: a listener can call the core.
            config.complete(runBlocking { core.getConfig() })
            loaded.put(details)
        }
        giveManifests()
        val (thread, stream) = added.next()
        assertNotEquals(threadOf(engine), thread)
        assertEquals(url("/media.m3u8"), stream.stream.runtimeId)
        assertEquals(StreamType.MAIN, stream.stream.type)
        runBlocking { core.loadSegment(url("/seg0.ts")) }
        val details = loaded.next()
        assertEquals(url("/seg0.ts"), details.segment.url)
        assertEquals(SEGMENT_BYTES.toLong(), details.bytesLength)
        assertEquals(DownloadSource.HTTP, details.downloadSource)
        val fromListener = config.get()
        assertEquals(SWARM_ID, fromListener.mainStream?.swarmId, "a call to the core in a listener")
    }

    @Test
    fun aRemovedListenerHasNoEventAndAThrowingOneStopsNoOther() {
        val after = TestQueue<StreamAddedDetails>()
        val removedCalls = atomic(0)
        val removed = CoreEventListener<StreamAddedDetails> { removedCalls.incrementAndGet() }
        // An Error, not only an Exception: an app's TODO() or assert.
        core.addEventListener(CoreEvent.OnStreamAdded) {
            throw AssertionError("a listener's failure")
        }
        // An app's exception whose text throws too.
        core.addEventListener(CoreEvent.OnStreamAdded) { throw TextlessException() }
        core.addEventListener(CoreEvent.OnStreamAdded, removed)
        core.addEventListener(CoreEvent.OnStreamAdded) { after.put(it) }
        core.removeEventListener(CoreEvent.OnStreamAdded, removed)
        giveManifests()
        // After the stack traces of the two failures.
        after.next(TRACE_TIMEOUT)
        assertEquals(0, removedCalls.value, "the removed listener")
        // The failure is a line of the engine's log.
        val line = lines.next()
        assertTrue("a listener's failure" in line, "the line: $line")
        // With its class, where its text throws.
        val textless = lines.next()
        assertTrue("TextlessException" in textless, "the line: $textless")
    }

    private class TextlessException : RuntimeException() {
        override val message: String
            get() = error("no text")
    }

    @Test
    fun theEventsStayInOrderAndNoneComesAfterTheClose() {
        val warnings = TestQueue<String>()
        val hub = EventHub(subscribe = { _, _ -> }, warn = warnings::put)
        val seen = TestQueue<Long>()
        val running = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        hub.add(CoreEvent.OnChunkDownloaded) { details ->
            seen.put(details.bytesLength)
            if (details.bytesLength == LAST_EVENT) {
                running.complete(Unit)
                release.get()
            }
        }
        for (number in 0..LAST_EVENT) hub.post("onChunkDownloaded", """{"bytesLength":$number}""")
        running.get()
        assertEquals((0..LAST_EVENT).toList(), seen.all())
        // Waits behind the event that is delivered now.
        hub.post("onChunkDownloaded", """{"bytesLength":1}""")
        hub.close()
        release.complete(Unit)
        hub.post("onChunkDownloaded", """{"bytesLength":2}""")
        assertEquals(null, seen.nextOrNull(NO_EVENT), "after the close")
        assertEquals(emptyList(), warnings.all())
    }

    @Test
    fun getConfigGivesTheGivenSettingsAndTheDefaults() {
        val config = runBlocking { core.getConfig() }
        // As the JS core's: the stream settings of each stream type.
        val main = assertNotNull(config.mainStream)
        assertEquals(SWARM_ID, main.swarmId, "a quote crosses JSON")
        assertEquals(0.0, main.httpDownloadTimeWindow)
        assertEquals(emptyList(), main.announceTrackers)
        assertEquals(DEFAULT_HTTP_TRIES, main.httpErrorRetries, "a default")
        assertEquals(SWARM_ID, assertNotNull(config.secondaryStream).swarmId)
    }

    @Test
    fun theAppsMemoryLimitWinsOverTheDefault() {
        fun limitOf(core: Core) = runBlocking { core.getConfig() }.segmentMemoryStorageLimit
        withCore(testConfig(), DEFAULT_MEMORY_MIB) {
            assertEquals(DEFAULT_MEMORY_MIB, limitOf(it), "no limit of the app")
        }
        val config = testConfig().apply { segmentMemoryStorageLimit = MEMORY_MIB }
        withCore(config, DEFAULT_MEMORY_MIB) {
            assertEquals(MEMORY_MIB, limitOf(it), "a limit of the app")
        }
    }

    @Test
    fun theStreamsAndTheirSegmentsComeFromTheCore() {
        giveManifests()
        val stream = runBlocking { core.getStreams() }.single()
        assertEquals(url("/media.m3u8"), stream.runtimeId)
        assertEquals(StreamType.MAIN, stream.type)
        assertEquals(SWARM_ID, stream.swarmId)
        assertEquals(stream, runBlocking { core.getStream(url("/media.m3u8")) })
        assertEquals(null, runBlocking { core.getStream(url("/other.m3u8")) }, "an unknown stream")
        assertTrue(runBlocking { core.hasSegment(url("/seg1.ts")) })
        assertFalse(runBlocking { core.hasSegment(url("/other.ts")) }, "an unknown URL")
        assertTrue(runBlocking { core.hasSegment(url("/range.ts"), RANGE) })
        assertFalse(runBlocking { core.hasSegment(url("/range.ts"), OTHER_RANGE) }, "another range")
    }

    @Test
    fun applyDynamicConfigChangesOnlyTheSettingsThatItSets() {
        core.applyDynamicConfig(
            DynamicCoreConfig().apply {
                isP2PDisabled = true
                mainStream = DynamicStreamConfig().apply { httpErrorRetries = MAIN_HTTP_TRIES }
            }
        )
        val config = runBlocking { core.getConfig() }
        val main = assertNotNull(config.mainStream)
        val secondary = assertNotNull(config.secondaryStream)
        assertEquals(true, main.isP2PDisabled, "for both stream types")
        assertEquals(true, secondary.isP2PDisabled, "for both stream types")
        assertEquals(MAIN_HTTP_TRIES, main.httpErrorRetries, "for the main stream")
        assertEquals(DEFAULT_HTTP_TRIES, secondary.httpErrorRetries, "not for the secondary one")
        assertEquals(0.0, main.httpDownloadTimeWindow, "a setting that it does not set")
        assertEquals(SWARM_ID, main.swarmId)
    }

    @Test
    fun applyDynamicConfigDoesNotChangeTheSettingsThatTheCoreReadsOnce() {
        // A StreamConfig in place of a DynamicStreamConfig has them.
        val stream =
            StreamConfig().apply {
                isP2PUploadDisabled = true
                announceTrackers = listOf("wss://tracker.example.com")
                swarmId = "other"
            }
        core.applyDynamicConfig(DynamicCoreConfig().apply { mainStream = stream })
        val main = assertNotNull(runBlocking { core.getConfig() }.mainStream)
        assertEquals(true, main.isP2PUploadDisabled, "a dynamic setting")
        assertEquals(emptyList(), main.announceTrackers)
        assertEquals(SWARM_ID, main.swarmId)
    }

    private var ownEngine: JsEngine? = null

    // Runs [test] with a core of its own, made with [config], and closes it.
    private fun withCore(
        config: CoreConfig,
        defaultMemoryLimit: Double? = null,
        test: (Core) -> Unit,
    ) {
        Core(config, defaultMemoryLimit) {
                JsEngine("test-agent") { _, message -> lines.put(message) }.also { ownEngine = it }
            }
            .use(test)
        // Its lines too, before stop() reads them.
        assertTrue(assertNotNull(ownEngine).awaitClosed(TIMEOUT))
    }

    @Test
    fun setManifestResponseUrlNamesTheSwarm() {
        // No configured swarmId, which would win.
        withCore(testConfig().apply { swarmId = null }) { named ->
            named.setManifestResponseUrl("https://cdn.example.com/show/index.m3u8?token=1")
            giveManifests(named)
            val stream = runBlocking { named.getStreams() }.single()
            assertEquals("https://cdn.example.com/show/index.m3u8", stream.swarmId)
        }
    }

    @Test
    fun functionsOfTheSettingsNameTheSwarmAndTheStreams() {
        val swarmContexts = TestQueue<SwarmIdContext>()
        val built = TestQueue<StreamIdBuilderContext>()
        // One function for both stream types: called once for each source.
        val swarm = SwarmIdFunction { swarmContexts.put(it).let { "show-42" } }
        val builder = StreamIdBuilder { context ->
            built.put(context)
            if (context.streamType == StreamType.MAIN) "video" else null
        }
        val config =
            testConfig().apply {
                swarmId = null
                streamIdBuilder = builder
                mainStream = StreamConfig().apply { swarmIdFunction = swarm }
                secondaryStream = StreamConfig().apply { swarmIdFunction = swarm }
            }
        withCore(config) { show ->
            val requested = url("/master.m3u8?id=42")
            fun giveShow() {
                runBlocking {
                    show.processManifest(url("/master.m3u8"), requested, MASTER_WITH_AUDIO)
                    show.processManifest(url("/media.m3u8"), data = MEDIA)
                    show.processManifest(url("/audio.m3u8"), data = AUDIO)
                }
            }
            giveShow()
            val (video, audio) = runBlocking { show.getStreams() }
            assertEquals(listOf("show-42", "show-42"), listOf(video.swarmId, audio.swarmId))
            assertEquals(
                listOf(SwarmIdContext(url("/master.m3u8"), requested)),
                swarmContexts.all(),
            )
            assertEquals("video", video.streamId)
            assertEquals("secondary0", audio.streamId, "null keeps the default")
            val context = built.all().first { it.streamType == StreamType.MAIN }
            assertEquals("show-42", context.swarmId)
            assertEquals(url("/media.m3u8"), context.runtimeId)
            assertEquals("main0", context.defaultStreamId)
            assertEquals(0, context.index)
            assertEquals(BANDWIDTH, context.properties.bitrate)
            val manifest = assertNotNull(context.manifest)
            assertEquals(requested, manifest.url)
            assertEquals(MASTER_WITH_AUDIO, manifest.text)
            assertEquals(
                listOf(StreamType.MAIN to "main0", StreamType.SECONDARY to "secondary0"),
                manifest.streams.map { it.streamType to it.defaultStreamId },
            )
            // The next source asks again.
            show.destroy()
            giveShow()
            assertEquals(1, swarmContexts.all().size)
            // getConfig gives the given functions back.
            val main = assertNotNull(runBlocking { show.getConfig() }.mainStream)
            assertSame(swarm, main.swarmIdFunction)
            assertSame(builder, main.streamIdBuilder)
        }
    }

    @Test
    fun aSegmentFilterKeepsSegmentsOffP2P() {
        val contexts = TestQueue<SegmentFilterContext>()
        val filter = SegmentFilter { context ->
            contexts.put(context)
            when {
                context.url.endsWith("/seg1.ts") -> false
                // An Error too.
                context.url.endsWith("/seg2.ts") -> TODO("the filter failed")
                else -> true
            }
        }
        withCore(testConfig().apply { segmentFilter = filter }) { filtered ->
            runBlocking { filtered.processManifest(url("/media.m3u8"), data = MEDIA_WITH_CUE) }
            assertTrue(runBlocking { filtered.hasSegment(url("/seg0.ts")) }, "shared")
            assertFalse(runBlocking { filtered.hasSegment(url("/seg1.ts")) }, "kept off P2P")
            assertFalse(
                runBlocking { filtered.isSegmentLoadable(url("/seg1.ts")) },
                "the player loads it",
            )
            assertFalse(
                runBlocking { filtered.hasSegment(url("/seg2.ts")) },
                "a throw keeps it off P2P",
            )
            val seen = contexts.all()
            val cue = seen.first { it.url == url("/seg1.ts") }
            assertEquals(StreamType.MAIN, cue.streamType)
            assertEquals(url("/media.m3u8"), cue.runtimeId)
            assertEquals(HlsSegmentMarkers(true, "30", null, null), cue.hls)
            val range = seen.first { it.url == url("/range.ts") }
            assertEquals(RANGE, range.byteRange)
            assertEquals(
                LAST_START to LAST_START + SEGMENT_SECONDS,
                range.startTime to range.endTime,
            )
        }
    }

    @Test
    fun aSwarmIdFunctionThatThrowsFailsTheRegistration() {
        val calls = atomic(0)
        val config =
            testConfig().apply {
                swarmId = null
                swarmIdFunction = SwarmIdFunction {
                    if (calls.incrementAndGet() == 1) error("no id")
                    throw TextlessException()
                }
            }
        withCore(config) { failing ->
            val errors = TestQueue<StreamRegistrationErrorDetails>()
            failing.addEventListener(CoreEvent.OnStreamRegistrationError) { errors.put(it) }
            giveManifests(failing)
            assertEquals(emptyList(), runBlocking { failing.getStreams() })
            val error = errors.next().error
            assertEquals("no id", error.message, "the throw's text")
            // The next source: an exception whose text throws gives its class.
            failing.destroy()
            giveManifests(failing)
            assertEquals(emptyList(), runBlocking { failing.getStreams() })
            val next = errors.next().error
            assertEquals(TextlessException::class.qualifiedName, next.message)
        }
    }

    @Test
    fun aFunctionCannotWaitForTheCore() {
        lateinit var waiting: Core
        val failures = TestQueue<Throwable>()
        val filter = SegmentFilter {
            runCatching { runBlocking { waiting.getStreams() } }
                .exceptionOrNull()
                ?.let(failures::put)
            true
        }
        withCore(testConfig().apply { segmentFilter = filter }) {
            waiting = it
            giveManifests(waiting)
            assertIs<IllegalStateException>(failures.next())
            // The core goes on.
            assertEquals(1, runBlocking { waiting.getStreams() }.size)
        }
    }

    @Test
    fun aConfigCannotHaveBothFormsOfSwarmId() {
        assertFailsWith<IllegalArgumentException> {
            Core(testConfig().apply { swarmIdFunction = SwarmIdFunction { "x" } }) {
                error("not made")
            }
        }
        // A stream type's own over the one for both: allowed.
        val swarm = SwarmIdFunction { "x" }
        val config =
            testConfig().apply { mainStream = StreamConfig().apply { swarmIdFunction = swarm } }
        Core(config) { null }
            .use { fallback ->
                val given = runBlocking { fallback.getConfig() }
                val main = assertNotNull(given.mainStream)
                assertEquals(null to swarm, main.swarmId to main.swarmIdFunction)
                val secondary = assertNotNull(given.secondaryStream)
                assertEquals(SWARM_ID to null, secondary.swarmId to secondary.swarmIdFunction)
            }
    }

    @Test
    fun aDynamicConfigSendsNoStaticFunction() {
        val json =
            DynamicCoreConfig()
                .apply {
                    mainStream =
                        StreamConfig().apply {
                            segmentFilter = SegmentFilter { false }
                            httpRequestSetup = HttpRequestSetup { null }
                        }
                }
                .toJson(FunctionTable())
        val main = assertNotNull(json.objectOrNull("mainStream"))
        assertFalse("segmentFilter" in main)
        assertTrue("httpRequestSetup" in main)
    }

    @Test
    fun httpRequestSetupGivesTheCoresRequestTheAppsUrlAndHeaders() {
        val contexts = TestQueue<HttpRequestSetupContext>()
        val threads = TestQueue<Any>()
        val setup = HttpRequestSetup { context ->
            contexts.put(context)
            threads.put(currentThread())
            when {
                context.segmentUrl.endsWith("/range.ts") ->
                    HttpRequest(url("/signed.ts?t=1"), mapOf("X-Token" to "1"))
                context.segmentUrl.endsWith("/seg1.ts") -> error("no token")
                else -> null
            }
        }
        withCore(testConfig().apply { httpRequestSetup = setup }) { signed ->
            giveManifests(signed)
            assertEquals(
                RANGE_BYTES,
                runBlocking { signed.loadSegment(url("/range.ts"), RANGE) }.data.size,
            )
            assertEquals(
                HttpRequestSetupContext(
                    url("/range.ts"),
                    RANGE,
                    RequestByteRange(RANGE.start, RANGE.end),
                ),
                contexts.next(),
            )
            assertNotEquals(threadOf(ownEngine), threads.next(), "off the engine thread")
            // null keeps the core's request.
            assertContentEquals(segment, runBlocking { signed.loadSegment(url("/seg0.ts")) }.data)
            // A throw fails that request.
            assertFailsWith<CoreRequestError> {
                runBlocking { signed.loadSegment(url("/seg1.ts")) }
            }
            assertSame(
                setup,
                assertNotNull(runBlocking { signed.getConfig() }.mainStream).httpRequestSetup,
            )
        }
    }

    @Test
    fun applyDynamicConfigSetsTheAsyncFunctions() {
        val tokens = TestQueue<String>()
        giveManifests()
        core.applyDynamicConfig(
            DynamicCoreConfig().apply {
                mainStream =
                    StreamConfig().apply {
                        httpRequestSetup = HttpRequestSetup { context ->
                            tokens.put(context.segmentUrl)
                            null
                        }
                        // Static: not in a change.
                        segmentFilter = SegmentFilter { false }
                    }
            }
        )
        assertContentEquals(segment, runBlocking { core.loadSegment(url("/seg0.ts")) }.data)
        assertEquals(listOf(url("/seg0.ts")), tokens.all())
        assertTrue(
            runBlocking { core.hasSegment(url("/seg0.ts")) },
            "the static filter did not come",
        )
    }

    @Test
    fun aValidatorGetsTheSegmentsBytesOnAThreadOfItsOwn() {
        val failures = TestQueue<Throwable>()
        val threads = TestQueue<Any>()
        val table = FunctionTable(failed = failures::put)
        val contexts = TestQueue<P2PSegmentContext>()
        val marker =
            table.marker(
                P2PSegmentValidator { context ->
                    contexts.put(context)
                    threads.put(currentThread())
                    context.data.size == 2
                }
            )
        val number = marker.long("function").toInt()
        val answers = TestQueue<String>()
        val json = """{"url":"https://example.com/seg0.ts","byteRange":{"start":0,"end":1}}"""
        try {
            table.callAsync(number, json, byteArrayOf(1, 2), answers::put)
            assertEquals("""{"value":true}""", answers.next())
            val context = contexts.next()
            assertEquals(ByteRange(0, 1), context.byteRange)
            assertContentEquals(byteArrayOf(1, 2), context.data)
            assertNotEquals(
                currentThread(),
                threads.next(),
                "off the caller's thread",
            )
            // A throw of the answer's send stays on its thread, which would end the app.
            table.callAsync(number, json, null) { error("send failed") }
            val failure = failures.next()
            assertEquals("send failed", failure.message)
            // A number that the table does not have still answers: JS waits for it.
            table.callAsync(number + 1, json, null, answers::put)
            assertEquals(
                """{"error":"no such function"}""",
                answers.next(),
            )
            // After the close, no answer: JS takes none.
            table.close()
            table.callAsync(number, json, byteArrayOf(1, 2), answers::put)
            assertEquals(null, answers.nextOrNull(NO_EVENT))
        } finally {
            table.close()
        }
    }

    @Test
    fun asyncFunctionsRunAtTheSameTime() {
        // Each waits for the other: one thread for both would wait for good.
        val started = atomic(0)
        val both = CompletableDeferred<Unit>()
        val table = FunctionTable()
        val number =
            table
                .marker(
                    P2PSegmentValidator {
                        if (started.incrementAndGet() == 2) both.complete(Unit)
                        both.get()
                        true
                    }
                )
                .long("function")
                .toInt()
        val answers = TestQueue<String>()
        try {
            repeat(2) { table.callAsync(number, "{}", null, answers::put) }
            repeat(2) {
                assertEquals(
                    """{"value":true}""",
                    answers.next(),
                )
            }
        } finally {
            table.close()
        }
    }

    @Test
    fun aSegmentComesThroughTheCore() {
        giveManifests()
        assertTrue(runBlocking { core.isSegmentLoadable(url("/seg0.ts")) })
        val response = runBlocking { core.loadSegment(url("/seg0.ts")) }
        assertContentEquals(segment, response.data)
        assertTrue(response.bandwidth > 0, "bandwidth ${response.bandwidth}")
        assertEquals(StreamType.MAIN, response.streamType)
    }

    @Test
    fun aSegmentOfAnAudioRenditionIsOfASecondaryStream() {
        val response = runBlocking {
            core.processManifest(url("/master.m3u8"), data = MASTER_WITH_AUDIO)
            core.processManifest(url("/media.m3u8"), data = MEDIA)
            core.processManifest(url("/audio.m3u8"), data = AUDIO)
            core.loadSegment(url("/audio0.ts"))
        }
        assertContentEquals(segment, response.data)
        assertEquals(StreamType.SECONDARY, response.streamType)
    }

    @Test
    fun aManifestGivesItsStreamsAndALiveOneItsPlacement() {
        assertEquals(
            ProcessedManifest(emptyList(), null),
            runBlocking { core.processManifest(url("/master.m3u8"), data = MASTER) },
            "a master playlist lists no segments",
        )
        val vod =
            assertNotNull(runBlocking { core.processManifest(url("/media.m3u8"), data = MEDIA) })
        assertEquals(null, vod.liveDelay, "no placement for VOD")
        val stream = vod.streams.single()
        assertEquals(url("/media.m3u8"), stream.key)
        assertEquals(StreamType.MAIN, stream.type)
        assertEquals(false, stream.isLive)
        assertEquals(VOD_SEGMENTS, stream.segmentCount)
        core.destroy()
        runBlocking { core.processManifest(url("/live/master.m3u8"), data = MASTER) }
        val live =
            assertNotNull(
                runBlocking { core.processManifest(url("/live/media.m3u8"), data = LIVE) }
            )
        assertEquals(true, live.streams.single().isLive)
        assertEquals(LIVE_SPAN, live.streams.single().let { it.end - it.start }, "its bounds")
        // The core's rules for 10 segments of 4 s.
        assertEquals(LIVE_PLACEMENT, live.liveDelay)
    }

    @Test
    fun anMpdGivesItsStreamsAndALiveOneItsPlacement() {
        val live =
            assertNotNull(runBlocking { core.processManifest(url("/live.mpd"), data = LIVE_MPD) })
        val stream = live.streams.single()
        assertEquals(StreamType.MAIN, stream.type)
        assertEquals(true, stream.isLive)
        assertEquals(LIVE_SPAN, stream.end - stream.start, "its bounds")
        // The core's rules for 10 segments of 4 s, as for HLS.
        assertEquals(LIVE_PLACEMENT, live.liveDelay)
        assertTrue(runBlocking { core.isSegmentLoadable(url("/v-36.m4s")) }, "a segment of it")
    }

    @Test
    fun aSegmentBaseIndexGivesItsSegmentsToTheCore() {
        val vod =
            assertNotNull(
                runBlocking { core.processManifest(url("/vod.mpd"), data = SEGMENT_BASE_MPD) }
            )
        assertEquals(0, vod.streams.single().segmentCount, "no segments before the index")
        val video = url("/video.mp4")
        assertTrue(runBlocking { core.isSegmentIndex(video, INDEX_RANGE) }, "the index")
        // Media3 loads the init segment and the index in one request.
        assertTrue(
            runBlocking { core.isSegmentIndex(video, INIT_AND_INDEX) },
            "with the init segment",
        )
        assertFalse(
            runBlocking { core.isSegmentIndex(video, ByteRange(0, INDEX_START - 1)) },
            "the init segment",
        )
        assertFalse(
            runBlocking { core.isSegmentLoadable(video, FIRST_SUBSEGMENT) },
            "before the index",
        )
        val indexed =
            assertNotNull(
                runBlocking { core.processSegmentIndex(video, INIT_AND_INDEX, initAndIndex()) }
            )
        assertEquals(2, indexed.streams.single().segmentCount)
        assertEquals(null, indexed.liveDelay, "VOD")
        assertTrue(
            runBlocking { core.isSegmentLoadable(video, FIRST_SUBSEGMENT) },
            "after the index",
        )
    }

    // A valid date that the engine's Date cannot read gives the stream bounds as NaN: they cost the
    // placement, not the manifest.
    @Test
    fun aManifestWithBoundsThatAreNotNumbersStillComesBack() {
        runBlocking { core.processManifest(url("/master.m3u8"), data = MASTER) }
        val live =
            LIVE.replace("#EXT-X-MEDIA-SEQUENCE:100\n", "#EXT-X-MEDIA-SEQUENCE:100\n$DATE_PLUS_01")
        val manifest =
            assertNotNull(runBlocking { core.processManifest(url("/media.m3u8"), data = live) })
        assertEquals(null, manifest.liveDelay, "no placement")
        val stream = manifest.streams.single()
        assertTrue(
            stream.start.isNaN() && stream.end.isNaN(),
            "bounds ${stream.start} ${stream.end}",
        )
    }

    // A JS error in the event would be an engine line, which stop() rejects.
    @Test
    fun aPlaybackStateReachesTheCore() {
        giveManifests()
        core.updatePlayback(PlaybackState(BUFFER_AHEAD, 1.0))
        assertContentEquals(segment, runBlocking { core.loadSegment(url("/seg0.ts")) }.data)
    }

    @Test
    fun anUnknownUrlAndAnInitSegmentAreNotLoadable() {
        giveManifests()
        assertFalse(runBlocking { core.isSegmentLoadable(url("/other.ts")) })
        assertFalse(runBlocking { core.isSegmentLoadable(url("/init.mp4")) })
        // As in JS, a load of an unknown URL fails.
        assertIs<CoreRequestError>(loadInBackground("/other.ts").failure())
    }

    @Test
    fun aByteRangeSegmentIsFoundByItsRange() {
        giveManifests()
        assertFalse(runBlocking { core.isSegmentLoadable(url("/range.ts"), OTHER_RANGE) })
        assertTrue(runBlocking { core.isSegmentLoadable(url("/range.ts"), RANGE) })
        assertEquals(
            RANGE_BYTES,
            runBlocking { core.loadSegment(url("/range.ts"), RANGE) }.data.size,
        )
    }

    @Test
    fun aServerErrorFailsTheLoad() {
        giveManifests()
        // After the core's own tries.
        val error = assertIs<CoreRequestError>(loadInBackground("/seg1.ts").failure())
        assertEquals("failed", error.type)
    }

    @Test
    fun abortSegmentLoadingAbortsTheLoad() {
        giveManifests()
        val result = loadInBackground("/seg2.ts")
        awaitTheRequest("/seg2.ts")
        core.abortSegmentLoading(url("/seg2.ts"))
        assertEquals("aborted", assertIs<CoreRequestError>(result.failure()).type)
    }

    @Test
    fun aCancelAbortsTheLoad() {
        assertNotNull(engine).logTheAborts()
        giveManifests()
        val load = CoroutineScope(ioDispatcher).async { core.loadSegment(url("/seg2.ts")) }
        awaitTheRequest("/seg2.ts")
        load.cancel()
        assertFailsWith<CancellationException> { runBlocking { load.await() } }
        assertEquals("abort ${url("/seg2.ts")}", lines.next())
    }

    @Test
    fun destroyAbortsTheOpenLoadAndTheCoreTakesANewSource() {
        giveManifests()
        val result = loadInBackground("/seg2.ts")
        awaitTheRequest("/seg2.ts")
        core.destroy()
        assertEquals("aborted", assertIs<CoreRequestError>(result.failure()).type)
        assertFalse(runBlocking { core.isSegmentLoadable(url("/seg0.ts")) }, "no source")
        giveManifests()
        assertTrue(runBlocking { core.isSegmentLoadable(url("/seg0.ts")) }, "a new source")
    }

    @Test
    fun aCallThatJsDoesNotTakeFailsAtOnce() {
        giveManifests()
        // The core's isSegmentLoadable throws in this engine: the bridge's listener does not take
        // the query.
        val engine = assertNotNull(engine)
        engine.post {
            engine.evaluateScript(
                "import('p2p-media-loader-core').then(({ Core }) => {" +
                    " Core.prototype.isSegmentLoadable = () => { throw new Error('broken'); }; })",
                "patch.js",
            )
        }
        // Within the timeout: a call that the bridge loses would wait for good.
        val loadable = runBlocking {
            withTimeout(TIMEOUT) { core.isSegmentLoadable(url("/seg0.ts")) }
        }
        assertFalse(loadable)
        val line = lines.next()
        assertTrue(line.startsWith("Uncaught Error: broken"), line)
    }

    @Test
    fun closeFailsTheOpenLoad() {
        giveManifests()
        val result = loadInBackground("/seg2.ts")
        awaitTheRequest("/seg2.ts")
        core.close()
        assertEquals("failed", assertIs<CoreRequestError>(result.failure()).type)
    }

    @Test
    fun afterCloseNothingIsLoadable() {
        giveManifests()
        core.close()
        core.updatePlayback(PlaybackState(1.0, 1.0))
        assertEquals(null, runBlocking { core.processManifest(url("/media.m3u8"), data = MEDIA) })
        assertFalse(runBlocking { core.isSegmentLoadable(url("/seg0.ts")) })
        assertFalse(runBlocking { core.isSegmentIndex(url("/video.mp4"), INDEX_RANGE) })
        assertEquals(
            null,
            runBlocking {
                core.processSegmentIndex(url("/video.mp4"), INDEX_RANGE, initAndIndex())
            },
        )
        assertIs<CoreRequestError>(loadInBackground("/seg0.ts").failure())
        assertEquals(emptyList(), runBlocking { core.getStreams() })
        assertEquals(null, runBlocking { core.getStream(url("/media.m3u8")) })
        assertFalse(runBlocking { core.hasSegment(url("/seg0.ts")) })
        core.applyDynamicConfig(DynamicCoreConfig().apply { isP2PDisabled = true })
        core.setManifestResponseUrl(url("/master.m3u8"))
        // The given settings, in getConfig's shape.
        assertEquals(SWARM_ID, assertNotNull(runBlocking { core.getConfig() }.mainStream).swarmId)
    }

    @Test
    fun aClosedCoreHasNoFunctions() {
        val setup = HttpRequestSetup { null }
        withCore(testConfig().apply { httpRequestSetup = setup }) { closed ->
            closed.close()
            // It would get the number of the first one.
            closed.applyDynamicConfig(DynamicCoreConfig().apply { httpRequestSetup = setup })
            val main = assertNotNull(runBlocking { closed.getConfig() }.mainStream)
            assertEquals(null, main.httpRequestSetup)
        }
    }

    @Test
    fun withNoNativeLibraryTheCoreLoadsNothing() {
        val config =
            testConfig().apply {
                segmentMemoryStorageLimit = MEMORY_MIB
                secondaryStream = StreamConfig().apply { swarmId = "other" }
            }
        val fallback = Core(config) { null }
        val fallbackEvents = TestQueue<StreamAddedDetails>()
        fallback.addEventListener(CoreEvent.OnStreamAdded) { fallbackEvents.put(it) }
        giveManifests(fallback)
        fallback.updatePlayback(PlaybackState(1.0, 1.0))
        // An event would come later, on a background thread.
        assertEquals(null, fallbackEvents.nextOrNull(NO_EVENT), "no core")
        val listener = CoreEventListener<StreamAddedDetails> {}
        fallback.addEventListener(CoreEvent.OnStreamAdded, listener)
        fallback.removeEventListener(CoreEvent.OnStreamAdded, listener)
        assertEquals(
            null,
            runBlocking { fallback.processManifest(url("/media.m3u8"), data = MEDIA) },
        )
        assertFalse(runBlocking { fallback.isSegmentLoadable(url("/seg0.ts")) })
        assertFalse(runBlocking { fallback.isSegmentIndex(url("/video.mp4"), INDEX_RANGE) })
        assertEquals(
            null,
            runBlocking {
                fallback.processSegmentIndex(url("/video.mp4"), INDEX_RANGE, initAndIndex())
            },
        )
        assertFailsWith<CoreRequestError> { runBlocking { fallback.loadSegment(url("/seg0.ts")) } }
        assertEquals(emptyList(), runBlocking { fallback.getStreams() })
        assertEquals(null, runBlocking { fallback.getStream(url("/media.m3u8")) })
        assertFalse(runBlocking { fallback.hasSegment(url("/seg0.ts")) })
        fallback.applyDynamicConfig(DynamicCoreConfig().apply { isP2PDisabled = true })
        fallback.setManifestResponseUrl(url("/master.m3u8"))
        // The given settings, in getConfig's shape: a stream type's own over the ones for both.
        val given = runBlocking { fallback.getConfig() }
        assertEquals(MEMORY_MIB, given.segmentMemoryStorageLimit, "a common setting")
        assertEquals(null, given.swarmId, "no stream setting at the top")
        assertEquals(SWARM_ID, assertNotNull(given.mainStream).swarmId)
        assertEquals("other", assertNotNull(given.secondaryStream).swarmId)
        assertEquals(0.0, assertNotNull(given.secondaryStream).httpDownloadTimeWindow)
        fallback.close()
    }

    // So that the load is open.
    private fun awaitTheRequest(path: String) = runBlocking {
        withTimeout(TIMEOUT) { server.awaitRequest(path) }
    }

    private companion object {
        // In a debug build for Apple, the first stack trace loads the system's symbolication. It
        // takes 0.3 s in a simulator, and much longer on a busy computer.
        val TRACE_TIMEOUT = 60.seconds
        const val SEGMENT_BYTES = 100_000
        const val RANGE_BYTES = 1000
        const val PATTERN = 251
        const val SERVER_ERROR = 500
        const val PARTIAL = 206
        const val NOT_FOUND = 404
        const val FORBIDDEN = 403
        const val DEFAULT_HTTP_TRIES = 3
        const val MAIN_HTTP_TRIES = 5
        const val MEMORY_MIB = 64.0
        const val DEFAULT_MEMORY_MIB = 32.0
        const val BUFFER_AHEAD = 30.0
        // The range of range.ts in MEDIA, and another one.
        val RANGE = ByteRange(0, 999)
        val OTHER_RANGE = ByteRange(0, 499)
        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8\n"
        const val BANDWIDTH = 1_280_000.0
        const val SEGMENT_SECONDS = 4.0
        // Where range.ts, the last segment of MEDIA, starts.
        const val LAST_START = 12.0
        const val VOD_SEGMENTS = 4
        val LIVE_PLACEMENT = LiveDelay(36.0, 4.0, 32.0, 44.0)
        val NO_EVENT = 200.milliseconds
        const val LAST_EVENT = 500L
        const val LIVE_SPAN = 40.0
        const val DATE_PLUS_01 = "#EXT-X-PROGRAM-DATE-TIME:2024-01-01T00:00:00.000+01\n"
        val LIVE =
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:100\n" +
                (0 until 10).joinToString("") { "#EXTINF:4.0,\nseg${100 + it}.ts\n" }
        const val MASTER_WITH_AUDIO =
            "#EXTM3U\n" +
                "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"en\",DEFAULT=YES,URI=\"audio.m3u8\"\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=1280000,AUDIO=\"a\"\nmedia.m3u8\n"
        const val AUDIO =
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:4.0,\naudio0.ts\n#EXT-X-ENDLIST\n"
        const val MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-MAP:URI=\"init.mp4\"\n" +
                "#EXTINF:4.0,\nseg0.ts\n#EXTINF:4.0,\nseg1.ts\n#EXTINF:4.0,\nseg2.ts\n" +
                "#EXTINF:4.0,\n#EXT-X-BYTERANGE:1000@0\nrange.ts\n#EXT-X-ENDLIST\n"
        // MEDIA with an ad break that starts at seg1.ts.
        val MEDIA_WITH_CUE =
            MEDIA.replace(
                "#EXTINF:4.0,\nseg1.ts",
                "#EXT-X-DISCONTINUITY\n#EXT-X-CUE-OUT:30\n#EXTINF:4.0,\nseg1.ts",
            )

        // DASH: an MPD of one SegmentBase representation, whose index (a sidx box of two 4 s
        // segments of 1000 bytes, 56 bytes) follows its init segment in video.mp4.
        const val INDEX_START = 100L
        const val SIDX_BYTES = 56
        // The sidx's timescale, and each subsegment's size, length (4 s) and stream access point.
        const val TIMESCALE = 1000
        const val SUBSEGMENT_BYTES = 1000
        const val SUBSEGMENT_TICKS = 4000
        const val SAP = 0x90000000.toInt()
        val INDEX_RANGE = ByteRange(INDEX_START, INDEX_START + SIDX_BYTES - 1)
        val INIT_AND_INDEX = ByteRange(0, INDEX_RANGE.end)
        val FIRST_SUBSEGMENT = ByteRange(INDEX_RANGE.end + 1, INDEX_RANGE.end + SUBSEGMENT_BYTES)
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
        // A live MPD of 10 segments of 4 s in a timeline.
        val LIVE_MPD =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="dynamic" minBufferTime="PT2S">
              <Period id="0" start="PT0S"><AdaptationSet mimeType="video/mp4">
                <Representation id="v" bandwidth="1000000" codecs="avc1.4d401f" width="1280" height="720">
                  <SegmentTemplate media="v-${'$'}Time${'$'}.m4s" initialization="v-init.mp4" timescale="1">
                    <SegmentTimeline><S t="0" d="4" r="9"/></SegmentTimeline>
                  </SegmentTemplate>
                </Representation>
              </AdaptationSet></Period>
            </MPD>
            """
                .trimIndent()

        /**
         * The bytes of [INIT_AND_INDEX]: the init segment, here one free box, and a version 0 sidx
         * box of two segments of 1000 bytes and 4 s that start right after it.
         */
        fun initAndIndex(): ByteArray {
            val bytes = Buffer()
            bytes.writeInt(INDEX_START.toInt())
            bytes.writeString("free")
            bytes.write(ByteArray((INDEX_START - bytes.size).toInt()))
            bytes.writeInt(SIDX_BYTES)
            bytes.writeString("sidx")
            // Version and flags, reference_ID, timescale, earliest presentation time, first offset.
            for (field in listOf(0, 1, TIMESCALE, 0, 0)) bytes.writeInt(field)
            // Reserved, and the reference count.
            bytes.writeShort(0)
            bytes.writeShort(2)
            repeat(2) {
                for (field in listOf(SUBSEGMENT_BYTES, SUBSEGMENT_TICKS, SAP)) bytes.writeInt(field)
            }
            return bytes.readByteArray()
        }
    }
}
