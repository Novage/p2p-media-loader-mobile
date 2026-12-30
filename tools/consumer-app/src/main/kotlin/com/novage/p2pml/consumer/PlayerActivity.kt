package com.novage.p2pml.consumer

import android.app.Activity
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.novage.p2pml.core.CoreConfig
import com.novage.p2pml.media3.Media3P2PEngine
import com.novage.p2pml.media3.Media3P2PEngineConfig

/** The Android example of README.md, with a real stream. */
class PlayerActivity : Activity() {
    private lateinit var engine: Media3P2PEngine
    private lateinit var player: ExoPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = Media3P2PEngine(Media3P2PEngineConfig(CoreConfig()))
        player = engine.buildPlayer(this)
        setContentView(PlayerView(this).also { it.player = player })

        player.setMediaItem(MediaItem.fromUri(STREAM))
        player.prepare()
        player.play()
    }

    override fun onDestroy() {
        // The player first: it loads through the engine.
        player.release()
        engine.close()
        super.onDestroy()
    }
}

const val STREAM = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
