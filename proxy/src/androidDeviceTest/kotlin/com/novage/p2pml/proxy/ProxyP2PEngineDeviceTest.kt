package com.novage.p2pml.proxy

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.platform.app.InstrumentationRegistry
import com.novage.p2pml.core.CoreConfig
import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer

// On the device: the check of the connection's process, and a player that plays the local URL.
@OptIn(UnstableApi::class)
class ProxyP2PEngineDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val engine =
        ProxyP2PEngine(
            ProxyP2PEngineConfig(
                CoreConfig().apply {
                    announceTrackers = emptyList()
                    swarmId = "proxy-device-test"
                    httpDownloadTimeWindow = 0.0
                    p2pDownloadTimeWindow = 0.0
                }
            )
        )

    @AfterTest
    fun close() {
        engine.close()
    }

    private fun <T : Any> onMain(call: () -> T): T {
        lateinit var result: T
        instrumentation.runOnMainSync { result = call() }
        return result
    }

    private class ExoAdapter(private val player: ExoPlayer) : PlayerAdapter {
        val delays = ConcurrentLinkedQueue<LiveDelay>()

        override fun playbackState() =
            PlaybackState(
                player.totalBufferedDuration / C.MILLIS_PER_SECOND.toDouble(),
                if (player.isPlaying) player.playbackParameters.speed.toDouble() else 0.0,
            )

        override fun setLiveDelay(delay: LiveDelay) {
            delays += delay
        }
    }

    // Needs the internet.
    @Test
    fun exoPlayerPlaysTheLocalUrl() {
        val loaded = ConcurrentLinkedQueue<String>()
        val errors = ConcurrentLinkedQueue<PlaybackException>()
        engine.addEventListener(CoreEvent.OnSegmentLoaded) { loaded += it.segment.url }
        val player = onMain { ExoPlayer.Builder(context).build() }
        val adapter = ExoAdapter(player)
        try {
            onMain {
                player.addListener(
                    object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) {
                            errors += error
                        }
                    }
                )
                val stream = engine.openStream(STREAM_URL, adapter)
                assertTrue(stream.localUrl.startsWith("http://127.0.0.1:"), stream.localUrl)
                player.setMediaItem(MediaItem.fromUri(stream.localUrl))
                player.prepare()
                player.play()
            }
            await("the playback") { onMain { player.isPlaying } }
            val start = onMain { position(player) }
            await("the position") { onMain { position(player) } > start + PLAYED_MS }
            await("the core's segments") { loaded.size >= 2 }
            assertTrue(adapter.delays.isNotEmpty(), "no live delay")
            assertEquals(emptyList(), errors.toList())
        } finally {
            onMain { player.release() }
        }
    }

    // In the period: the live window moves.
    private fun position(player: Player): Long {
        val timeline = player.currentTimeline
        val period = timeline.getPeriod(player.currentPeriodIndex, Timeline.Period())
        return player.currentPosition - period.positionInWindowMs
    }

    private fun await(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
        while (!condition()) {
            assertTrue(System.nanoTime() < end, "No sign of $what")
            Thread.sleep(POLL_MS)
        }
    }

    // ExoPlayer's meter counts from the response's headers to its end.
    @Test
    fun exoPlayersMeterGivesTheCoresBandwidth() {
        val segment = ByteArray(SEGMENT_BYTES)
        val origin = MockWebServer()
        origin.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = MockResponse.Builder()
                    when (request.url.encodedPath) {
                        "/master.m3u8" -> body.body(MASTER)
                        "/media.m3u8" -> body.body(MEDIA)
                        else ->
                            body
                                .body(Buffer().write(segment))
                                .throttleBody(THROTTLE_BYTES, THROTTLE_MS, TimeUnit.MILLISECONDS)
                    }
                    return body.build()
                }
            }
        origin.start()
        origin.use {
            for (buffer in listOf(0.0, FULL_BUFFER)) {
                val stream = onMain {
                    engine.openStream("http://127.0.0.1:${it.port}/master.m3u8") {
                        PlaybackState(buffer, 1.0)
                    }
                }
                val meter = DefaultBandwidthMeter.Builder(context).build()
                val media = stream.localUrl.replace("master", "media")
                read(stream.localUrl, null)
                read(media, null)
                Thread.sleep(REPORT_MS)
                for (i in 0 until SEGMENTS) {
                    val bytes = read(media.replace("media.m3u8", "$i.ts"), meter)
                    assertEquals(SEGMENT_BYTES, bytes)
                    Log.i(TAG, "buffer $buffer, segment $i: ${meter.bitrateEstimate} bit/s")
                }
                val estimate = meter.bitrateEstimate.toDouble()
                assertTrue(estimate in LOWEST..HIGHEST, "buffer $buffer: $estimate")
            }
        }
    }

    private fun read(url: String, meter: DefaultBandwidthMeter?): Int {
        val source = DefaultHttpDataSource.Factory().createDataSource()
        meter?.let { source.addTransferListener(assertNotNull(it.transferListener)) }
        source.open(DataSpec(Uri.parse(url)))
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count == C.RESULT_END_OF_INPUT) break
            total += count
        }
        source.close()
        return total
    }

    private companion object {
        const val TAG = "ProxyDeviceTest"
        const val STREAM_URL = "https://live.novage.workers.dev/bbb/live.m3u8"
        const val TIMEOUT_SECONDS = 40L
        const val POLL_MS = 100L
        const val PLAYED_MS = 5_000L
        const val REPORT_MS = 1_200L
        const val FULL_BUFFER = 60.0
        const val BUFFER_BYTES = 64 * 1024
        // 16 Mbit/s: 1 s for a segment.
        const val SEGMENT_BYTES = 2_000_000
        const val THROTTLE_BYTES = 100_000L
        const val THROTTLE_MS = 50L
        const val LOWEST = 8e6
        const val HIGHEST = 24e6
        const val SEGMENTS = 4
        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8\n"
        val MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-PLAYLIST-TYPE:VOD\n" +
                (0 until SEGMENTS).joinToString("") { "#EXTINF:4.0,\n$it.ts\n" } +
                "#EXT-X-ENDLIST\n"
    }
}
