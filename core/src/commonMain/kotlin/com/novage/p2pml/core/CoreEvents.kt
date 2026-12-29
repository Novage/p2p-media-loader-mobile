package com.novage.p2pml.core

import kotlin.native.HiddenFromObjC
import kotlinx.serialization.json.JsonObject

/**
 * An event of the library, for `addEventListener` of [Core] and of the engines of the players. Its
 * type gives the type of the details:
 * ```kotlin
 * engine.addEventListener(CoreEvent.OnChunkDownloaded) { chunk ->
 *     if (chunk.downloadSource == DownloadSource.P2P) p2pBytes += chunk.bytesLength
 * }
 * ```
 *
 * In Swift, use [CoreEvent] with `EventListener`: the event is `CoreEventOnChunkDownloaded.shared`.
 */
public sealed class CoreEvent<T>(internal val name: String, private val parse: (JsonObject) -> T) {
    /** The details of the event from the bridge's [json]. */
    internal fun detailsOf(json: String): T = parse(jsonObjectOf(json))

    /**
     * The core read a new stream, such as a video quality, from a manifest. Once for each stream.
     */
    public data object OnStreamAdded :
        CoreEvent<StreamAddedDetails>(
            "onStreamAdded",
            { StreamAddedDetails(it.objectOf("stream").toStream()) },
        )

    /**
     * The core could not take a stream, because [StreamConfig.streamIdBuilder] or
     * [StreamConfig.swarmIdFunction] failed or gave an empty text. The stream plays without P2P.
     */
    public data object OnStreamRegistrationError :
        CoreEvent<StreamRegistrationErrorDetails>(
            "onStreamRegistrationError",
            {
                StreamRegistrationErrorDetails(
                    it.text("runtimeId"),
                    it.streamType("streamType"),
                    it.propertiesOf(),
                    it.error("error"),
                )
            },
        )

    /**
     * The player requested a segment that the core does not know from the manifest. The segment
     * loads without P2P. Many of these events mean that the stream gets less P2P than it can.
     */
    public data object OnSegmentRegistryMiss :
        CoreEvent<SegmentRegistryMissDetails>(
            "onSegmentRegistryMiss",
            { SegmentRegistryMissDetails(it.text("url"), it.byteRangeOf()) },
        )

    /** The download of a segment started, from a peer or over HTTP. */
    public data object OnSegmentStart :
        CoreEvent<SegmentStartDetails>(
            "onSegmentStart",
            {
                SegmentStartDetails(
                    it.segment(),
                    it.downloadSource(),
                    it.textOrNull("peerId"),
                    it.text("infoHash"),
                    it.streamType("streamType"),
                )
            },
        )

    /** The core has a whole segment, from a peer or over HTTP. */
    public data object OnSegmentLoaded :
        CoreEvent<SegmentLoadDetails>(
            "onSegmentLoaded",
            {
                SegmentLoadDetails(
                    it.segment(),
                    it.downloadSource(),
                    it.textOrNull("peerId"),
                    it.text("infoHash"),
                    it.streamType("streamType"),
                    it.long("bytesLength"),
                )
            },
        )

    /**
     * A try to download a segment failed. The core can try again or use another source, so this is
     * not an error of the playback.
     */
    public data object OnSegmentError :
        CoreEvent<SegmentErrorDetails>(
            "onSegmentError",
            {
                SegmentErrorDetails(
                    it.segment(),
                    it.downloadSource(),
                    it.textOrNull("peerId"),
                    it.text("infoHash"),
                    it.streamType("streamType"),
                    it.error("error"),
                )
            },
        )

    /**
     * The core stopped the download of a segment before its end, such as after a seek. This is not
     * an error.
     */
    public data object OnSegmentAbort :
        CoreEvent<SegmentAbortDetails>(
            "onSegmentAbort",
            {
                SegmentAbortDetails(
                    it.segment(),
                    if (it.textOrNull("downloadSource") != null) it.downloadSource() else null,
                    it.textOrNull("peerId"),
                    it.text("infoHash"),
                    it.streamType("streamType"),
                )
            },
        )

    /** A connection to a peer opened. */
    public data object OnPeerConnect : CoreEvent<PeerDetails>("onPeerConnect", { it.peerDetails() })

    /** A connection to a peer did not open. This is usual on some networks. */
    public data object OnPeerConnectError :
        CoreEvent<PeerConnectErrorDetails>(
            "onPeerConnectError",
            { json ->
                json.peerDetails().run {
                    PeerConnectErrorDetails(
                        peerId,
                        infoHash,
                        streamType,
                        trackerUrl,
                        json.error("error"),
                    )
                }
            },
        )

