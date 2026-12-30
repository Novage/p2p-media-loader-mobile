import Foundation
@preconcurrency internal import P2PMediaLoaderKotlin

/// Gives each content its own name, for ``StreamConfig/swarmIdFunction``. Use it when one engine
/// plays more than one content, such as a playlist:
/// ```swift
/// config.swarmIdFunction = { content in
///     // https://example.com/videos/1.m3u8 -> videos/1.m3u8
///     content.manifestUrl.split(separator: "/").dropFirst(2).joined(separator: "/")
/// }
/// ```
///
/// The name must be the same text for each viewer of the content, also on Android and on your web
/// page, and another one for each other content. The library calls the function once for each content
/// that the player starts. If it gives an empty text, the content plays without P2P, and
/// ``CoreEvent/streamRegistrationError`` says why.
///
/// **The function must be fast, and must not wait for the library.** It runs on the thread of the
/// core, which stops until the function returns. If the function waits for a call such as
/// ``ProxyP2PEngine/getConfig()``, P2P stops for good.
public typealias SwarmIdFunction = @Sendable (SwarmIdContext) -> String

/// Names the streams of a manifest, for ``StreamConfig/streamIdBuilder``. With `nil`, the stream
/// has its default name (``StreamIdBuilderContext/defaultStreamId``).
///
/// The name must be the same for each viewer, and each stream of the content needs another one:
/// peers with the same name exchange their segments, and the library does not see a mistake. Do not
/// use a value that can change with each request, such as the bitrate or a signed URL.
///
/// The library calls the function once for each stream. If it gives an empty text, the stream plays
/// without P2P, and ``CoreEvent/streamRegistrationError`` says why. The function must be fast and
/// must not wait for the library: see ``SwarmIdFunction``.
public typealias StreamIdBuilder = @Sendable (StreamIdBuilderContext) -> String?

/// Keeps some segments off P2P, for ``StreamConfig/segmentFilter``, such as ads that a server puts
/// into the playlist for one viewer:
/// ```swift
/// config.segmentFilter = { segment in !segment.url.contains("/ads/") }
/// ```
///
/// With `true`, the segment can use P2P. With `false`, the player loads the segment without P2P,
/// and no peer gets it. All viewers must decide in the same way.
///
/// The library calls the function for each segment, and in a live stream again at each update of
/// the playlist. It must be fast and must not wait for the library: see ``SwarmIdFunction``.
public typealias SegmentFilter = @Sendable (SegmentFilterContext) -> Bool

/// Changes the HTTP requests that the library makes, for ``DynamicStreamConfig/httpRequestSetup``,
/// such as for a token:
/// ```swift
/// config.httpRequestSetup = { request in
///     let url = request.segmentURL
///     guard url.absoluteString.hasPrefix("https://cdn.example.com/") else { return nil }
///     let token = try await tokens.current()
///     return HttpRequest(url: url, headers: ["Authorization": "Bearer \(token)"])
/// }
/// ```
///
/// With `nil`, the library makes its own request. When the function throws, the request fails as
/// with an HTTP error. The text of your error comes in the events, such as
/// ``CoreEvent/segmentError``, and in the log of the device: do not put a secret in it.
///
/// **Look at the host before you give a token,** as the example does. A playlist or a redirect can
/// lead to another host, and the token would go there.
///
/// The library calls the function before each request: for segments, and also for playlists, keys
/// and all other requests of the player. Set it on ``CoreConfig`` itself for this: a function in
/// ``CoreConfig/mainStream`` or ``CoreConfig/secondaryStream`` gets the segments only.
///
/// It can run more than once at the same time. It can wait, such as for a new token, but not long:
/// the request of a segment fails after ``DynamicStreamConfig/httpFirstByteTimeoutMs``, also when
/// the function still runs, and the library then calls the function again. After 30 seconds, the
/// library cancels the function's task, and the request fails.
///
/// Give the library one function, which reads the values that change. Each new one, of
/// ``ProxyP2PEngine/applyDynamicConfig(_:)``, stays in memory until the engine closes.
public typealias HttpRequestSetup =
    @Sendable (HttpRequestSetupContext) async throws -> HttpRequest?

