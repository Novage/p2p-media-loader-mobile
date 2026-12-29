package com.novage.p2pml.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** What the core read from a manifest: the answer of [Core.processManifest]. */
public data class ProcessedManifest(
    /**
     * The streams whose segments the manifest lists. HLS: none for a master playlist, one for a
     * media playlist. DASH: one for each representation.
     */
    public val streams: List<ProcessedStream>,
    /**
     * Where to place the player in a live stream. Null when the stream is not live or has no
     * segments yet.
     */
    public val liveDelay: LiveDelay?,
)

/** A stream of a [ProcessedManifest]. Its times are in seconds, on the timeline of the manifest. */
public data class ProcessedStream(
    /** The ID of the stream on this device: see [Stream.runtimeId]. */
    public val key: String,
    /** The type of the stream. */
    public val type: StreamType,
    /** Whether the stream is live: new segments still come. */
    public val isLive: Boolean,
    /**
     * The start of the first segment in the list. It is 0 with no segments, and NaN when the core
     * cannot read a date of the playlist.
     */
    public val start: Double,
    /**
     * The end of the last segment in the list. It is 0 with no segments, and NaN when the core
     * cannot read a date of the playlist.
     */
    public val end: Double,
    /** How many segments the list has. */
    public val segmentCount: Int,
    /**
     * The length of the live window, where a DASH manifest states it and the list of the segments
     * does not show it exactly. Null for all others.
     */
    public val declaredWindow: Double?,
)

/**
 * Where the core wants the player in a live stream. The player stays some time behind the newest
 * segment, so that peers have time to share the segments between them. All values are in seconds.
 */
public data class LiveDelay(
    /**
     * How far behind the live edge the player must play. The live edge is the end of the newest
     * segment.
     */
    public val delay: Double,
    /** The average length of a segment, from which the core computed [delay]. */
    public val segment: Double,
    /**
     * How much the player may load ahead of its position. If it loads more, it takes segments over
     * HTTP that peers could give.
     */
    public val playerBuffer: Double,
    /**
     * How far behind the live edge the player may fall, such as after a pause, before it must go
     * back to [delay].
     */
    public val maxLiveLatency: Double,
)

internal fun JsonObject.toProcessedManifest(): ProcessedManifest =
    ProcessedManifest(
        requireNotNull(arrayOrNull("streams")) { "No streams" }
            .map { it.jsonObject.toProcessedStream() },
        objectOrNull("liveDelay")?.let {
            LiveDelay(
                it.requiredNumber("delay"),
                it.requiredNumber("segment"),
                it.requiredNumber("playerBuffer"),
                it.requiredNumber("maxLiveLatency"),
            )
        },
    )

private fun JsonObject.toProcessedStream() =
    ProcessedStream(
        key = text("key"),
        type = streamType("type"),
        isLive = requireNotNull(booleanOrNull("isLive")) { "No isLive" },
        // NaN in JS: a date that the engine's Date cannot read, as "+01", makes the times of the
        // segments NaN.
        start = number("start"),
        end = number("end"),
        segmentCount = requiredNumber("segmentCount").toInt(),
        declaredWindow = numberOrNull("declaredWindow"),
    )