    /** A connection to a peer closed, for any reason. */
    public data object OnPeerClose : CoreEvent<PeerDetails>("onPeerClose", { it.peerDetails() })

    /** A connection to a peer failed while it was open. [OnPeerClose] comes after it. */
    public data object OnPeerError :
        CoreEvent<PeerErrorDetails>(
            "onPeerError",
            { json ->
                json.peerDetails().run {
                    PeerErrorDetails(peerId, infoHash, streamType, trackerUrl, json.error("error"))
                }
            },
        )

    /**
     * A download from a peer timed out. The core keeps the peer until there are
     * [DynamicStreamConfig.p2pErrorRetries] in a row.
     */
    public data object OnPeerWarning :
        CoreEvent<PeerWarningDetails>(
            "onPeerWarning",
            { json ->
                json.peerDetails().run {
                    PeerWarningDetails(
                        peerId,
                        infoHash,
                        streamType,
                        trackerUrl,
                        json.error("warning"),
                    )
                }
            },
        )

    /**
     * A part of a segment arrived, from a peer or over HTTP. Add up the bytes of these events for
     * statistics of P2P. They come often: do little work for each one.
     */
    public data object OnChunkDownloaded :
        CoreEvent<ChunkDownloadedDetails>(
            "onChunkDownloaded",
            {
                ChunkDownloadedDetails(
                    it.long("bytesLength"),
                    it.downloadSource(),
                    it.textOrNull("peerId"),
                    it.streamType("streamType"),
                    it.text("infoHash"),
                )
            },
        )

    /** A part of a segment went to a peer. These events come often. */
    public data object OnChunkUploaded :
        CoreEvent<ChunkUploadedDetails>(
            "onChunkUploaded",
            {
                ChunkUploadedDetails(
                    it.long("bytesLength"),
                    it.text("peerId"),
                    it.streamType("streamType"),
                    it.text("infoHash"),
                )
            },
        )

    /** A request to a tracker failed, such as with no network. The core tries again later. */
    public data object OnTrackerError :
        CoreEvent<TrackerErrorDetails>(
            "onTrackerError",
            {
                TrackerErrorDetails(
                    it.text("trackerUrl"),
                    it.text("infoHash"),
                    it.streamType("streamType"),
                    it.error("error"),
                )
            },
        )

    /** A tracker answered with a warning, or an offer to a peer through it failed. */
    public data object OnTrackerWarning :
        CoreEvent<TrackerWarningDetails>(
            "onTrackerWarning",
            {
                TrackerWarningDetails(
                    it.text("trackerUrl"),
                    it.text("infoHash"),
                    it.streamType("streamType"),
                    it.error("warning"),
                )
            },
        )
}

/** A listener of an event, for `addEventListener` of [Core] and of the engines of the players. */
@HiddenFromObjC
public fun interface CoreEventListener<T> {
    /**
     * Gets the [details] of one event. The library calls it on a background thread, one event at a
     * time and in order. It can take its time and can call the library. To change the UI, go to the
     * main thread first. If it throws, the log gets a warning, and the other listeners still get
     * the event.
     */
    public fun onEvent(details: T)
}

/** Where a segment came from. */
public enum class DownloadSource {
    /** The origin or its CDN. */
    HTTP,

    /** Another viewer. */
    P2P,
}

/** A segment of a stream. */
public data class Segment(
    /** The ID of the segment on this device: its URL, and its byte range if it has one. */
    public val runtimeId: String,
    /**
     * The ID of the segment in its stream, the same for each peer. HLS: the media sequence number.
     * DASH: the start time, in units of 100 ms.
     */
    public val externalId: Long,
    /** The URL of the segment. */
    public val url: String,
    /** The bytes of the segment in the file; null when the segment is the whole file. */
    public val byteRange: ByteRange?,
    /**
     * The start of the segment, in seconds, on a timeline that the manifest defines. Compare it
     * only with other segments of the same stream, not with the position of the player.
     */
    public val startTime: Double,
    /** The end of the segment, in seconds, on the timeline of [startTime]. */
    public val endTime: Double,
)

