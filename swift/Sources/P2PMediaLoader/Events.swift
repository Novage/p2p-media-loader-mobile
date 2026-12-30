@preconcurrency internal import P2PMediaLoaderKotlin

/// An event of the library, for ``ProxyP2PEngine/on(_:_:)``. Its type gives the type of the
/// details:
/// ```swift
/// engine.on(.chunkDownloaded) { [weak self] chunk in
///     if chunk.downloadSource == .p2p { self?.p2pBytes += chunk.bytesLength }
/// }
/// ```
public struct CoreEvent<Details: Sendable>: Sendable {
    /// Makes Kotlin's listener of the event, which calls the function on a thread of the library.
    let listener: @Sendable (@escaping @Sendable (Details) -> Void) -> AnyEventListener

    init<Kotlin: AnyObject>(
        _ event: P2PMediaLoaderKotlin.CoreEvent<Kotlin>,
        _ details: @escaping @Sendable (Kotlin) -> Details
    ) {
        listener = { onEvent in
            P2PMediaLoaderKotlin.EventListener(event: event) { onEvent(details($0)) }
        }
    }
}

extension CoreEvent where Details == StreamAddedDetails {
    /// The core read a new stream, such as a video quality, from a manifest. Once for each stream.
    public static var streamAdded: Self {
        Self(CoreEventOnStreamAdded.shared, StreamAddedDetails.init)
    }
}

extension CoreEvent where Details == StreamRegistrationErrorDetails {
    /// The core could not take a stream, because ``StreamConfig/streamIdBuilder`` or
    /// ``StreamConfig/swarmIdFunction`` failed or gave an empty text. The stream plays without P2P.
    public static var streamRegistrationError: Self {
        Self(CoreEventOnStreamRegistrationError.shared, StreamRegistrationErrorDetails.init)
    }
}

extension CoreEvent where Details == SegmentRegistryMissDetails {
    /// The player requested a segment that the core does not know from the manifest. The segment
    /// loads without P2P. Many of these events mean that the stream gets less P2P than it can.
    public static var segmentRegistryMiss: Self {
        Self(CoreEventOnSegmentRegistryMiss.shared, SegmentRegistryMissDetails.init)
    }
}

extension CoreEvent where Details == SegmentStartDetails {
    /// The download of a segment started, from a peer or over HTTP.
    public static var segmentStart: Self {
        Self(CoreEventOnSegmentStart.shared, SegmentStartDetails.init)
    }
}

extension CoreEvent where Details == SegmentLoadDetails {
    /// The core has a whole segment, from a peer or over HTTP.
    public static var segmentLoaded: Self {
        Self(CoreEventOnSegmentLoaded.shared, SegmentLoadDetails.init)
    }
}

extension CoreEvent where Details == SegmentErrorDetails {
    /// A try to download a segment failed. The core can try again or use another source, so this is
    /// not an error of the playback.
    public static var segmentError: Self {
        Self(CoreEventOnSegmentError.shared, SegmentErrorDetails.init)
    }
}

extension CoreEvent where Details == SegmentAbortDetails {
    /// The core stopped the download of a segment before its end, such as after a seek. This is not
    /// an error.
    public static var segmentAbort: Self {
        Self(CoreEventOnSegmentAbort.shared, SegmentAbortDetails.init)
    }
}

extension CoreEvent where Details == PeerDetails {
    /// A connection to a peer opened.
    public static var peerConnect: Self {
        Self(CoreEventOnPeerConnect.shared, PeerDetails.init)
    }
}

extension CoreEvent where Details == PeerConnectErrorDetails {
    /// A connection to a peer did not open. This is usual on some networks.
    public static var peerConnectError: Self {
        Self(CoreEventOnPeerConnectError.shared, PeerConnectErrorDetails.init)
    }
}

extension CoreEvent where Details == PeerDetails {
    /// A connection to a peer closed, for any reason.
    public static var peerClose: Self {
        Self(CoreEventOnPeerClose.shared, PeerDetails.init)
    }
}

extension CoreEvent where Details == PeerErrorDetails {
    /// A connection to a peer failed while it was open. ``CoreEvent/peerClose`` comes after it.
    public static var peerError: Self {
        Self(CoreEventOnPeerError.shared, PeerErrorDetails.init)
    }
}

extension CoreEvent where Details == PeerWarningDetails {
    /// A download from a peer timed out. The core keeps the peer until there are
    /// ``DynamicStreamConfig/p2pErrorRetries`` in a row.
    public static var peerWarning: Self {
        Self(CoreEventOnPeerWarning.shared, PeerWarningDetails.init)
    }
}

extension CoreEvent where Details == ChunkDownloadedDetails {
    /// A part of a segment arrived, from a peer or over HTTP. Add up the bytes of these events for
    /// statistics of P2P. They come often: do little work for each one.
    public static var chunkDownloaded: Self {
        Self(CoreEventOnChunkDownloaded.shared, ChunkDownloadedDetails.init)
    }
}

