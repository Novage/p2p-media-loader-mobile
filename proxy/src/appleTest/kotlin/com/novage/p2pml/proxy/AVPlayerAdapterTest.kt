@file:OptIn(ExperimentalForeignApi::class)

package com.novage.p2pml.proxy

import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestServer
import io.ktor.http.Url
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.delay
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.configuredTimeOffsetFromLive
import platform.AVFoundation.currentTime
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.recommendedTimeOffsetFromLive
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSThread

class AVPlayerAdapterTest : AVPlayerTest() {
    private val origin = TestServer { answer() }
    private val base = "http://127.0.0.1:${origin.port}"
    private val started = TimeSource.Monotonic.markNow()

    private suspend fun Exchange.answer() {
        val path = request.path
        val live = (started.elapsedNow().inWholeSeconds / SEGMENT).toInt()
        when {
            path == "/vod.m3u8" -> respond(playlist(0 until COUNT) + END)
            path.endsWith("/live.m3u8") -> respond(playlist(live until live + COUNT))
            path.endsWith(".aac") -> {
                if (path.startsWith("/far/")) delay(500)
                respond(silence(path.substringAfterLast("/").removeSuffix(".aac").toInt()))
            }
            else -> respond(status = 404)
        }
    }

    @AfterTest
    fun closeOrigin() {
        origin.close()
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
        // With the secret, which AVPlayer on an iPhone sends for each playlist and segment.
        assertTrue(Regex("http://p2p:\\w+@127\\.0\\.0\\.1:.*").matches(stream.localUrl))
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
        val next = engine.openStream("$base/vod.m3u8", adapter)
        assertNotEquals(Url(stream.localUrl).password, Url(next.localUrl).password)
        engine.close()
    }

    @Test
    fun aLiveStreamGetsTheDelayOfTheCore() {
        val engine = ProxyP2PEngine(ProxyP2PEngineConfig(testConfig()))
        val stream = engine.openStream("$base/live.m3u8", adapter)
        val item = play(stream.localUrl)
        // What the core gives for 10 segments of 4 s.
        waitUntil("placed") {
            adapter.playbackState().rate == 1.0 && abs(item.offset - 36.0) < NEAR
        }
        assertEquals(32.0, item.preferredForwardBufferDuration)
        stream.close()
        engine.close()
    }

    @Test
    fun aBusyMainThreadDoesNotStopALiveStream() {
        val busy =
            object : PlayerAdapter by adapter {
                override fun setLiveDelay(delay: LiveDelay) {
                    NSThread.sleepForTimeInterval(0.03)
                    adapter.setLiveDelay(delay)
                }
            }
        val engine = ProxyP2PEngine(ProxyP2PEngineConfig(testConfig()))
        val stream = engine.openStream("$base/far/live.m3u8", busy)
        play(stream.localUrl)
        // Else it waits until the edge is 36 s away: 24 s.
        waitUntil("plays") { adapter.playbackState().rate == 1.0 }
        stream.close()
        engine.close()
    }

    @Test
    fun aChangeOfTheDelayDoesNotMoveThePlayer() {
        val item = play("$base/live.m3u8")
        waitUntil("plays") { adapter.playbackState().rate == 1.0 }
        // The same as AVPlayer recommends, as for a playlist that starts with 3 segments.
        adapter.setLiveDelay(delay(12.0))
        adapter.setLiveDelay(delay(20.0))
        assertEquals(12.0, item.offset, NEAR)
        assertEquals(8.0, item.preferredForwardBufferDuration)
    }

    // Plays, and returns while the player joins: it knows the playlist, and has no place yet.
    private fun playFromFar(): AVPlayerItem {
        // From a server that is near, the player has its place at once.
        val item = play("$base/far/live.m3u8")
        waitUntil("the playlist") {
            !CMTimeGetSeconds(item.recommendedTimeOffsetFromLive).isNaN()
        }
        assertEquals(0.0, CMTimeGetSeconds(item.currentTime()), "the player has its place already")
        return item
    }

    @Test
    fun aShortDelayIsSetWhileThePlayerJoins() {
        val item = playFromFar()
        // The player never waits for less than it recommends: a playlist of two segments.
        adapter.setLiveDelay(delay(8.0))
        assertEquals(8.0, item.offset, NEAR)
    }

    @Test
    fun aDelayThatComesWhileThePlayerJoinsDoesNotStopIt() {
        val item = playFromFar()
        adapter.setLiveDelay(delay(36.0))
        // Else it waits until the edge is 36 s away: 24 s.
        waitUntil("plays") { adapter.playbackState().rate == 1.0 && item.offset > 0 }
        assertEquals(36.0, item.offset, NEAR)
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
        adapter.setLiveDelay(delay(24.0))
        assertEquals(0.0, vod.preferredForwardBufferDuration)
    }

    @Test
    fun theSettingsOfTheAppStay() {
        val item = item("$base/live.m3u8")
        item.configuredTimeOffsetFromLive = CMTimeMakeWithSeconds(24.0, 1000)
        item.preferredForwardBufferDuration = 5.0
        player.replaceCurrentItemWithPlayerItem(item)
        adapter.setLiveDelay(delay(16.0))
        assertEquals(24.0, item.offset, NEAR)
        assertEquals(5.0, item.preferredForwardBufferDuration)
    }

    private fun delay(seconds: Double) = LiveDelay(seconds, 4.0, seconds - 4, seconds * 2)

    private companion object {
        const val COUNT = 10
        const val NEAR = 0.01
    }
}
