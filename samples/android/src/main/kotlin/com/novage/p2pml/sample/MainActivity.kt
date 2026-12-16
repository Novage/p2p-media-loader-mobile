package com.novage.p2pml.sample

import android.app.Activity
import android.content.ComponentName
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * Shows the BBB live stream that [PlaybackService] plays with Media3, through P2P Media Loader.
 *
 * The intent's extras are the service's [PlaybackService.Settings]. They apply when the service
 * starts: a service that already plays keeps its own.
 *
 * Playback goes on when the activity stops, such as when the screen locks: the service plays, and
 * the activity connects to it again when it comes back.
 */
class MainActivity : Activity() {
    private lateinit var playerView: PlayerView
    private var controller: ListenableFuture<MediaController>? = null

    private val listener =
        object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = keepScreenOn(player)
        }

    // Media3's own wake-lock rule: on while the player plays or stalls, so that a long stall
    // shows instead of locking the device; off when it is paused, has ended or has failed. Like
    // Media3's rule, it stays on while a transient loss of audio focus holds playback.
    private fun keepScreenOn(player: Player) {
        playerView.keepScreenOn =
            player.playWhenReady &&
                (player.playbackState == Player.STATE_BUFFERING ||
                    player.playbackState == Player.STATE_READY)
    }

    // setShowBuffering is one of Media3's unstable APIs.
    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaybackService.settings = PlaybackService.Settings(intent)
        playerView =
            PlayerView(this).apply {
                // Android 15 and later draw the app under the system bars.
                fitsSystemWindows = true
                // A stall must show as one, not as a frozen frame.
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            }
        setContentView(playerView)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controller = future
        // The future completes on the main thread.
        future.addListener(
            {
                // A stop before the connection released it: nothing to show.
                if (controller !== future) return@addListener
                val player = future.get()
                player.addListener(listener)
                playerView.player = player
                // The listener gets no event for the state that the player already has, such
                // as when the activity comes back to a service that plays.
                keepScreenOn(player)
            },
            MoreExecutors.directExecutor(),
        )
    }

    override fun onStop() {
        super.onStop()
        val future = controller ?: return
        controller = null
        // Removed first: clearing the surface still delivers events, which would turn the
        // screen-on flag back on.
        playerView.player?.removeListener(listener)
        playerView.keepScreenOn = false
        playerView.player = null
        // Ends the connection, not the playback: the service plays on.
        MediaController.releaseFuture(future)
    }
}
