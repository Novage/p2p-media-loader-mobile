@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package com.novage.p2pml.proxy

import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import kotlin.experimental.ExperimentalNativeApi
import kotlin.math.abs
import kotlin.native.ref.WeakReference
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.CMTimeRangeValue
import platform.AVFoundation.configuredTimeOffsetFromLive
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.loadedTimeRanges
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.rate
import platform.AVFoundation.recommendedTimeOffsetFromLive
import platform.AVFoundation.timeControlStatus
import platform.CoreMedia.CMTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSValue

/**
 * Connects a [ProxyP2PEngine] to an `AVPlayer`:
 * ```swift
 * let adapter = AVPlayerAdapter(player: player)
 * let stream = try engine.openStream(manifestUrl: manifestUrl, adapter: adapter)
 * player.replaceCurrentItem(with: AVPlayerItem(url: URL(string: stream.localUrl)!))
 * ```
 *
 * One adapter can serve all streams of its player. Use it on the main thread.
 *
 * In a live stream, it sets the `configuredTimeOffsetFromLive` and the
 * `preferredForwardBufferDuration` of the player's item, once for each item. A value that the app
 * set before stays, except an offset that is the same as the `recommendedTimeOffsetFromLive` of the
 * item.
 */
public class AVPlayerAdapter(private val player: AVPlayer) : PlayerAdapter {
    private var liveDelay: LiveDelay? = null
    // The item that has its place. The app decides how long an item lives.
    private var placedItem: WeakReference<AVPlayerItem>? = null

    /** Gives the buffer and the rate of the player. */
    override fun playbackState(): PlaybackState {
        val item = player.currentItem ?: return PlaybackState(0.0, 0.0)
        // An app can load the asset, and with it the playlist, before the player has the item.
        if (item.isReady) place(item)
        val isPlaying = player.timeControlStatus == AVPlayerTimeControlStatusPlaying
        return PlaybackState(bufferAhead(item), if (isPlaying) player.rate.toDouble() else 0.0)
    }

    /** Places the current item of the player in a live stream. */
    override fun setLiveDelay(delay: LiveDelay) {
        liveDelay = delay
        player.currentItem?.let(::place)
    }

    private fun place(item: AVPlayerItem) {
        val delay = liveDelay ?: return
        // An item that is not live can still be there when the core has the values of the next one.
        if (item.isReady && !item.duration.seconds.isNaN()) return
        // Once: each new offset is a jump in the picture. While a playlist grows, the core's delay
        // grows with it, and the player would go back to the same place each time.
        if (item == placedItem?.get()) return
        // Not while the player joins: it knows the playlist, and has no place yet. With a larger
        // offset than its own, it would go to its own place, and wait there until the live edge is
        // that far away, half a minute and more. The next report places the item.
        val isJoining =
            !item.isReady &&
                item.currentTime().seconds == 0.0 &&
                // False for NaN, before the player knows the playlist.
                delay.delay > item.recommendedTimeOffsetFromLive.seconds
        if (isJoining) return
        placedItem = WeakReference(item)
        // The player sets the recommended offset when nobody set one.
        val offset = item.configuredTimeOffsetFromLive.seconds
        if (offset.isNaN() || offset isNear item.recommendedTimeOffsetFromLive.seconds) {
            item.configuredTimeOffsetFromLive = CMTimeMakeWithSeconds(delay.delay, TIMESCALE)
        }
        // 0 is the player's default.
        if (item.preferredForwardBufferDuration == 0.0) {
            item.preferredForwardBufferDuration = delay.playerBuffer
        }
    }

    // A range that starts after the playhead does not count: there is a gap before it.
    private fun bufferAhead(item: AVPlayerItem): Double {
        val now = item.currentTime().seconds
        return item.loadedTimeRanges.fold(0.0) { ahead, range ->
            (range as NSValue).CMTimeRangeValue.useContents {
                val start = start.readValue().seconds
                val end = start + duration.readValue().seconds
                if (start <= now + TOLERANCE) maxOf(ahead, end - now) else ahead
            }
        }
    }

    private companion object {
        const val TIMESCALE = 1000
        const val TOLERANCE = 0.1

        val AVPlayerItem.isReady: Boolean
            get() = status == AVPlayerItemStatusReadyToPlay

        val CValue<CMTime>.seconds: Double
            get() = CMTimeGetSeconds(this)

        infix fun Double.isNear(other: Double): Boolean = abs(this - other) < TOLERANCE
    }
}