/// Checks the segments that come from peers, for ``DynamicStreamConfig/validateP2PSegment``, such
/// as with a hash that the app gets from its own server.
///
/// With `true`, the bytes are correct. With `false`, or when the function throws, the library drops
/// the segment, closes the connection to the peer that sent it, and loads the segment again.
///
/// The player waits for the segment while the function runs. It can run more than once at the same
/// time. After 30 seconds, the library cancels its task, and the segment counts as wrong.
public typealias P2PSegmentValidator = @Sendable (P2PSegmentContext) async throws -> Bool

/// What a ``SwarmIdFunction`` knows about the content.
public struct SwarmIdContext: Sendable, Hashable {
    /// The URL of the manifest without its query: the default name of the content.
    public let manifestUrl: String
    /// The URL of the manifest with its query, as the player requested it. The query can have
    /// values that differ for each viewer, such as a token: do not use these.
    public let requestedUrl: String

    init(_ details: P2PMediaLoaderKotlin.SwarmIdContext) {
        manifestUrl = details.manifestUrl
        requestedUrl = details.requestedUrl
    }
}

/// What a ``StreamIdBuilder`` knows about the stream.
public struct StreamIdBuilderContext: Sendable, Hashable {
    /// The name of the content. The library adds it to the name of the stream: do not repeat it.
    public let swarmId: String
    /// The ID of the stream on this device: the URL of its playlist, which can differ for each
    /// viewer.
    public let runtimeId: String
    /// The type of the stream.
    public let streamType: StreamType
    /// What the manifest says about the stream.
    public let properties: StreamProperties
    /// The default name of the stream, such as `main0`.
    public let defaultStreamId: String
    /// The place of the stream among the streams of its type in the master playlist, from 0. `nil`
    /// for a playlist with no master.
    public let index: Int?
    /// The manifest that lists the stream. `nil` for a playlist with no master.
    public let manifest: ManifestInfo?

    init(_ details: P2PMediaLoaderKotlin.StreamIdBuilderContext) {
        swarmId = details.swarmId
        runtimeId = details.runtimeId
        streamType = StreamType(details.streamType)
        properties = StreamProperties(details.properties)
        defaultStreamId = details.defaultStreamId
        index = details.index?.intValue
        manifest = details.manifest.map(ManifestInfo.init)
    }
}

/// The manifest that lists a stream, for a ``StreamIdBuilder``.
public struct ManifestInfo: Sendable, Hashable {
    /// The URL of the manifest. It can differ for each viewer.
    public let url: String
    /// The text of the master playlist.
    public let text: String
    /// All streams of the manifest, in its order.
    public let streams: [ManifestStreamInfo]

    init(_ details: P2PMediaLoaderKotlin.ManifestInfo) {
        url = details.url
        text = details.text
        streams = details.streams.map(ManifestStreamInfo.init)
    }
}

/// A stream of a ``ManifestInfo``.
public struct ManifestStreamInfo: Sendable, Hashable {
    /// The ID of the stream on this device: see ``StreamIdBuilderContext/runtimeId``.
    public let runtimeId: String
    /// The type of the stream.
    public let streamType: StreamType
    /// The default name of the stream, such as `main0`.
    public let defaultStreamId: String
    /// The place among the streams of its type, from 0.
    public let index: Int?
    /// What the manifest says about the stream.
    public let properties: StreamProperties

    init(_ details: P2PMediaLoaderKotlin.ManifestStreamInfo) {
        runtimeId = details.runtimeId
        streamType = StreamType(details.streamType)
        defaultStreamId = details.defaultStreamId
        index = details.index?.intValue
        properties = StreamProperties(details.properties)
    }
}

/// What a ``SegmentFilter`` knows about the segment.
public struct SegmentFilterContext: Sendable, Hashable {
    /// The type of the segment's stream.
    public let streamType: StreamType
    /// The ID of the stream: the URL of its playlist.
    public let runtimeId: String
    /// The URL of the segment, as the player requests it.
    public let url: String
    /// The bytes of the segment in the file; `nil` when the segment is the whole file.
    public let byteRange: ByteRange?
    /// The start of the segment, in seconds, on the timeline of the manifest. In a stream with no
    /// `EXT-X-PROGRAM-DATE-TIME`, it differs for each viewer: do not decide by it there.
    public let startTime: Double
    /// The end of the segment, in seconds, on the timeline of ``startTime``.
    public let endTime: Double
    /// The tags of ad breaks before the segment; `nil` when there are none.
    public let hls: HlsSegmentMarkers?

