package com.novage.p2pml.sample

import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * Shows what [PlaybackService] plays: the video, and a [Panel] with the settings, the numbers and
 * the events. For a phone, a tablet and a TV.
 *
 * The intent's extras are the first [Settings]. They apply when the service starts: a service that
 * already plays keeps its own.
 *
 * Playback goes on when the activity stops, such as when the screen locks: the service plays, and
 * the activity connects to it again when it comes back. On a TV, it pauses.
 */
class MainActivity : Activity() {
    private lateinit var playerView: PlayerView
    private lateinit var content: LinearLayout
    private lateinit var panel: Panel
    private var isFullScreen = false
    // Android 13 and later: before, Back is a key.
    private val onBack =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            OnBackInvokedCallback(::leaveFullScreen)
        else null
    private val handler = Handler(Looper.getMainLooper())
    private var controller: ListenableFuture<MediaController>? = null

    private val listener =
        object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = keepScreenOn(player)
        }

    // The numbers change much more often than a viewer can read them.
    private val update =
        object : Runnable {
            override fun run() {
                PlaybackService.playback?.let(panel::show)
                handler.postDelayed(this, UPDATE_INTERVAL_MS)
            }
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

    // PlayerView's setters here are of Media3's unstable APIs.
    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PlaybackService.playback == null) PlaybackService.play(Settings(intent))
        playerView =
            PlayerView(this).apply {
                // A stall must show as one, not as a frozen frame.
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                if (PlaybackService.settings.panel)
                    setFullscreenButtonClickListener(::setFullScreen)
                // A TV remote reaches the player's controls through it, also when they are hidden.
                isFocusable = true
            }
        panel = Panel(this) { SettingsDialog(this, PlaybackService.settings, ::play).show() }
        content =
            LinearLayout(this).apply {
                // Android 15 and later draw the app under the system bars.
                fitsSystemWindows = true
                addView(playerView)
                addView(panel.view)
            }
        setContentView(content)
        arrange()
    }

    private fun play(settings: Settings) {
        PlaybackService.play(settings)
        // The session does not give the view's surface to its new player: without this, the new
        // player has no picture.
        val player = playerView.player
        playerView.player = null
        playerView.player = player
    }

    // The manifest keeps the activity when the screen turns.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        arrange()
    }

    // The panel is below the video, or beside it on a wide screen, such as a TV.
    private fun arrange() {
        val isWide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        content.orientation = if (isWide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        fun size(weight: Float) =
            if (isWide) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, weight)
        playerView.layoutParams = size(if (isWide) WIDE_VIDEO_WEIGHT else 1f)
        panel.view.layoutParams = size(if (isWide) 1f else TALL_PANEL_WEIGHT)
        panel.view.visibility =
            if (isFullScreen || !PlaybackService.settings.panel) View.GONE else View.VISIBLE
    }

    private fun setFullScreen(isFull: Boolean) {
        isFullScreen = isFull
        arrange()
        // Takes the Back of the system only while the video has the full screen.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && onBack != null) {
            if (isFull) {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    onBack,
                )
            } else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(onBack)
        }
    }

    @OptIn(UnstableApi::class)
    private fun leaveFullScreen() {
        playerView.setFullscreenButtonState(false)
        setFullScreen(false)
    }

    // Back leaves the full screen first. Before Android 13, it is a key.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK || !isFullScreen) {
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_UP) leaveFullScreen()
        return true
    }

    override fun onStart() {
        super.onStart()
        if (PlaybackService.settings.panel) update.run()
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
        handler.removeCallbacks(update)
        val future = controller ?: return
        controller = null
        // A TV shows no notification: its viewer could not stop the sound of an app that is gone.
        if (
            !isChangingConfigurations &&
                packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        ) {
            // Not through the controller, which may not be connected yet.
            PlaybackService.playback?.player?.pause()
        }
        // Removed first: clearing the surface still delivers events, which would turn the
        // screen-on flag back on.
        playerView.player?.removeListener(listener)
        playerView.keepScreenOn = false
        playerView.player = null
        // Ends the connection, not the playback: the service plays on.
        MediaController.releaseFuture(future)
    }

    private companion object {
        const val UPDATE_INTERVAL_MS = 1000L
        const val WIDE_VIDEO_WEIGHT = 2f
        const val TALL_PANEL_WEIGHT = 2f
    }
}