/** What the manifest says about a stream. A field is null when the manifest does not say it. */
public data class StreamProperties(
    /** The bandwidth that the stream needs, in bits per second. An audio rendition can have 0. */
    public val bitrate: Double?,
    /** The codecs, as the manifest writes them, such as `avc1.64001f,mp4a.40.2`. */
    public val codecs: String?,
    /** The width of the video, in pixels. */
    public val width: Int?,
    /** The height of the video, in pixels. */
    public val height: Int?,
    /** The language of the audio, such as `en`. */
    public val language: String?,
    /** The audio channels, as the manifest writes them, such as `2`. */
    public val channels: String?,
    /** HLS: the name of the rendition. DASH: the ID of an audio representation. */
    public val name: String?,
    /** The frame rate, as the manifest writes it, such as `29.970` or `30000/1001`. */
    public val frameRate: String?,
    /** HLS: the video range, such as `SDR` or `PQ`. DASH: null. */
    public val videoRange: String?,
)

/** A stream that the core knows: a video quality, or an audio rendition of its own. */
public data class Stream(
    /**
     * The ID of the stream on this device. HLS: the URL of its playlist. DASH: its ID in the MPD.
     */
    public val runtimeId: String,
    /** The type of the stream. */
    public val type: StreamType,
    /** What the manifest says about the stream. */
    public val properties: StreamProperties,
    /** The name of the content: see [StreamConfig.swarmId]. */
    public val swarmId: String,
    /**
     * The name of the stream in its content, such as `main0`: see [StreamConfig.streamIdBuilder].
     */
    public val streamId: String,
    /**
     * The name of the stream's swarm: the version of the peer protocol, [swarmId] and [streamId].
     * Peers with the same name share segments. Compare it on two devices that do not find each
     * other.
     */
    public val streamSwarmId: String,
    /** The hash of [streamSwarmId], by which the trackers know the swarm. */
    public val infoHash: String,
)

/** An error or a warning of an event. */
public data class EventError(
    /**
     * The group of the error: `RequestError`, `PeerError`, `PeerWarning`, `PeerConnectError`,
     * `TrackerError`, `TrackerWarning`, or `Error` for one with no [type].
     */
    public val name: String,
    /** The kind of the error, for code, such as `http-error` or `peer-closed`; null for none. */
    public val type: String?,
    /** The text for people. It can be empty. */
    public val message: String,
    /**
     * When a `RequestError` occurred, in milliseconds of a clock of the core; null for the others.
     * Only the difference of two times has a meaning.
     */
    public val timestamp: Double?,
    /** The error that caused this one, or null. */
    public val cause: EventError?,
)

/** The details of [CoreEvent.OnStreamAdded]. */
public data class StreamAddedDetails(
    /** The new stream. */
    public val stream: Stream
)

/** The details of [CoreEvent.OnStreamRegistrationError]. */
public data class StreamRegistrationErrorDetails(
    /** The ID of the stream: see [Stream.runtimeId]. */
    public val runtimeId: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** What the manifest says about the stream. */
    public val properties: StreamProperties,
    /** What failed. */
    public val error: EventError,
)

/** The details of [CoreEvent.OnSegmentRegistryMiss]. */
public data class SegmentRegistryMissDetails(
    /** The URL that the player requested. */
    public val url: String,
    /** The bytes that the player requested; null for the whole file. */
    public val byteRange: ByteRange?,
)

/** The details of [CoreEvent.OnSegmentStart]. */
public data class SegmentStartDetails(
    /** The segment. */
    public val segment: Segment,
    /** Where the segment comes from. */
    public val downloadSource: DownloadSource,
    /** The ID of the peer that sends it; null for HTTP. */
    public val peerId: String?,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
)

/** The details of [CoreEvent.OnSegmentLoaded]. */
public data class SegmentLoadDetails(
    /** The segment. */
    public val segment: Segment,
    /** Where the segment came from. */
    public val downloadSource: DownloadSource,
    /** The ID of the peer that sent it; null for HTTP. */
    public val peerId: String?,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The size of the segment, in bytes. */
    public val bytesLength: Long,
)

/** The details of [CoreEvent.OnSegmentError]. */
public data class SegmentErrorDetails(
    /** The segment. */
    public val segment: Segment,
    /** The source that failed. */
    public val downloadSource: DownloadSource,
    /**
     * The ID of the peer; null for HTTP. An HTTP download has one too when it went on from the
     * bytes of a peer, and these were wrong.
     */
    public val peerId: String?,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** What failed. */
    public val error: EventError,
)

/** The details of [CoreEvent.OnSegmentAbort]. */
public data class SegmentAbortDetails(
    /** The segment. */
    public val segment: Segment,
    /** Where the segment came from; null when no source was chosen yet. */
    public val downloadSource: DownloadSource?,
    /** The ID of the peer that sent it; null for HTTP or for no source. */
    public val peerId: String?,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
)

