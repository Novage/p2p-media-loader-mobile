package com.novage.p2pml.media3

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.BandwidthMeter

/**
 * What a player needs to play through a [Media3P2PEngine], from
 * [Media3P2PEngine.getPartsForExoPlayer]. A player needs all three: [applyTo] sets them on a
 * builder. Code that builds a player in another way, such as Media3's `DefaultPreloadManager`,
 * takes them one by one. Then [Media3P2PEngine.bindPlayer] takes the player.
 */
@OptIn(UnstableApi::class)
public class ExoPlayerParts
internal constructor(
    /**
     * Makes the HLS and DASH sources that play through the core, and Media3's own sources for items
     * of another type. The app can set its own DRM session manager provider, error policy and the
     * like on it. Without it, there is no P2P.
     */
    public val mediaSourceFactory: MediaSource.Factory,
    /**
     * The app's load control, with a live player's forward buffer held to the core's rule. Without
     * it, a live player loads the segments that are left to peers itself.
     */
    public val loadControl: LoadControl,
    /**
     * The app's bandwidth meter, with the core's bandwidth for the core's segments. Without it, the
     * player measures them by the clock: one that the core had already looks too fast, and the
     * player can choose a wrong quality.
     */
    public val bandwidthMeter: BandwidthMeter,
) {
    /** Sets the three parts on [builder], and gives it back. */
    public fun applyTo(builder: ExoPlayer.Builder): ExoPlayer.Builder =
        builder
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
}
