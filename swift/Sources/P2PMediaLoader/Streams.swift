@preconcurrency internal import P2PMediaLoaderKotlin

/// The type of a stream.
public enum StreamType: Sendable {
    /// The main stream: the video, or the video with its audio.
    case main
    /// A stream beside the main one, such as audio with a playlist of its own.
    case secondary

    init(_ type: P2PMediaLoaderKotlin.StreamType) {
        self = type == .main ? .main : .secondary
    }
}

/// Where a segment came from.
public enum DownloadSource: Sendable {
    /// The origin or its CDN.
    case http
    /// Another viewer.
    case p2p

    init(_ source: P2PMediaLoaderKotlin.DownloadSource) {
        self = source == .p2p ? .p2p : .http
    }
}

/// A part of a file, in bytes.
public struct ByteRange: Sendable, Hashable {
    /// The first byte, from 0.
    public let start: Int
    /// The last byte, which is a part of the range.
    public let end: Int

    init(_ details: P2PMediaLoaderKotlin.ByteRange) {
        start = Int(details.start)
        end = Int(details.end)
    }
}

/// A segment of a stream.
public struct Segment: Sendable, Hashable {
    /// The ID of the segment on this device: its URL, and its byte range if it has one.
    public let runtimeId: String
    /// The ID of the segment in its stream, the same for each peer: the media sequence number.
    public let externalId: Int
    /// The URL of the segment.
    public let url: String
    /// The bytes of the segment in the file; `nil` when the segment is the whole file.
    public let byteRange: ByteRange?
    /// The start of the segment, in seconds, on a timeline that the manifest defines. Compare it
    /// only with other segments of the same stream, not with the position of the player.
    public let startTime: Double
    /// The end of the segment, in seconds, on the timeline of ``startTime``.
    public let endTime: Double

    init(_ details: P2PMediaLoaderKotlin.Segment) {
        runtimeId = details.runtimeId
        externalId = Int(details.externalId)
        url = details.url
        byteRange = details.byteRange.map(ByteRange.init)
        startTime = details.startTime
        endTime = details.endTime
    }
}

/// What the manifest says about a stream. A field is `nil` when the manifest does not say it.
public struct StreamProperties: Sendable, Hashable {
    /// The bandwidth that the stream needs, in bits per second. An audio rendition can have 0.
    public let bitrate: Double?
    /// The codecs, as the manifest writes them, such as `avc1.64001f,mp4a.40.2`.
    public let codecs: String?
    /// The width of the video, in pixels.
    public let width: Int?
    /// The height of the video, in pixels.
    public let height: Int?
    /// The language of the audio, such as `en`.
    public let language: String?
    /// The audio channels, as the manifest writes them, such as `2`.
    public let channels: String?
    /// The name of the rendition.
    public let name: String?
    /// The frame rate, as the manifest writes it, such as `29.970` or `30000/1001`.
    public let frameRate: String?
    /// The video range, such as `SDR` or `PQ`.
    public let videoRange: String?

    init(_ details: P2PMediaLoaderKotlin.StreamProperties) {
        bitrate = details.bitrate?.doubleValue
        codecs = details.codecs
        width = details.width?.intValue
        height = details.height?.intValue
        language = details.language
        channels = details.channels
        name = details.name
        frameRate = details.frameRate
        videoRange = details.videoRange
    }
}

/// A stream that the core knows: a video quality, or an audio rendition of its own.
public struct P2PStream: Sendable, Hashable {
    /// The ID of the stream on this device: the URL of its playlist.
    public let runtimeId: String
    /// The type of the stream.
    public let type: StreamType
    /// What the manifest says about the stream.
    public let properties: StreamProperties
    /// The name of the content: see ``StreamConfig/swarmId``.
    public let swarmId: String
    /// The name of the stream in its content, such as `main0`: see
    /// ``StreamConfig/streamIdBuilder``.
    public let streamId: String
    /// The name of the stream's swarm: the version of the peer protocol, ``swarmId`` and
    /// ``streamId``. Peers with the same name share segments. Compare it on two devices that do not
    /// find each other.
    public let streamSwarmId: String
    /// The hash of ``streamSwarmId``, by which the trackers know the swarm.
    public let infoHash: String

    init(_ details: P2PMediaLoaderKotlin.Stream) {
        runtimeId = details.runtimeId
        type = StreamType(details.type)
        properties = StreamProperties(details.properties)
        swarmId = details.swarmId
        streamId = details.streamId
        streamSwarmId = details.streamSwarmId
        infoHash = details.infoHash
    }
}