extension CoreEvent where Details == ChunkUploadedDetails {
    /// A part of a segment went to a peer. These events come often.
    public static var chunkUploaded: Self {
        Self(CoreEventOnChunkUploaded.shared, ChunkUploadedDetails.init)
    }
}

extension CoreEvent where Details == TrackerErrorDetails {
    /// A request to a tracker failed, such as with no network. The core tries again later.
    public static var trackerError: Self {
        Self(CoreEventOnTrackerError.shared, TrackerErrorDetails.init)
    }
}

extension CoreEvent where Details == TrackerWarningDetails {
    /// A tracker answered with a warning, or an offer to a peer through it failed.
    public static var trackerWarning: Self {
        Self(CoreEventOnTrackerWarning.shared, TrackerWarningDetails.init)
    }
}

/// An error or a warning of an event.
public struct EventError: Sendable, Hashable {
    /// The group of the error: `RequestError`, `PeerError`, `PeerWarning`, `PeerConnectError`,
    /// `TrackerError`, `TrackerWarning`, or `Error` for one with no ``type``.
    public let name: String
    /// The kind of the error, for code, such as `http-error` or `peer-closed`; `nil` for none.
    public let type: String?
    /// The text for people. It can be empty.
    public let message: String
    /// When a `RequestError` occurred, in milliseconds of a clock of the core; `nil` for the
    /// others. Only the difference of two times has a meaning.
    public let timestamp: Double?
    /// The error that caused this one, or `nil`.
    public var cause: EventError? { causes.first }
    // None or one: a struct cannot contain itself.
    private let causes: [EventError]

    init(_ details: P2PMediaLoaderKotlin.EventError) {
        name = details.name
        type = details.type
        message = details.message
        timestamp = details.timestamp?.doubleValue
        causes = details.cause.map { [EventError($0)] } ?? []
    }
}

/// The details of ``CoreEvent/streamAdded``.
public struct StreamAddedDetails: Sendable, Hashable {
    /// The new stream.
    public let stream: P2PStream

    init(_ details: P2PMediaLoaderKotlin.StreamAddedDetails) {
        stream = P2PStream(details.stream)
    }
}

/// The details of ``CoreEvent/streamRegistrationError``.
public struct StreamRegistrationErrorDetails: Sendable, Hashable {
    /// The ID of the stream: see ``P2PStream/runtimeId``.
    public let runtimeId: String
    /// The type of the stream.
    public let streamType: StreamType
    /// What the manifest says about the stream.
    public let properties: StreamProperties
    /// What failed.
    public let error: EventError

    init(_ details: P2PMediaLoaderKotlin.StreamRegistrationErrorDetails) {
        runtimeId = details.runtimeId
        streamType = StreamType(details.streamType)
        properties = StreamProperties(details.properties)
        error = EventError(details.error)
    }
}

/// The details of ``CoreEvent/segmentRegistryMiss``.
public struct SegmentRegistryMissDetails: Sendable, Hashable {
    /// The URL that the player requested.
    public let url: String
    /// The bytes that the player requested; `nil` for the whole file.
    public let byteRange: ByteRange?

    init(_ details: P2PMediaLoaderKotlin.SegmentRegistryMissDetails) {
        url = details.url
        byteRange = details.byteRange.map(ByteRange.init)
    }
}

/// The details of ``CoreEvent/segmentStart``.
public struct SegmentStartDetails: Sendable, Hashable {
    /// The segment.
    public let segment: Segment
    /// Where the segment comes from.
    public let downloadSource: DownloadSource
    /// The ID of the peer that sends it; `nil` for HTTP.
    public let peerId: String?
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType

    init(_ details: P2PMediaLoaderKotlin.SegmentStartDetails) {
        segment = Segment(details.segment)
        downloadSource = DownloadSource(details.downloadSource)
        peerId = details.peerId
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
    }
}

/// The details of ``CoreEvent/segmentLoaded``.
public struct SegmentLoadDetails: Sendable, Hashable {
    /// The segment.
    public let segment: Segment
    /// Where the segment came from.
    public let downloadSource: DownloadSource
    /// The ID of the peer that sent it; `nil` for HTTP.
    public let peerId: String?
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType
    /// The size of the segment, in bytes.
    public let bytesLength: Int

    init(_ details: P2PMediaLoaderKotlin.SegmentLoadDetails) {
        segment = Segment(details.segment)
        downloadSource = DownloadSource(details.downloadSource)
        peerId = details.peerId
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
        bytesLength = Int(details.bytesLength)
    }
}

/// The details of ``CoreEvent/segmentError``.
public struct SegmentErrorDetails: Sendable, Hashable {
    /// The segment.
    public let segment: Segment
    /// The source that failed.
    public let downloadSource: DownloadSource
    /// The ID of the peer; `nil` for HTTP. An HTTP download has one too when it went on from the
    /// bytes of a peer, and these were wrong.
    public let peerId: String?
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType
    /// What failed.
    public let error: EventError

    init(_ details: P2PMediaLoaderKotlin.SegmentErrorDetails) {
        segment = Segment(details.segment)
        downloadSource = DownloadSource(details.downloadSource)
        peerId = details.peerId
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
        error = EventError(details.error)
    }
}

