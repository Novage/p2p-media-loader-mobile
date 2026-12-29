@file:OptIn(ExperimentalForeignApi::class)

package com.novage.p2pml.proxy

import com.novage.p2pml.testing.TestServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.NSURL
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate

/** Tests with a real AVPlayer, which plays silence, on the main thread, as an app's player does. */
abstract class AVPlayerTest {
    protected val player = AVPlayer().apply { muted = true }
    internal val adapter = AVPlayerAdapter(player)

    // So that a test can have a short limit.
    @BeforeTest
    fun warmUp() {
        if (isWarm) return
        isWarm = true
        val origin = TestServer {
            if (request.path == "/vod.m3u8") respond(playlist(0 until 2) + END)
            else respond(silence(0))
        }
        val first = AVPlayer(item(origin.url("/vod.m3u8"))).apply { muted = true }
        first.play()
        waitUntil("the first playback", FIRST_LIMIT) { CMTimeGetSeconds(first.currentTime()) > 0 }
        first.pause()
        origin.close()
    }

    @AfterTest
    fun closePlayer() {
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
    }

    protected fun item(url: String) = AVPlayerItem(assertNotNull(NSURL.URLWithString(url)))

    protected fun play(url: String): AVPlayerItem {
        val item = item(url)
        player.replaceCurrentItemWithPlayerItem(item)
        player.play()
        return item
    }

    // The player works on the main thread's loop.
    protected fun waitUntil(what: String, limit: Duration = LIMIT, condition: () -> Boolean) {
        val start = TimeSource.Monotonic.markNow()
        while (!condition()) {
            assertTrue(start.elapsedNow() < limit, "$what: ${adapter.playbackState()}")
            NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(STEP))
        }
    }

    private companion object {
        // The first playback in a simulator that has just started can block for more than a minute.
        val FIRST_LIMIT = 3.minutes
        // Less than the 24 s that a player waits which gets its delay while it joins.
        val LIMIT = 20.seconds
        const val STEP = 0.02
        var isWarm = false
    }
}

internal const val SEGMENT = 4 // Seconds.
internal const val END = "#EXT-X-ENDLIST\n"
private const val FRAMES = SEGMENT * 32_000 / 1024 // A frame has 1024 samples, at 32 kHz.

internal fun playlist(numbers: IntRange) = buildString {
    append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:$SEGMENT\n")
    append("#EXT-X-MEDIA-SEQUENCE:${numbers.first}\n")
    for (number in numbers) append("#EXTINF:$SEGMENT,\n$number.aac\n")
}

private fun bytes(hex: String) = hex.hexToByteArray()

/** A segment of AAC with its time in an ID3 tag, as HLS packs audio. */
internal fun silence(number: Int): ByteArray {
    val owner = "com.apple.streaming.transportStreamTimestamp".encodeToByteArray() + 0
    val time = (number * SEGMENT * 90_000L).toHexString()
    val size = owner.size + Long.SIZE_BYTES
    val frame = "PRIV".encodeToByteArray() + bytes("000000") + size.toByte() + bytes("0000")
    val id3 = "ID3".encodeToByteArray() + bytes("040000000000") + (size + 10).toByte()
    // ADTS: AAC-LC, 32 kHz, two channels, 16 bytes with this header of 7.
    val aac = bytes("fff15480021ffc" + "210049900219002380")
    var segment = id3 + frame + owner + bytes(time)
    repeat(FRAMES) { segment += aac }
    return segment
}