/** The details of [CoreEvent.OnPeerConnect] and [CoreEvent.OnPeerClose]. */
public data class PeerDetails(
    /** The ID of the peer. */
    public val peerId: String,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The tracker through which the peer was found. */
    public val trackerUrl: String,
)

/** The details of [CoreEvent.OnPeerConnectError]. */
public data class PeerConnectErrorDetails(
    /** The ID of the peer. */
    public val peerId: String,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The tracker through which the peer was found. */
    public val trackerUrl: String,
    /** Why the connection did not open. */
    public val error: EventError,
)

/** The details of [CoreEvent.OnPeerError]. */
public data class PeerErrorDetails(
    /** The ID of the peer. */
    public val peerId: String,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The tracker through which the peer was found. */
    public val trackerUrl: String,
    /** What failed. */
    public val error: EventError,
)

/** The details of [CoreEvent.OnPeerWarning]. */
public data class PeerWarningDetails(
    /** The ID of the peer. */
    public val peerId: String,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The tracker through which the peer was found. */
    public val trackerUrl: String,
    /** The warning. */
    public val warning: EventError,
)

/** The details of [CoreEvent.OnChunkDownloaded]. */
public data class ChunkDownloadedDetails(
    /** The size of this part, in bytes. */
    public val bytesLength: Long,
    /** Where this part came from. */
    public val downloadSource: DownloadSource,
    /** The ID of the peer that sent it; null for HTTP. */
    public val peerId: String?,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
)

/** The details of [CoreEvent.OnChunkUploaded]. */
public data class ChunkUploadedDetails(
    /** The size of this part, in bytes. */
    public val bytesLength: Long,
    /** The ID of the peer that got it. */
    public val peerId: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
)

/** The details of [CoreEvent.OnTrackerError]. */
public data class TrackerErrorDetails(
    /** The URL of the tracker. */
    public val trackerUrl: String,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** What failed. */
    public val error: EventError,
)

/** The details of [CoreEvent.OnTrackerWarning]. */
public data class TrackerWarningDetails(
    /** The URL of the tracker. */
    public val trackerUrl: String,
    /** The info hash of the swarm, by which the trackers know it. */
    public val infoHash: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The warning. */
    public val warning: EventError,
)

internal fun JsonObject.streamType(name: String) =
    if (text(name) == "main") StreamType.MAIN else StreamType.SECONDARY

private fun JsonObject.downloadSource() =
    if (text("downloadSource") == "p2p") DownloadSource.P2P else DownloadSource.HTTP

internal fun JsonObject.byteRangeOf(name: String = "byteRange"): ByteRange? =
    objectOrNull(name)?.let { ByteRange(it.long("start"), it.long("end")) }

private fun JsonObject.segment(): Segment =
    objectOf("segment").let {
        Segment(
            it.text("runtimeId"),
            it.long("externalId"),
            it.text("url"),
            it.byteRangeOf(),
            it.number("startTime"),
            it.number("endTime"),
        )
    }

internal fun JsonObject.toStream() =
    Stream(
        text("runtimeId"),
        streamType("type"),
        propertiesOf(),
        text("swarmId"),
        text("streamId"),
        text("streamSwarmId"),
        text("infoHash"),
    )

internal fun JsonObject.propertiesOf(): StreamProperties {
    val properties = objectOrNull("properties") ?: JsonObject(emptyMap())
    return StreamProperties(
        bitrate = properties.numberOrNull("bitrate"),
        codecs = properties.textOrNull("codecs"),
        width = properties.numberOrNull("width")?.toInt(),
        height = properties.numberOrNull("height")?.toInt(),
        language = properties.textOrNull("language"),
        channels = properties.textOrNull("channels"),
        name = properties.textOrNull("name"),
        frameRate = properties.textOrNull("frameRate"),
        videoRange = properties.textOrNull("videoRange"),
    )
}

private fun JsonObject.peerDetails() =
    PeerDetails(text("peerId"), text("infoHash"), streamType("streamType"), text("trackerUrl"))

private fun JsonObject.error(name: String): EventError =
    objectOrNull(name)?.toError() ?: EventError("Error", null, "", null, null)

private fun JsonObject.toError(): EventError =
    EventError(
        name = text("name"),
        type = textOrNull("type"),
        message = text("message"),
        timestamp = numberOrNull("timestamp"),
        cause = objectOrNull("cause")?.toError(),
    )
