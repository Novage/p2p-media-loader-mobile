package com.novage.p2pml.internal

import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.ProcessedManifest
import com.novage.p2pml.core.ProcessedStream
import com.novage.p2pml.core.StreamType

/**
 * The placement after [manifest], from [placement]: a live main playlist places the player, as the
 * web adapters place theirs from the main stream; a main playlist that is not live, such as one
 * that ended, does not. One that the core gives no placement for keeps the last: one with no
 * segments, or one whose times the core cannot read (KNOWN-ISSUES.md). An audio playlist is of a
 * secondary stream, and a master playlist lists none.
 */
@InternalP2pmlApi
public fun placementAfter(placement: LiveDelay?, manifest: ProcessedManifest): LiveDelay? {
    val main = manifest.streams.filter { it.type == StreamType.MAIN }
    return when {
        main.isEmpty() -> placement
        main.none(ProcessedStream::isLive) -> null
        else -> manifest.liveDelay ?: placement
    }
}
