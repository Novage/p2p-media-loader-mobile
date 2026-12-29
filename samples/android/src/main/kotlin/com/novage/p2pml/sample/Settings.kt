package com.novage.p2pml.sample

import android.content.Intent
import android.os.Bundle

/** How the sample plays. */
enum class Mode(val title: String) {
    MEDIA3("On, in Media3"),
    /** A plain ExoPlayer plays through the local server (specs/local-server.md). */
    LOCAL_SERVER("On, through the local server"),
    OFF("Off"),
}

/** A stream of the list in the settings. */
class TestStream(val title: String, val url: String)

/**
 * The settings of one run: from the intent's extras (CONTRIBUTING.md, "The sample in a test swarm"), or
 * from [SettingsDialog]. A blank extra is the same as no extra.
 */
data class Settings(
    val stream: String,
    /** Null: the URL of the stream names the swarm, as on a web page. */
    val swarm: String?,
    val mode: Mode,
    /** Keeps the rendition with the highest bitrate that the device's decoders support. */
    val highest: Boolean,
    /** No rendition above this height. */
    val maxHeight: Int?,
    /** The limit of the core's segment storage in MiB; null for the library's default. */
    val memoryLimit: Int?,
    /**
     * False: the sample does not listen to the core, whose events cost CPU, and the counts of the
     * core stay 0.
     */
    val totals: Boolean,
    /** False: only the video, so that a measurement does not count the panel. */
    val panel: Boolean,
) {
    constructor(
        intent: Intent
    ) : this(
        stream = intent.text("stream") ?: STREAMS[0].url,
        swarm = intent.text("swarm"),
        mode =
            when {
                !intent.getBooleanExtra("p2p", true) -> Mode.OFF
                intent.getBooleanExtra("proxy", false) -> Mode.LOCAL_SERVER
                else -> Mode.MEDIA3
            },
        highest = intent.getBooleanExtra("highest", false),
        maxHeight = intent.number("maxHeight"),
        memoryLimit = intent.number("memoryLimit"),
        totals = intent.getBooleanExtra("totals", true),
        panel = intent.getBooleanExtra("panel", true),
    )

    /** The extras that give these settings again. */
    fun toExtras() =
        Bundle().apply {
            putString("stream", stream)
            putString("swarm", swarm)
            putBoolean("p2p", mode != Mode.OFF)
            putBoolean("proxy", mode == Mode.LOCAL_SERVER)
            putBoolean("highest", highest)
            putInt("maxHeight", maxHeight ?: 0)
            putInt("memoryLimit", memoryLimit ?: 0)
            putBoolean("totals", totals)
            putBoolean("panel", panel)
        }

    companion object {
        val STREAMS =
            listOf(
                TestStream("BBB live", "https://live.novage.workers.dev/bbb/live.m3u8"),
                TestStream("BBB VOD", "https://live.novage.workers.dev/bbb/vod.m3u8"),
                TestStream("Mux VOD", "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"),
                TestStream(
                    "DASH live",
                    "https://livesim2.dashif.org/livesim2/testpic_2s/Manifest.mpd",
                ),
            )

        private fun Intent.text(name: String) = getStringExtra(name)?.ifBlank { null }

        private fun Intent.number(name: String) = getIntExtra(name, 0).takeIf { it > 0 }
    }
}
