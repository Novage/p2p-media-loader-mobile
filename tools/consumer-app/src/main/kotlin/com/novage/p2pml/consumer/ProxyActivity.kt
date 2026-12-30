package com.novage.p2pml.consumer

import android.app.Activity
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.novage.p2pml.core.CoreConfig
import com.novage.p2pml.core.PlaybackState
import com.novage.p2pml.proxy.PlayerAdapter
import com.novage.p2pml.proxy.ProxyP2PEngine
import com.novage.p2pml.proxy.ProxyP2PEngineConfig

/** The Android example of guides/other-players.md, with ExoPlayer as the other player. */
class ProxyActivity : Activity() {
    private lateinit var engine: ProxyP2PEngine
    private lateinit var player: ExoPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = ProxyP2PEngine(ProxyP2PEngineConfig(CoreConfig()))
        player = ExoPlayer.Builder(this).build()
        setContentView(PlayerView(this).also { it.player = player })

        val stream = engine.openStream(STREAM, Adapter(player))
        player.setMediaItem(MediaItem.fromUri(stream.localUrl))
        player.prepare()
        player.play()
    }

    override fun onDestroy() {
        player.release()
        engine.close()
        super.onDestroy()
    }

    private class Adapter(private val player: Player) : PlayerAdapter {
        override fun playbackState() =
            PlaybackState(
                bufferAhead = player.totalBufferedDuration / MS_PER_SECOND,
                rate = if (player.isPlaying) player.playbackParameters.speed.toDouble() else 0.0,
            )
    }

    private companion object {
        const val MS_PER_SECOND = 1000.0
    }
}
