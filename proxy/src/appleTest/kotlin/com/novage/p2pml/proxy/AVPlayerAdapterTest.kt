@file:OptIn(ExperimentalForeignApi::class)

package com.novage.p2pml.proxy

import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestServer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.configuredTimeOffsetFromLive
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.NSURL
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate

// A real AVPlayer, which plays silence. The test runs on the main thread, as an app's player does.
class AVPlayerAdapterTest {
    private val origin = TestServer { answer() }
    private val base = "http://127.0.0.1:${origin.port}"
    private val player = AVPlayer().apply { muted = true }
    private val adapter = AVPlayerAdapter(player)
    private val started = TimeSource.Monotonic.markNow()

    private suspend fun Exchange.answer() {
        val path = request.path
        val live = (started.elapsedNow() / SEGMENT).toInt()
        when {
            path == "/vod.m3u8" -> respond(playlist(0 until COUNT) + "#EXT-X-ENDLIST\n")
            path == "/live.m3u8" -> respond(playlist(live until live + COUNT))
            path.endsWith(".aac") ->
                respond(silence(path.removePrefix("/").removeSuffix(".aac").toInt()))
            else -> respond(status = 404)
        }
    }

    @AfterTest
    fun close() {
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
        origin.close()
    }

    private fun play(url: String): AVPlayerItem {
        val item = AVPlayerItem(assertNotNull(NSURL.URLWithString(url)))
        player.replaceCurrentItemWithPlayerItem(item)
        player.play()
        return item
    }

    // The player works on the main thread's loop.
    private fun waitUntil(what: String, condition: () -> Boolean) {
        val start = TimeSource.Monotonic.markNow()
        while (!condition()) {
            assertTrue(start.elapsedNow() < LIMIT, "$what: ${adapter.playbackState()}")
            NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(STEP))
        }
    }

    private val AVPlayerItem.offset
        get() = CMTimeGetSeconds(configuredTimeOffsetFromLive)

    @Test
    fun aStreamPlaysThroughTheLocalServer() {
        val config = testConfig()
        val engine = ProxyP2PEngine(ProxyP2PEngineConfig(config))
        val loaded = TestQueue<Unit>()
        engine.addEventListener(CoreEvent.OnSegmentLoaded) { loaded.put(Unit) }
        val stream = engine.openStream("$base/vod.m3u8", adapter)
        assertTrue(stream.localUrl.startsWith("http://127.0.0.1:"))
        assertEquals(PlaybackState(0.0, 0.0), adapter.playbackState())
        val item = play(stream.localUrl)
        waitUntil("plays") { adapter.playbackState().let { it.rate == 1.0 && it.bufferAhead > 1 } }
        loaded.next()
        player.pause()
        waitUntil("paused") { adapter.playbackState().rate == 0.0 }
        assertTrue(adapter.playbackState().bufferAhead > 1)
        // No live stream: the player's own settings stay.
        assertEquals(0.0, item.preferredForwardBufferDuration)
        stream.close()
        engine.close()
    }

    @Test
    fun aLiveStreamGetsTheDelayOfTheCore() {
        val engine = ProxyP2PEngine(ProxyP2PEngineConfig(testConfig()))
        val delays = TestQueue<LiveDelay>()
        val watched =
            object : PlayerAdapter by adapter {
                override fun setLiveDelay(delay: LiveDelay) {
                    adapter.setLiveDelay(delay)
                    delays.put(delay)
                }
            }
        val stream = engine.openStream("$base/live.m3u8", watched)
        val item = play(stream.localUrl)
        waitUntil("plays") { adapter.playbackState().rate == 1.0 }
        val delay = delays.next()
        assertEquals(delay.delay, item.offset, NEAR)
        assertEquals(delay.playerBuffer, item.preferredForwardBufferDuration)
        stream.close()
        engine.close()
    }

    @Test
    fun aSmallChangeDoesNotMoveThePlayer() {
        val item = play("$base/live.m3u8")
        adapter.setLiveDelay(delay(16.0))
        adapter.setLiveDelay(delay(19.0))
        assertEquals(16.0, item.offset, NEAR)
        adapter.setLiveDelay(delay(20.0))
        assertEquals(20.0, item.offset, NEAR)
        assertEquals(16.0, item.preferredForwardBufferDuration)
    }

    @Test
    fun anItemThatComesLaterGetsTheDelayWhenItIsLive() {
        adapter.setLiveDelay(delay(16.0))
        val live = play("$base/live.m3u8")
        waitUntil("live") { adapter.playbackState().rate == 1.0 }
        assertEquals(16.0, live.offset, NEAR)
        val vod = play("$base/vod.m3u8")
        waitUntil("vod") { vod.status == AVPlayerItemStatusReadyToPlay }
        adapter.playbackState()
        assertEquals(0.0, vod.preferredForwardBufferDuration)
    }

    @Test
    fun theSettingsOfTheAppStay() {
        val item = AVPlayerItem(assertNotNull(NSURL.URLWithString("$base/live.m3u8")))
        item.configuredTimeOffsetFromLive = CMTimeMakeWithSeconds(24.0, 1000)
        item.preferredForwardBufferDuration = 5.0
        player.replaceCurrentItemWithPlayerItem(item)
        adapter.setLiveDelay(delay(16.0))
        assertEquals(24.0, item.offset, NEAR)
        assertEquals(5.0, item.preferredForwardBufferDuration)
    }

    private fun delay(seconds: Double) = LiveDelay(seconds, 4.0, seconds - 4, seconds * 2)

    private companion object {
        val SEGMENT = 4.seconds
        val LIMIT = 20.seconds
        const val COUNT = 10
        const val STEP = 0.02
        const val NEAR = 0.01
        const val FRAMES = 125 // 4 s: a frame has 1024 samples, at 32 kHz.

        fun playlist(numbers: IntRange) = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n")
            append("#EXT-X-MEDIA-SEQUENCE:${numbers.first}\n")
            for (number in numbers) append("#EXTINF:4.0,\n$number.aac\n")
        }

        fun bytes(hex: String) = hex.hexToByteArray()

        // A segment of AAC with its time in an ID3 tag, as HLS packs audio.
        fun silence(number: Int): ByteArray {
            val owner = "com.apple.streaming.transportStreamTimestamp".encodeToByteArray() + 0
            val time = (number * SEGMENT.inWholeSeconds * 90_000).toHexString()
            val size = owner.size + Long.SIZE_BYTES
            val frame = "PRIV".encodeToByteArray() + bytes("000000") + size.toByte() + bytes("0000")
            val id3 = "ID3".encodeToByteArray() + bytes("040000000000") + (size + 10).toByte()
            // ADTS: AAC-LC, 32 kHz, two channels, 16 bytes with this header of 7.
            val aac = bytes("fff15480021ffc" + "210049900219002380")
            var segment = id3 + frame + owner + bytes(time)
            repeat(FRAMES) { segment += aac }
            return segment
        }
    }
}
