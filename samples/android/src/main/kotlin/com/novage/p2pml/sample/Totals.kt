package com.novage.p2pml.sample

import android.os.Debug
import androidx.media3.common.C
import androidx.media3.common.Player
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * The totals of one run. The core's events come on the library's thread, and the player's on the
 * main thread.
 */
internal class Totals {
    val http = AtomicLong()
    val p2p = AtomicLong()
    val uploaded = AtomicLong()
    val httpChunks = AtomicLong()
    val httpSegments = AtomicLong()
    val peers = AtomicLong()
    var stalls = 0
        private set

    private var state = Player.STATE_IDLE

    /**
     * Takes the player's new state. A stall: the player had enough and now waits for data, while
     * the viewer plays.
     */
    fun isStall(playbackState: Int, toPlay: Boolean): Boolean {
        val isStall =
            state == Player.STATE_READY && playbackState == Player.STATE_BUFFERING && toPlay
        state = playbackState
        if (isStall) stalls++
        return isStall
    }

    override fun toString() =
        "totals http ${http.get()} p2p ${p2p.get()} uploaded ${uploaded.get()} " +
            "chunks ${httpChunks.get()} segments ${httpSegments.get()} " +
            "peers ${peers.get()} stalls $stalls"
}

/** The rows of the panel, by their names. Without [hasCounts], the core gives no numbers. */
internal fun numbersOf(player: Player, totals: Totals, hasCounts: Boolean): Map<String, String> {
    fun count(value: AtomicLong) = if (hasCounts) megabytes(value.get()) else NONE
    val height = player.videoSize.height
    // A VOD can have a live offset too, from the time of its recording.
    val delay = if (player.isCurrentMediaItemLive) player.currentLiveOffset else C.TIME_UNSET
    return linkedMapOf(
        "Player" to if (height > 0) "${stateOf(player)}, ${height}p" else stateOf(player),
        "Buffer" to seconds(player.totalBufferedDuration),
        "Behind live" to if (delay == C.TIME_UNSET) NONE else seconds(delay),
        "Stalls" to "${totals.stalls}",
        "From HTTP" to count(totals.http),
        "From peers" to count(totals.p2p),
        "To peers" to count(totals.uploaded),
        "Peers" to if (hasCounts) "${totals.peers.get()}" else NONE,
        // The core keeps its segments there.
        "Native memory" to megabytes(Debug.getNativeHeapAllocatedSize()),
    )
}

private fun stateOf(player: Player) =
    when (player.playbackState) {
        Player.STATE_BUFFERING -> "waits"
        Player.STATE_READY -> if (player.isPlaying) "plays" else "paused"
        Player.STATE_ENDED -> "ended"
        else -> "stopped"
    }

private fun seconds(ms: Long) = "%.1f s".format(Locale.US, ms / MS_PER_SECOND)

private fun megabytes(bytes: Long) = "%.1f MB".format(Locale.US, bytes / BYTES_PER_MB)

private const val MS_PER_SECOND = 1000.0
private const val BYTES_PER_MB = 1_000_000.0
private const val NONE = "–"