    init(_ details: P2PMediaLoaderKotlin.SegmentFilterContext) {
        streamType = StreamType(details.streamType)
        runtimeId = details.runtimeId
        url = details.url
        byteRange = details.byteRange.map(ByteRange.init)
        startTime = details.startTime
        endTime = details.endTime
        hls = details.hls.map(HlsSegmentMarkers.init)
    }
}

/// The tags before a segment that can mark an ad break. The text of a tag is what comes after
/// its colon: empty when there is nothing, and `nil` when the tag is not there.
public struct HlsSegmentMarkers: Sendable, Hashable {
    /// Whether `EXT-X-DISCONTINUITY` is there.
    public let discontinuity: Bool
    /// `EXT-X-CUE-OUT`: an ad break starts with this segment.
    public let cueOut: String?
    /// `EXT-X-CUE-OUT-CONT`: the segment is in an ad break.
    public let cueOutCont: String?
    /// `EXT-X-CUE-IN`: the ad break ended before this segment.
    public let cueIn: String?

    init(_ details: P2PMediaLoaderKotlin.HlsSegmentMarkers) {
        discontinuity = details.discontinuity
        cueOut = details.cueOut
        cueOutCont = details.cueOutCont
        cueIn = details.cueIn
    }
}

/// What an ``HttpRequestSetup`` knows about the request.
public struct HttpRequestSetupContext: Sendable, Hashable {
    /// The URL of the segment. It can also be the URL of a playlist, a key or another file: see
    /// ``HttpRequestSetup``. A host with letters that are not ASCII has its `xn--` name from
    /// iOS 17, tvOS 17 and macOS 14 on.
    public let segmentURL: URL
    /// The bytes of the segment in the file; `nil` when the segment is the whole file.
    public let segmentByteRange: ByteRange?
    /// The bytes that this request asks for; `nil` for the whole file. It can be a part of the
    /// segment, when the library has the first bytes already.
    public let requestByteRange: RequestByteRange?

    init(_ details: P2PMediaLoaderKotlin.HttpRequestSetupContext, url: URL) {
        segmentURL = url
        segmentByteRange = details.segmentByteRange.map(ByteRange.init)
        requestByteRange = details.requestByteRange.map(RequestByteRange.init)
    }
}

/// A part of a file that a request asks for.
public struct RequestByteRange: Sendable, Hashable {
    /// The first byte, from 0.
    public let start: Int
    /// The last byte, which is a part of the range. `nil` means to the end of the file.
    public let end: Int?

    init(_ details: P2PMediaLoaderKotlin.RequestByteRange) {
        start = Int(details.start)
        end = details.end?.intValue
    }
}

/// A request that an ``HttpRequestSetup`` gives.
public struct HttpRequest: Sendable, Hashable {
    /// The URL to load the segment from, such as a signed one.
    public var url: URL
    /// The headers of the request. The library adds the `Range` header itself, unless there is one
    /// here.
    ///
    /// On a redirect to another host, the library does not send `Authorization` and `Cookie`, but
    /// it sends the other headers. The library can call the function again for the new host.
    public var headers: [String: String]

    /// Makes a request.
    public init(url: URL, headers: [String: String] = [:]) {
        self.url = url
        self.headers = headers
    }
}

/// A segment from a peer, for a ``P2PSegmentValidator``.
public struct P2PSegmentContext: Sendable, Hashable {
    /// The URL of the segment.
    public let url: String
    /// The bytes of the segment in the file; `nil` when the segment is the whole file.
    public let byteRange: ByteRange?
    /// The bytes of the whole segment.
    public let data: Data

    init(_ details: P2PMediaLoaderKotlin.P2PSegmentContext) {
        url = details.url
        byteRange = details.byteRange.map(ByteRange.init)
        data = details.data
    }
}
