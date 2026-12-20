package com.novage.p2pml.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.media3.PlacedTimeline.Companion.startOfDashSegment
import com.novage.p2pml.media3.PlacedTimeline.Companion.startOfSegment
import com.novage.p2pml.media3.PlayerWatch.Companion.isToPlay
import com.novage.p2pml.media3.PlayerWatch.Companion.isTooFarBehind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// The core's placement of a live window, and the watch's rule to go back to it.
@OptIn(UnstableApi::class)
class PlacedTimelineTest {
    private fun Timeline.window(projectionUs: Long = 0) =
        getWindow(0, Timeline.Window(), projectionUs)

    @Test
    fun theWindowGetsTheCoresPlacement() {
        val window = PlacedTimeline(liveTimeline(), PLACEMENT).window()
        assertEquals(DELAY_MS, window.liveConfiguration?.targetOffsetMs, "the target offset")
        assertEquals(LIVE_WINDOW_US - DELAY_US, window.defaultPositionUs, "the start, at the delay")
    }

    @Test
    fun theStartIsProjectedAsMedia3ProjectsItsOwn() {
        val placed = PlacedTimeline(liveTimeline(), PLACEMENT)
        assertEquals(
            LIVE_WINDOW_US - DELAY_US + PROJECTION_US,
            placed.window(PROJECTION_US).defaultPositionUs,
        )
        assertEquals(
            C.TIME_UNSET,
            placed.window(LIVE_WINDOW_US).defaultPositionUs,
            "past the window",
        )
    }

    @Test
    fun withAProgramDateTimeTheOffsetIsFromNow() {
        // The playlist ended 5 s ago: Media3 measures the live offset from now.
        val start = System.currentTimeMillis() - Util.usToMs(LIVE_WINDOW_US) - EDGE_MS
        val offset = PlacedTimeline(liveTimeline(windowStartTimeMs = start), PLACEMENT).window()
        val target = offset.liveConfiguration?.targetOffsetMs ?: 0
        assertTrue(target in DELAY_MS + EDGE_MS..DELAY_MS + EDGE_MS + SLACK_MS, "target $target ms")
        assertEquals(LIVE_WINDOW_US - DELAY_US, offset.defaultPositionUs, "the start, at the delay")
    }

    @Test
    fun aStreamClockAheadOfTheDeviceGivesASmallerOffset() {
        // The playlist ends 5 s after now, by the device's clock: Media3 keeps the edge negative.
        val start = System.currentTimeMillis() - Util.usToMs(LIVE_WINDOW_US) + EDGE_MS
        val window = PlacedTimeline(liveTimeline(windowStartTimeMs = start), PLACEMENT).window()
        val target = window.liveConfiguration?.targetOffsetMs ?: 0
        assertTrue(target in DELAY_MS - EDGE_MS..DELAY_MS - EDGE_MS + SLACK_MS, "target $target ms")
    }

    @Test
    fun theStartIsAtASegmentButNeverTheFirstOne() {
        // Segments of 4.04, 3.98, 4.00 and 4.02 s: the window's average is 4.01 s.
        val segments =
            listOf(0L, 4_040_000L, 8_020_000L, 12_020_000L).mapIndexed { index, startUs ->
                HlsMediaPlaylist.Segment(
                    "seg$index.ts",
                    null,
                    "",
                    0,
                    0,
                    startUs,
                    null,
                    null,
                    null,
                    0,
                    C.LENGTH_UNSET.toLong(),
                    false,
                    emptyList(),
                )
            }
        // The core's delay puts the position one average segment in: in the first segment.
        assertEquals(4_040_000L, startOfSegment(segments, 4_010_000L), "the second segment")
        assertEquals(8_020_000L, startOfSegment(segments, 9_000_000L), "the start of its segment")
        assertEquals(0L, startOfSegment(segments.take(1), 1_000_000L), "a window of one segment")
        assertEquals(1_000_000L, startOfSegment(emptyList(), 1_000_000L), "no segments")
    }

    // As Media3's own live timeline: a timeline must read the same each time (Timeline.equals).
    @Test
    fun eachReadOfAWindowIsTheSame() {
        val start = System.currentTimeMillis() - Util.usToMs(LIVE_WINDOW_US) - EDGE_MS
        val placed = PlacedTimeline(liveTimeline(windowStartTimeMs = start), PLACEMENT)
        val first = placed.window()
        Thread.sleep(READ_GAP_MS)
        assertEquals(first, placed.window())
    }

    @Test
    fun anAppsOwnTargetOffsetStays() {
        val item = appOffsetItem()
        val window = PlacedTimeline(liveTimeline(item), PLACEMENT).window()
        assertEquals(Util.usToMs(MEDIA3_OFFSET_US), window.liveConfiguration?.targetOffsetMs)
        assertEquals(LIVE_WINDOW_US - MEDIA3_OFFSET_US, window.defaultPositionUs)
    }

