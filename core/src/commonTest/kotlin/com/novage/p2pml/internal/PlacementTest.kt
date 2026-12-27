package com.novage.p2pml.internal

import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.ProcessedManifest
import com.novage.p2pml.core.ProcessedStream
import com.novage.p2pml.core.StreamType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(InternalP2pmlApi::class)
class PlacementTest {
    @Test
    fun aLiveMainPlaylistPlacesThePlayerAndAnEndedOneDoesNot() {
        fun manifest(type: StreamType, isLive: Boolean, liveDelay: LiveDelay?) =
            ProcessedManifest(
                listOf(ProcessedStream("live.m3u8", type, isLive, 0.0, 40.0, 10, null)),
                liveDelay,
            )
        var placement = placementAfter(null, manifest(StreamType.MAIN, true, PLACEMENT))
        assertEquals(PLACEMENT, placement)
        placement = placementAfter(placement, ProcessedManifest(emptyList(), null))
        placement = placementAfter(placement, manifest(StreamType.SECONDARY, true, AUDIO_PLACEMENT))
        assertEquals(PLACEMENT, placement, "a master or an audio playlist keeps it")
        placement = placementAfter(placement, manifest(StreamType.MAIN, true, null))
        assertEquals(PLACEMENT, placement, "a live main playlist with no segments keeps it")
        assertNull(placementAfter(placement, manifest(StreamType.MAIN, false, null)), "ended")
    }

    private companion object {
        val PLACEMENT = LiveDelay(36.0, 4.0, 32.0, 44.0)
        val AUDIO_PLACEMENT = LiveDelay(10.0, 2.0, 8.0, 14.0)
    }
}
