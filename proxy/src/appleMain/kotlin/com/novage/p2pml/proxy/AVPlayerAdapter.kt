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
 * The adapter of AVPlayer, for [ProxyP2PEngine.openStream]: an app with AVPlayer writes none. One
 * adapter can serve all the streams of [player].
 *
 * It places a live stream with the `configuredTimeOffsetFromLive` and the
 * `preferredForwardBufferDuration` of the player's item. One that the app set itself stays as it
 * is.
 */
public class AVPlayerAdapter(private val player: AVPlayer) : PlayerAdapter {
    private var liveDelay: LiveDelay? = null
    // The item that has our values, and the values. The app decides how long an item lives.
    private var placedItem: WeakReference<AVPlayerItem>? = null
    private var placed: LiveDelay? = null

    override fun playbackState(): PlaybackState {
        val item = player.currentItem ?: return PlaybackState(0.0, 0.0)
        // An app can load the asset, and with it the playlist, before the player has the item.
        if (item.isReady) place(item)
        val isPlaying = player.timeControlStatus == AVPlayerTimeControlStatusPlaying
        return PlaybackState(bufferAhead(item), if (isPlaying) player.rate.toDouble() else 0.0)
    }

    override fun setLiveDelay(delay: LiveDelay) {
        liveDelay = delay
        player.currentItem?.let(::place)
    }

    private fun place(item: AVPlayerItem) {
        val delay = liveDelay ?: return
        // An item that is not live can still be there when the core has the values of the next one.
        if (item.isReady && !item.duration.seconds.isNaN()) return
        val last = placed.takeIf { item == placedItem?.get() }
        // Each new offset is a jump in the picture.
        if (last != null && abs(delay.delay - last.delay) < delay.segment) return
        placedItem = WeakReference(item)
        placed = delay
        // The player sets the recommended offset when nobody set one.
        val offset = item.configuredTimeOffsetFromLive.seconds
        val isFree = offset.isNaN() || offset isNear item.recommendedTimeOffsetFromLive.seconds
        val isOurs = last != null && offset isNear last.delay
        if (isFree || isOurs) {
            item.configuredTimeOffsetFromLive = CMTimeMakeWithSeconds(delay.delay, TIMESCALE)
        }
        val buffer = item.preferredForwardBufferDuration
        if (buffer == 0.0 || buffer == last?.playerBuffer) {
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
