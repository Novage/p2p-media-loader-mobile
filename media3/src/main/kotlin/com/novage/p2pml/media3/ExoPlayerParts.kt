package com.novage.p2pml.media3

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.BandwidthMeter

/**
 * The three parts that connect a player to a [Media3P2PEngine], for an app that builds the player
 * itself:
 * ```kotlin
 * val parts = engine.getPartsForExoPlayer(context)
 * val player = parts.applyTo(ExoPlayer.Builder(context)).build()
 * engine.bindPlayer(player)
 * ```
 *
 * A player needs all three. Take them one by one only for code with setters of its own, such as
 * Media3's `DefaultPreloadManager`.
 */
@OptIn(UnstableApi::class)
public class ExoPlayerParts
internal constructor(
    /**
     * Makes the media sources. HLS and DASH play through the engine, and other items as in Media3
     * without the engine. Set your DRM session manager provider or your error policy on it.
     *
     * Without this part, there is no P2P.
     */
    public val mediaSourceFactory: MediaSource.Factory,
    /**
     * The load control: yours, or the default one of Media3, which also limits the buffer in a live
     * stream.
     *
     * Without this part, the player of a live stream loads the segments over HTTP that peers could
     * give.
     */
    public val loadControl: LoadControl,
    /**
     * The bandwidth meter: yours, or the default one of Media3, which also uses what the engine
     * measures.
     *
     * Without this part, the player measures a wrong bandwidth for segments that were in memory
     * already, and can choose a wrong video quality.
     */
    public val bandwidthMeter: BandwidthMeter,
) {
    /** Sets the three parts on [builder] and gives [builder] back. */
    public fun applyTo(builder: ExoPlayer.Builder): ExoPlayer.Builder =
        builder
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
}
