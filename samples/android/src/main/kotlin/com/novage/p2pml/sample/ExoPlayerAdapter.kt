package com.novage.p2pml.sample

import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import com.novage.p2pml.proxy.PlayerAdapter

/**
 * Connects the local server to an ExoPlayer that plays its URL, as an app does for its own player
 * (specs/local-server.md, "The player adapter"). An app with ExoPlayer uses Media3P2PEngine, which
 * does all of this itself, and does it better: this one shows the work of an adapter.
 */
class ExoPlayerAdapter(private val player: ExoPlayer) : PlayerAdapter {
    // Where a live player goes, until it is there.
    private var place: LiveDelay? = null
    private var isPlaced = false

    // Once a second.
    override fun playbackState(): PlaybackState {
        goToPlace()
        return PlaybackState(
            bufferAhead = player.totalBufferedDuration / MS_PER_SECOND,
            rate = if (player.isPlaying) player.playbackParameters.speed.toDouble() else 0.0,
        )
    }

    // The player does not have the playlist yet: the server gives it to the core first.
    override fun setLiveDelay(delay: LiveDelay) {
        place = delay
    }

    // Once for a stream: the viewer would see a jump at each small change.
    private fun goToPlace() {
        val delay = place ?: return
        if (isPlaced || !player.isCurrentMediaItemLive || player.duration == C.TIME_UNSET) return
        isPlaced = true
        val position = player.duration - (delay.delay * MS_PER_SECOND).toLong()
        player.seekTo(position.coerceAtLeast(0))
    }

    private companion object {
        const val MS_PER_SECOND = 1000.0
    }
}
