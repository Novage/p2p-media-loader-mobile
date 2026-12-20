package com.novage.p2pml.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.source.ForwardingTimeline
import com.novage.p2pml.core.LiveDelay

/**
 * A live timeline with the core's placement, as the web adapters place their players: the window's
 * target live offset is [placement]'s delay, and its default position, where the player starts and
 * where `seekToDefaultPosition` goes, is that far behind the live edge, at the start of its
 * segment, as Media3 places its own: an HLS segment, or for DASH a segment of the first video
 * representation.
 *
 * A window keeps Media3's placement when the app gave the item a target offset of its own, as the
 * HLS.js adapter leaves an app's live sync alone, and when the stream's author gives one: an HLS
 * playlist's start (`EXT-X-START`), a DASH manifest's latency target (`ServiceDescription`).
 */
@OptIn(UnstableApi::class)
internal class PlacedTimeline(timeline: Timeline, private val placement: LiveDelay) :
    ForwardingTimeline(timeline) {
    // With a program date time, Media3 measures the live offset from now, not from the end of the
    // playlist: the offset of each window's edge from now, read once, as Media3 reads its own when
    // it builds a timeline, so that each read of a window is the same (Timeline.equals). A stream
    // clock ahead of the device's makes it negative, as in Media3.
    private val edgeMs =
        LongArray(timeline.windowCount) { index ->
            val window = timeline.getWindow(index, Window())
            if (window.windowStartTimeMs == C.TIME_UNSET) 0L
            else window.currentUnixTimeMs - window.windowStartTimeMs - window.durationMs
        }

    override fun getWindow(
        windowIndex: Int,
        window: Window,
        defaultPositionProjectionUs: Long,
    ): Window {
        super.getWindow(windowIndex, window, defaultPositionProjectionUs)
        val live = window.liveConfiguration
        if (live != null && ownsDelay(window)) {
            place(window, live, defaultPositionProjectionUs, edgeMs[windowIndex])
        }
        return window
    }

    private fun place(
        window: Window,
        live: MediaItem.LiveConfiguration,
        defaultPositionProjectionUs: Long,
        edgeMs: Long,
    ) {
        val delayUs = (placement.delay * C.MICROS_PER_SECOND).toLong()
        val delayedUs = (window.durationUs - delayUs).coerceIn(0, window.durationUs)
        val manifest = window.manifest
        window.defaultPositionUs =
            if (manifest is DashManifest) {
                // Projected before the snap, as DashTimeline projects its own default position.
                // DashTimeline snaps only a moving window; the engine snaps each window that it
                // places, as for HLS.
                val projectedUs =
                    delayedUs + if (window.isDynamic) defaultPositionProjectionUs else 0
                if (projectedUs > window.durationUs) C.TIME_UNSET
                else startOfDashSegment(manifest, window, projectedUs)
            } else {
                val startUs =
                    if (manifest is HlsManifest) {
                        startOfSegment(manifest.mediaPlaylist.segments, delayedUs)
                    } else {
                        delayedUs
                    }
                // Projected as SinglePeriodTimeline projects its own default position.
                val projectedUs = startUs + defaultPositionProjectionUs
                when {
                    !window.isDynamic || defaultPositionProjectionUs == 0L -> startUs
                    projectedUs > window.durationUs -> C.TIME_UNSET
                    else -> projectedUs
                }
            }
        window.liveConfiguration =
            live.buildUpon().setTargetOffsetMs(Util.usToMs(delayUs) + edgeMs).build()
    }

    internal companion object {
        /**
         * Whether the engine places live [window], and so owns its delay: not where the app gave
         * the item a target offset of its own, or the stream's author gives one, an HLS playlist
         * its start (`EXT-X-START`) or a DASH manifest its latency target (`ServiceDescription`).
         */
        fun ownsDelay(window: Window): Boolean {
            val authors =
                when (val manifest = window.manifest) {
                    is HlsManifest -> manifest.mediaPlaylist.startOffsetUs
                    is DashManifest -> manifest.serviceDescription?.targetOffsetMs
                    else -> null
                }
            return window.liveConfiguration != null &&
                window.durationUs != C.TIME_UNSET &&
                window.mediaItem.liveConfiguration.targetOffsetMs == C.TIME_UNSET &&
                (authors == null || authors == C.TIME_UNSET)
        }

        /**
         * The start of the segment of [positionUs], as Media3 starts a live HLS window, but never
         * the first segment of a longer window: the core places the player one segment inside the
         * window's tail, and the first segment is the one that the next reload removes. With
         * segments of different lengths, the position can fall in the first one.
         */
        fun startOfSegment(segments: List<HlsMediaPlaylist.Segment>, positionUs: Long): Long {
            if (segments.isEmpty()) return positionUs
            val index = Util.binarySearchFloor(segments, positionUs, true, true)
            return segments[index.coerceAtLeast(minOf(1, segments.lastIndex))].relativeStartTimeUs
        }

        /**
         * The start of the DASH segment of [positionUs] in [window], as Media3 starts a moving live
         * DASH window: a segment of the first representation of the period's first video adaptation
         * set, or [positionUs] when it has none, in the window. As for HLS, never the segment at
         * the window's start, which the window loses first, while the window has a later one.
         */
        fun startOfDashSegment(manifest: DashManifest, window: Window, positionUs: Long): Long {
            var periodIndex = 0
            var inPeriodUs = window.positionInFirstPeriodUs + positionUs
            var periodUs = manifest.getPeriodDurationUs(periodIndex)
            while (periodIndex < manifest.periodCount - 1 && inPeriodUs >= periodUs) {
                inPeriodUs -= periodUs
                periodIndex++
                periodUs = manifest.getPeriodDurationUs(periodIndex)
            }
            val period = manifest.getPeriod(periodIndex)
            val video = period.getAdaptationSetIndex(C.TRACK_TYPE_VIDEO)
            val index =
                if (video == C.INDEX_UNSET) null
                else period.adaptationSets[video].representations[0].index
            if (index == null || index.getSegmentCount(periodUs) == 0L) return positionUs
            val segment = index.getSegmentNum(inPeriodUs, periodUs)
            val startUs = positionUs + index.getTimeUs(segment) - inPeriodUs
            val nextUs = startUs + index.getDurationUs(segment, periodUs)
            val snappedUs = if (startUs <= 0 && nextUs < window.durationUs) nextUs else startUs
            // In the window: a segment that starts before it can end after it, and in a timeline
            // with gaps, the segment of a position can be out of it.
            return snappedUs.coerceIn(0, window.durationUs)
        }
    }
}
