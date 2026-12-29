package com.novage.p2pml.sample

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.novage.p2pml.core.CoreConfig
import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.core.CoreEventListener
import com.novage.p2pml.core.DownloadSource
import com.novage.p2pml.media3.Media3P2PEngine
import com.novage.p2pml.media3.Media3P2PEngineConfig
import com.novage.p2pml.proxy.ProxyP2PEngine
import com.novage.p2pml.proxy.ProxyP2PEngineConfig

/**
 * One run of the sample: a player, and an engine of the library or none, for one [Settings]. Every
 * 10 s it logs the totals since it started (CONTRIBUTING.md, "The sample in a test swarm"). Used on
 * the main thread.
 */
class Playback(context: Context, private val settings: Settings) {
    // One of the two, or none.
    private var engine: Media3P2PEngine? = null
    private var proxyEngine: ProxyP2PEngine? = null
    private val totals = Totals()
    private val handler = Handler(Looper.getMainLooper())

    /** The last events, the newest last. */
    val events = ArrayDeque<String>()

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
                val toPlay =
                    player.playWhenReady &&
                        player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                if (totals.isStall(playbackState, toPlay)) note("stall")
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "playback error: ${error.errorCodeName}", error)
                show("playback error: ${error.errorCodeName}")
                // The Media3 engine starts a live player that fell out of the window again.
                // Without it (P2P off, or the local server), the sample does it, as the engine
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

    val player: ExoPlayer

    init {
        val builder =
            ExoPlayer.Builder(context)
                .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus= */ true)
                .setHandleAudioBecomingNoisy(true)
                // Holds the CPU and Wi-Fi while the player plays, also with the screen off: the
                // core's threads need them as the player's loads do.
                .setWakeMode(C.WAKE_MODE_NETWORK)
        val core =
            CoreConfig().apply {
                swarmId = settings.swarm
                segmentMemoryStorageLimit = settings.memoryLimit?.toDouble()
            }
        when (settings.mode) {
            Mode.MEDIA3 -> engine = Media3P2PEngine(Media3P2PEngineConfig(core))
            Mode.LOCAL_SERVER -> proxyEngine = ProxyP2PEngine(ProxyP2PEngineConfig(core))
            // The same player with no engine: the baseline of a measurement.
            Mode.OFF -> {}
        }
        // The core sends Kotlin only the events that a listener takes: with no listener, a
        // measurement gives the library's own cost.
        if (settings.totals) listen()
        player = engine?.buildPlayer(context, builder) ?: builder.build()
        player.addListener(listener)
        selectQuality()
    }

    private fun selectQuality() {
        val parameters =
            player.trackSelectionParameters
                .buildUpon()
                .setMaxVideoSize(Int.MAX_VALUE, settings.maxHeight ?: Int.MAX_VALUE)
        // A rendition is a swarm: the other peers of a test play the same one, also on a phone
        // whose screen is smaller than the top rendition. The selector skips a rendition that the
        // decoders do not support, or that is higher than maxHeight: the numbers show the height
        // that plays.
        if (settings.highest) {
            parameters.clearViewportSizeConstraints().setForceHighestSupportedBitrate(true)
        }
        player.trackSelectionParameters = parameters.build()
    }

    fun start() {
        note("play ${settings.stream}, P2P: ${settings.mode.title}, swarm ${settings.swarm}")
        val url = proxyEngine?.let(::openOnLocalServer) ?: settings.stream
        handler.postDelayed(logTotals, TOTALS_INTERVAL_MS)
        try {
            player.setMediaItem(MediaItem.fromUri(url))
        } catch (e: IllegalStateException) {
            // A type of stream whose part of Media3 the sample does not have, such as RTSP.
            Log.w(TAG, "cannot play", e)
            show("cannot play: ${e.message}")
            return
        }
        player.prepare()
        player.play()
    }

    fun release() {
        logLine()
        handler.removeCallbacksAndMessages(null)
        player.release()
        // After the player, which loads through the engine until it is released.
        engine?.close()
        proxyEngine?.close()
    }

    // The player is ExoPlayer with nothing of the library in it: it plays the URL that this gives.
    private fun openOnLocalServer(engine: ProxyP2PEngine): String {
        val stream = engine.openStream(settings.stream, ExoPlayerAdapter(player))
        note("local URL ${stream.localUrl}")
        return stream.localUrl
    }

    // On the engine that there is.
    private fun <T> on(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        engine?.addEventListener(event, listener)
        proxyEngine?.addEventListener(event, listener)
    }

    private fun listen() {
        // One HTTP chunk is one read of the body in JS, and one event of the bridge to it.
        on(CoreEvent.OnChunkDownloaded) {
            if (it.downloadSource == DownloadSource.HTTP) {
                totals.http.addAndGet(it.bytesLength)
                totals.httpChunks.incrementAndGet()
            } else totals.p2p.addAndGet(it.bytesLength)
        }
        on(CoreEvent.OnSegmentLoaded) {
            if (it.downloadSource == DownloadSource.HTTP) totals.httpSegments.incrementAndGet()
        }
        on(CoreEvent.OnChunkUploaded) { totals.uploaded.addAndGet(it.bytesLength) }
        on(CoreEvent.OnPeerConnect) {
            totals.peers.incrementAndGet()
            post("peer connected: ${it.peerId}")
        }
        on(CoreEvent.OnPeerClose) {
            totals.peers.decrementAndGet()
            post("peer closed: ${it.peerId}")
        }
        on(CoreEvent.OnSegmentError) {
            post("segment failed, ${it.downloadSource}: ${it.error.type} ${it.error.message}")
        }
        on(CoreEvent.OnPeerError) { post("peer error: ${it.error.message}") }
        on(CoreEvent.OnTrackerError) { post("tracker error: ${it.error.message}") }
    }

    // The core's events come on a thread of the library. After `release`, nobody shows them.
    private fun post(event: String) {
        handler.post { note(event) }
    }

    private fun note(event: String) {
        Log.i(TAG, event)
        show(event)
    }

    private fun show(event: String) {
        if (events.size == MAX_EVENTS) events.removeFirst()
        events.addLast(event)
    }

    // The height is 0 until the first video frame, then the height of the last frame.
    private fun logLine() =
        Log.i(TAG, "$totals playing ${player.isPlaying} height ${player.videoSize.height}")

    /** What the panel shows, by the name of the row. */
    fun numbers(): Map<String, String> =
        // The core counts the bytes: without it, there are no numbers.
        numbersOf(player, totals, hasCounts = settings.mode != Mode.OFF && settings.totals)

    private companion object {
        const val TAG = "P2pmlSample"
        const val TOTALS_INTERVAL_MS = 10_000L
        const val MAX_EVENTS = 50
    }
}
