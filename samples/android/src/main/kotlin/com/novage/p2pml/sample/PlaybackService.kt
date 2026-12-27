package com.novage.p2pml.sample

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.novage.p2pml.core.CoreConfig
import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.core.CoreEventListener
import com.novage.p2pml.core.DownloadSource
import com.novage.p2pml.media3.Media3P2PEngine
import com.novage.p2pml.media3.Media3P2PEngineConfig
import com.novage.p2pml.proxy.ProxyP2PEngine
import com.novage.p2pml.proxy.ProxyP2PEngineConfig
import java.util.concurrent.atomic.AtomicLong

/**
 * Plays the stream in a media session, so that playback goes on with the screen locked or with
 * another app in front (specs/api.md, "Media3", "Background"). The player and the engine live as
 * long as the service; [MainActivity] only shows the player.
 *
 * The service takes its [Settings] from the activity that started it. Every 10 s it logs the totals
 * since it started (README.md, "The sample in a test swarm").
 */
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private lateinit var player: ExoPlayer
    // One of the two, or none.
    private var engine: Media3P2PEngine? = null
    private var proxyEngine: ProxyP2PEngine? = null
    private val totals = Totals()
    private val handler = Handler(Looper.getMainLooper())

    private val logTotals =
        object : Runnable {
            override fun run() {
                logLine()
                handler.postDelayed(this, TOTALS_INTERVAL_MS)
            }
        }

    private val listener =
        object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                // A player that another app's audio holds, such as a call or an alarm, is not
                // stalled: the viewer sees no stall.
                totals.playbackStateChanged(
                    playbackState,
                    player.playWhenReady &&
                        player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "playback error: ${error.errorCodeName}", error)
                // The Media3 engine starts a live player that fell out of the window again.
                // Without it (p2p false, or the local server), the sample does it, as the engine
                // does, so that a measurement goes on.
                if (
                    engine == null &&
                        error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
                ) {
                    player.seekToDefaultPosition()
                    player.prepare()
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        val builder =
            ExoPlayer.Builder(this)
                .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus= */ true)
                .setHandleAudioBecomingNoisy(true)
                // Holds the CPU and Wi-Fi while the player plays, also with the screen off: the
                // core's threads need them as the player's loads do.
                .setWakeMode(C.WAKE_MODE_NETWORK)
        // With p2p false, the same player with no engine: the baseline of a measurement.
        engine = if (settings.p2p && !settings.proxy) newEngine(settings) else null
        player = engine?.buildPlayer(this, builder) ?: builder.build()
        player.addListener(listener)
        if (settings.highest) {
            // A rendition is a swarm: the other peers of a test play the same one, also on a
            // phone whose screen is smaller than the top rendition. The selector skips a
            // rendition that the decoders do not support, or that is higher than maxHeight: the
            // line shows the height that plays.
            player.trackSelectionParameters =
                player.trackSelectionParameters
                    .buildUpon()
                    .clearViewportSizeConstraints()
                    .setForceHighestSupportedBitrate(true)
                    .setMaxVideoSize(Int.MAX_VALUE, settings.maxHeight ?: Int.MAX_VALUE)
                    .build()
        }
        val stream = settings.stream ?: STREAM_URL
        player.setMediaItem(
            MediaItem.fromUri(
                if (settings.p2p && settings.proxy) openOnLocalServer(stream) else stream
            )
        )
        player.prepare()
        player.play()
        // A tap on the media notification brings the sample's activity back. Its intent has the
        // run's extras, so that a new activity sets the same settings again.
        val activity =
            Intent(this, MainActivity::class.java)
                .putExtras(settings.extras)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        session =
            MediaSession.Builder(this, player)
                .setSessionActivity(
                    PendingIntent.getActivity(
                        this,
                        0,
                        activity,
                        // The extras of this run, not of an earlier one.
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                )
                .build()
        handler.postDelayed(logTotals, TOTALS_INTERVAL_MS)
    }

    private fun newEngine(settings: Settings): Media3P2PEngine {
        val engine = Media3P2PEngine(Media3P2PEngineConfig(coreConfig(settings)))
        listen(
            object : Events {
                override fun <T> on(event: CoreEvent<T>, listener: CoreEventListener<T>) =
                    engine.addEventListener(event, listener)
            }
        )
        return engine
    }

    // The player is ExoPlayer with nothing of the library in it: it plays the URL that this gives.
    private fun openOnLocalServer(url: String): String {
        val engine = ProxyP2PEngine(ProxyP2PEngineConfig(coreConfig(settings)))
        proxyEngine = engine
        listen(
            object : Events {
                override fun <T> on(event: CoreEvent<T>, listener: CoreEventListener<T>) =
                    engine.addEventListener(event, listener)
            }
        )
        val stream = engine.openStream(url, ExoPlayerAdapter(player))
        Log.i(TAG, "local URL ${stream.localUrl}")
        return stream.localUrl
    }

    private fun coreConfig(settings: Settings) = CoreConfig().apply { swarmId = settings.swarm }

    // The events of either engine.
    private interface Events {
        fun <T> on(event: CoreEvent<T>, listener: CoreEventListener<T>)
    }

    private fun listen(engine: Events) {
        // The core sends Kotlin only the events that a listener takes: with no listener, a
        // measurement gives the library's own cost.
        if (!settings.totals) return
        // One HTTP chunk is one read of the body in JS, and one event of the bridge to it.
        engine.on(CoreEvent.OnChunkDownloaded) {
            if (it.downloadSource == DownloadSource.HTTP) {
                totals.http.addAndGet(it.bytesLength)
                totals.httpChunks.incrementAndGet()
            } else totals.p2p.addAndGet(it.bytesLength)
        }
        engine.on(CoreEvent.OnSegmentLoaded) {
            if (it.downloadSource == DownloadSource.HTTP) totals.httpSegments.incrementAndGet()
        }
        engine.on(CoreEvent.OnChunkUploaded) { totals.uploaded.addAndGet(it.bytesLength) }
        engine.on(CoreEvent.OnPeerConnect) { totals.peers.incrementAndGet() }
        engine.on(CoreEvent.OnPeerClose) { totals.peers.decrementAndGet() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    // Media3 asks Android to start the service again after its process dies, with no intent:
    // it would then play by itself, with the default settings in place of the run's.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    // A swipe of the sample out of the recent apps stops it, also while it plays: Media3's default
    // plays on. pauseAllPlayersAndStopSelf is one of Media3's unstable APIs.
    @OptIn(UnstableApi::class)
    override fun onTaskRemoved(rootIntent: Intent?) = pauseAllPlayersAndStopSelf()

    override fun onDestroy() {
        handler.removeCallbacks(logTotals)
        logLine()
        session.release()
        player.release()
        // After the player, which loads through the engine until it is released.
        engine?.close()
        proxyEngine?.close()
        super.onDestroy()
    }

    // The height is 0 until the first video frame, then the height of the last frame.
    private fun logLine() =
        Log.i(TAG, "$totals playing ${player.isPlaying} height ${player.videoSize.height}")

    /**
     * The sample's optional intent extras, for a test swarm (README.md, "The sample in a test
     * swarm"): the swarm ID (`swarm`), the stream URL (`stream`), and a fixed rendition
     * (`highest`): the one with the highest bitrate that the phone's decoders support, and no
     * higher than `maxHeight` when it is set. With `p2p` false, the sample plays with Media3 alone,
     * as the baseline of a measurement (tools/phone-measure/README.md). With `proxy` true, a plain
     * ExoPlayer plays through the local server (specs/local-server.md). With `totals` false, the
     * sample does not listen to the core, whose events cost CPU: the line's counts of the core then
     * stay 0. A blank extra is the same as no extra.
     */
    class Settings(intent: Intent) {
        // For the notification's intent. getExtras gives a copy.
        val extras: Bundle = intent.extras ?: Bundle()
        val swarm = intent.getStringExtra("swarm")?.ifBlank { null }
        val stream = intent.getStringExtra("stream")?.ifBlank { null }
        val highest = intent.getBooleanExtra("highest", false)
        val maxHeight = intent.getIntExtra("maxHeight", 0).takeIf { it > 0 }
        val p2p = intent.getBooleanExtra("p2p", true)
        val proxy = intent.getBooleanExtra("proxy", false)
        val totals = intent.getBooleanExtra("totals", true)
    }

    /**
     * The totals of one run of the service. The core's events come on the library's thread, and the
     * player's on the main thread.
     */
    private class Totals {
        val http = AtomicLong()
        val p2p = AtomicLong()
        val uploaded = AtomicLong()
        val httpChunks = AtomicLong()
        val httpSegments = AtomicLong()
        val peers = AtomicLong()
        private var stalls = 0
        private var state = Player.STATE_IDLE

        // A stall: the player had enough and now waits for data, while the viewer plays.
        fun playbackStateChanged(playbackState: Int, toPlay: Boolean) {
            if (state == Player.STATE_READY && playbackState == Player.STATE_BUFFERING && toPlay)
                stalls++
            state = playbackState
        }

        override fun toString() =
            "totals http ${http.get()} p2p ${p2p.get()} uploaded ${uploaded.get()} " +
                "chunks ${httpChunks.get()} segments ${httpSegments.get()} " +
                "peers ${peers.get()} stalls $stalls"
    }

    companion object {
        /**
         * The settings of the next start of the service: [MainActivity] sets them before it
         * connects, in the same process and on the main thread. A service that runs keeps the
         * settings that it started with.
         */
        var settings = Settings(Intent())

        private const val TAG = "P2pmlSample"
        private const val STREAM_URL = "https://live.novage.workers.dev/bbb/live.m3u8"
        private const val TOTALS_INTERVAL_MS = 10_000L
    }
}