    @Test
    fun aDashWindowStartsAtAVideoSegmentButNeverTheFirstOne() {
        val manifest = dashManifest(LIVE_MPD)
        // 34 s behind the edge of 40 s: in the segment from 4 s to 8 s.
        val placed = PlacedTimeline(liveTimeline(manifest = manifest), DASH_PLACEMENT).window()
        assertEquals(DASH_DELAY_MS, placed.liveConfiguration?.targetOffsetMs, "the target offset")
        assertEquals(SEGMENT_US, placed.defaultPositionUs, "the start of its segment")
        val window = liveTimeline(manifest = manifest).window()
        assertEquals(SEGMENT_US, startOfDashSegment(manifest, window, 1_000_000L), "not the first")
        assertEquals(36_000_000L, startOfDashSegment(manifest, window, 39_000_000L), "the last")
        // As DashTimeline: projected first, then snapped; past the window, none.
        val projected = PlacedTimeline(liveTimeline(manifest = manifest), DASH_PLACEMENT)
        // 6 s, projected 3 s: 9 s, in the segment from 8 s.
        assertEquals(2 * SEGMENT_US, projected.window(3 * SECOND_US).defaultPositionUs, "projected")
        assertEquals(C.TIME_UNSET, projected.window(LIVE_WINDOW_US).defaultPositionUs, "past it")
        // One segment of 60 s, from 10 s before the window to 10 s after it: not before the window.
        val long = dashManifest(LIVE_MPD.replace("d=\"4\" r=\"9\"", "d=\"60\""))
        val inside = liveTimeline(manifest = long, positionInPeriodUs = 10 * SECOND_US).window()
        assertEquals(0L, startOfDashSegment(long, inside, 6 * SECOND_US), "the window's start")
        // In the window also where a timeline's segment of the position is out of it: a gap from
        // 4 s to 20 s, and a first segment at 60 s, 10 s past the window.
        val gap = dashManifest(LIVE_MPD.replace("<S t=\"0\"", "<S t=\"0\" d=\"4\"/><S t=\"20\""))
        val afterGap = liveTimeline(manifest = gap, positionInPeriodUs = 12 * SECOND_US).window()
        assertEquals(0L, startOfDashSegment(gap, afterGap, SECOND_US), "in a gap")
        val late = dashManifest(LIVE_MPD.replace("t=\"0\"", "t=\"60\""))
        assertEquals(LIVE_WINDOW_US, startOfDashSegment(late, inside, 6 * SECOND_US), "before it")
    }

    @Test
    fun aDashLatencyTargetKeepsMedia3sPlacement() {
        val manifest = dashManifest(LIVE_MPD.replace("<Period", SERVICE_DESCRIPTION + "<Period"))
        assertEquals(TARGET_MS, manifest.serviceDescription?.targetOffsetMs, "the MPD's target")
        val window = PlacedTimeline(liveTimeline(manifest = manifest), PLACEMENT).window()
        assertEquals(Util.usToMs(MEDIA3_OFFSET_US), window.liveConfiguration?.targetOffsetMs)
        assertEquals(LIVE_WINDOW_US - MEDIA3_OFFSET_US, window.defaultPositionUs)
    }

    private fun dashManifest(text: String): DashManifest =
        DashManifestParser().parse(Uri.parse(DASH_URL), text.byteInputStream())

    @Test
    fun aPlayerTooFarBehindGoesBack() {
        // Past the core's maxLiveLatency, a segment past the window's tail.
        assertFalse(isTooFarBehind(PLACEMENT.maxLiveLatency, WINDOW_S, PLACEMENT))
        assertTrue(isTooFarBehind(PLACEMENT.maxLiveLatency + 0.1, WINDOW_S, PLACEMENT))
        // In a wide (DVR) window, only past the window.
        assertFalse(isTooFarBehind(DVR_S, DVR_S, PLACEMENT))
        assertTrue(isTooFarBehind(DVR_S + 0.1, DVR_S, PLACEMENT))
    }

    @Test
    fun onlyAPlayerThatIsToPlayGoesBack() {
        assertTrue(isToPlay(true, Player.PLAYBACK_SUPPRESSION_REASON_NONE))
        assertFalse(isToPlay(false, Player.PLAYBACK_SUPPRESSION_REASON_NONE), "paused")
        assertFalse(
            isToPlay(true, Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS),
            "another app's audio, such as an alarm, holds it",
        )
    }

    private companion object {
        const val WINDOW_S = 40.0
        const val DELAY_MS = 36_000L
        const val DELAY_US = 36_000_000L
        const val PROJECTION_US = 2_000_000L
        const val EDGE_MS = 5_000L
        const val READ_GAP_MS = 20L
        const val SLACK_MS = 1_000L
        const val DVR_S = 300.0
        const val SEGMENT_US = 4_000_000L
        const val SECOND_US = 1_000_000L
        const val DASH_DELAY_MS = 34_000L
        val DASH_PLACEMENT = LiveDelay(34.0, 4.0, 30.0, 42.0)
        const val TARGET_MS = 20_000L
        const val DASH_URL = "https://example.com/live.mpd"
        const val SERVICE_DESCRIPTION =
            "<ServiceDescription id=\"0\"><Latency target=\"20000\"/></ServiceDescription>"
        // A live MPD of 10 video segments of 4 s in a timeline.
        const val LIVE_MPD =
            "<?xml version=\"1.0\"?>" +
                "<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"dynamic\"" +
                " availabilityStartTime=\"1970-01-01T00:00:00Z\" minBufferTime=\"PT2S\">" +
                "<Period id=\"0\" start=\"PT0S\"><AdaptationSet mimeType=\"video/mp4\">" +
                "<Representation id=\"v\" bandwidth=\"1000000\" codecs=\"avc1.4d401f\">" +
                "<SegmentTemplate media=\"v-\$Time\$.m4s\" timescale=\"1\">" +
                "<SegmentTimeline><S t=\"0\" d=\"4\" r=\"9\"/></SegmentTimeline>" +
                "</SegmentTemplate></Representation></AdaptationSet></Period></MPD>"
    }
}