/// The details of ``CoreEvent/segmentAbort``.
public struct SegmentAbortDetails: Sendable, Hashable {
    /// The segment.
    public let segment: Segment
    /// Where the segment came from; `nil` when no source was chosen yet.
    public let downloadSource: DownloadSource?
    /// The ID of the peer that sent it; `nil` for HTTP or for no source.
    public let peerId: String?
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType

    init(_ details: P2PMediaLoaderKotlin.SegmentAbortDetails) {
        segment = Segment(details.segment)
        downloadSource = details.downloadSource.map(DownloadSource.init)
        peerId = details.peerId
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
    }
}

/// The details of ``CoreEvent/peerConnect`` and ``CoreEvent/peerClose``.
public struct PeerDetails: Sendable, Hashable {
    /// The ID of the peer.
    public let peerId: String
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType
    /// The tracker through which the peer was found.
    public let trackerUrl: String

    init(_ details: P2PMediaLoaderKotlin.PeerDetails) {
        peerId = details.peerId
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
        trackerUrl = details.trackerUrl
    }
}

/// The details of ``CoreEvent/peerConnectError``.
public struct PeerConnectErrorDetails: Sendable, Hashable {
    /// The ID of the peer.
    public let peerId: String
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType
    /// The tracker through which the peer was found.
    public let trackerUrl: String
    /// Why the connection did not open.
    public let error: EventError

    init(_ details: P2PMediaLoaderKotlin.PeerConnectErrorDetails) {
        peerId = details.peerId
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
        trackerUrl = details.trackerUrl
        error = EventError(details.error)
    }
}

/// The details of ``CoreEvent/peerError``.
public struct PeerErrorDetails: Sendable, Hashable {
    /// The ID of the peer.
    public let peerId: String
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType
    /// The tracker through which the peer was found.
    public let trackerUrl: String
    /// What failed.
    public let error: EventError

    init(_ details: P2PMediaLoaderKotlin.PeerErrorDetails) {
        peerId = details.peerId
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
        trackerUrl = details.trackerUrl
        error = EventError(details.error)
    }
}

/// The details of ``CoreEvent/peerWarning``.
public struct PeerWarningDetails: Sendable, Hashable {
    /// The ID of the peer.
    public let peerId: String
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType
    /// The tracker through which the peer was found.
    public let trackerUrl: String
    /// The warning.
    public let warning: EventError

    init(_ details: P2PMediaLoaderKotlin.PeerWarningDetails) {
        peerId = details.peerId
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
        trackerUrl = details.trackerUrl
        warning = EventError(details.warning)
    }
}

/// The details of ``CoreEvent/chunkDownloaded``.
public struct ChunkDownloadedDetails: Sendable, Hashable {
    /// The size of this part, in bytes.
    public let bytesLength: Int
    /// Where this part came from.
    public let downloadSource: DownloadSource
    /// The ID of the peer that sent it; `nil` for HTTP.
    public let peerId: String?
    /// The type of the stream.
    public let streamType: StreamType
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String

    init(_ details: P2PMediaLoaderKotlin.ChunkDownloadedDetails) {
        bytesLength = Int(details.bytesLength)
        downloadSource = DownloadSource(details.downloadSource)
        peerId = details.peerId
        streamType = StreamType(details.streamType)
        infoHash = details.infoHash
    }
}

/// The details of ``CoreEvent/chunkUploaded``.
public struct ChunkUploadedDetails: Sendable, Hashable {
    /// The size of this part, in bytes.
    public let bytesLength: Int
    /// The ID of the peer that got it.
    public let peerId: String
    /// The type of the stream.
    public let streamType: StreamType
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String

    init(_ details: P2PMediaLoaderKotlin.ChunkUploadedDetails) {
        bytesLength = Int(details.bytesLength)
        peerId = details.peerId
        streamType = StreamType(details.streamType)
        infoHash = details.infoHash
    }
}

/// The details of ``CoreEvent/trackerError``.
public struct TrackerErrorDetails: Sendable, Hashable {
    /// The URL of the tracker.
    public let trackerUrl: String
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType
    /// What failed.
    public let error: EventError

    init(_ details: P2PMediaLoaderKotlin.TrackerErrorDetails) {
        trackerUrl = details.trackerUrl
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
        error = EventError(details.error)
    }
}

/// The details of ``CoreEvent/trackerWarning``.
public struct TrackerWarningDetails: Sendable, Hashable {
    /// The URL of the tracker.
    public let trackerUrl: String
    /// The info hash of the swarm, by which the trackers know it.
    public let infoHash: String
    /// The type of the stream.
    public let streamType: StreamType
    /// The warning.
    public let warning: EventError

    init(_ details: P2PMediaLoaderKotlin.TrackerWarningDetails) {
        trackerUrl = details.trackerUrl
        infoHash = details.infoHash
        streamType = StreamType(details.streamType)
        warning = EventError(details.warning)
    }
}
