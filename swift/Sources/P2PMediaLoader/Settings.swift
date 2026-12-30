/// The settings of a stream that can change during the playback, with
/// ``ProxyP2PEngine/applyDynamicConfig(_:)``.
///
/// `nil` means "not set": the core uses its default, or in a change, it keeps the value that it
/// has. Numbers must be finite.
public struct DynamicStreamConfig: Sendable {
    /// Makes settings with nothing set.
    public init() {}

    /// Stops the upload to peers. The device still downloads from peers. Default: false.
    ///
    /// For example, set it to true while the device uses a mobile network.
    public var isP2PUploadDisabled: Bool?

    /// Stops P2P, the download and the upload. The segments then load over HTTP only. Default:
    /// false.
    public var isP2PDisabled: Bool?

    /// The buffer, in seconds, below which a segment that the player requests is urgent. The core
    /// loads an urgent segment over HTTP at once. With more buffer, it tries the peers first. With
    /// no peer, it always uses HTTP at once.
    ///
    /// Default: 15 seconds for VOD. For a live stream, half of what the player buffers, at least
    /// one segment and at most 15 seconds. In a live stream, a value of the app also counts only up
    /// to half of the player's buffer. A higher playback rate raises the threshold: at rate 2, it
    /// is twice as high.
    ///
    /// After a change during the playback, the default of a live stream cannot come back.
    public var urgentBufferThreshold: Double?

    /// How far ahead of the last segment that the player requested the core loads segments over
    /// HTTP for the swarm, in seconds. Default: 30.
    ///
    /// For each segment, the peers choose one device that loads it over HTTP, and the others get it
    /// from that device. So this has an effect only while the device has a peer. A larger window
    /// does not give more P2P. It costs more traffic of the origin when viewers leave before the
    /// end.
    public var httpDownloadTimeWindow: Double?

    /// How long the first segments of a stream wait for a peer before they load over HTTP, in
    /// milliseconds. Default: 0, no wait.
    ///
    /// A wait gives more P2P at the start, but the video can start later.
    public var httpDownloadInitialTimeoutMs: Int?

    /// How far ahead of the last segment that the player requested the core loads segments from
    /// peers, in seconds. Default: 6000.
    ///
    /// With VOD, the device can load minutes that the viewer never plays, up to
    /// ``CoreConfig/segmentMemoryStorageLimit``. Set a smaller window to use less data and memory.
    /// Keep it larger than ``DynamicStreamConfig/httpDownloadTimeWindow``.
    public var p2pDownloadTimeWindow: Double?

    /// How many segments load over HTTP at the same time. Default: 2. An urgent segment (see
    /// ``DynamicStreamConfig/urgentBufferThreshold``) does not wait for a free place.
    public var simultaneousHttpDownloads: Int?

    /// How many segments load from peers at the same time, at most. Default: 3.
    public var simultaneousP2PDownloads: Int?

    /// The largest message that the core sends to a peer, in bytes. Default: 65535. A change
    /// applies to the peers that connect after it.
    public var webRtcMaxMessageSize: Int?

    /// How long a download from a peer can stand still, in milliseconds. Then it fails, and the
    /// segment loads from another peer or over HTTP. Default: 2000. A change applies to the peers
    /// that connect after it.
    public var p2pNotReceivingBytesTimeoutMs: Int?

    /// How long the core stays in the swarm of a stream that the player no longer uses, such as the
    /// previous video quality, in milliseconds. Default: 30000.
    public var p2pInactiveLoaderDestroyTimeoutMs: Int?

    /// How long an HTTP download can stand still after the headers of the response, in
    /// milliseconds. Then it fails. Default: 3000. A value above 30000 counts as 30000.
    public var httpNotReceivingBytesTimeoutMs: Int?

    /// How long an HTTP request waits for the headers of the response, in milliseconds. Then it
    /// fails. Default: 10000. A value above 30000 counts as 30000.
    public var httpFirstByteTimeoutMs: Int?

    /// How many times the core tries to load a segment over HTTP when it loads the segment ahead of
    /// the player, the first try included. Default: 3.
    ///
    /// A segment that the player requests gets one HTTP try, and the player tries again by its own
    /// rules. 0 stops HTTP in the core: then a segment comes only from peers. With no peer, the
    /// player waits for it.
    public var httpErrorRetries: Int?

    /// How many downloads in a row can time out with one peer (see
    /// ``DynamicStreamConfig/p2pNotReceivingBytesTimeoutMs``). Then the core closes that peer.
    /// Default: 3. A change applies to the peers that connect after it.
    public var p2pErrorRetries: Int?

    /// The STUN and TURN servers, which help peers to connect through routers. Default: the public
    /// STUN servers `stun:stun.l.google.com:19302` and `stun:global.stun.twilio.com:3478`.
    ///
    /// The library uses one of the STUN servers of the list for each connection. Servers over TCP
    /// or TLS (`stuns:`, `turns:`, `transport=tcp`) do not work, and it leaves them out.
    public var rtcConfig: RtcConfig?

    /// How many peers a stream has, at most. At this number, the core asks for no new peers.
    /// Default: 50.
    ///
    /// Peers that connect themselves can raise the number for a short time: see
    /// ``DynamicStreamConfig/p2pChurnMaxPeersMultiplier``.
    public var p2pMaxPeers: Int?

    /// How far the peers that connect to this device can raise the number of peers above
    /// ``DynamicStreamConfig/p2pMaxPeers``, as a factor. Default: 1.5.
    ///
    /// At each ``DynamicStreamConfig/p2pChurnCleanupIntervalMs``, the core closes the slowest peers
    /// above ``DynamicStreamConfig/p2pMaxPeers`` that transfer nothing at that time. So new viewers
    /// find a place, and the swarm mixes.
    public var p2pChurnMaxPeersMultiplier: Double?

    /// How often the core closes the slowest peers above ``DynamicStreamConfig/p2pMaxPeers``, in
    /// milliseconds. A value below 1000 counts as 1000. The default is 30000.
    public var p2pChurnCleanupIntervalMs: Int?

    /// How long a new peer is safe from ``DynamicStreamConfig/p2pChurnCleanupIntervalMs``, in
    /// milliseconds. Default: 15000.
    public var p2pChurnGracePeriodMs: Int?

    /// How many offers of a connection the core sends to a tracker with each announce. More offers
    /// can find peers faster. Default: 5.
    public var webRtcOffersCount: Int?

    /// How long an offer waits for the answer of a peer, in milliseconds. Default: 50000.
    public var webRtcOfferTimeoutMs: Int?

    /// How long the core collects the network addresses of this device before it sends an offer, in
    /// milliseconds. Default: 5000.
    public var webRtcIceGatheringTimeoutMs: Int?

    /// How long a connection to a peer can take to open after the answer, in milliseconds. Default:
    /// 15000.
    public var webRtcConnectionTimeoutMs: Int?

    /// Changes the HTTP requests of the library, such as for a token or a signed URL. Default:
    /// none, the core requests the URL of the segment with no headers of its own.
    ///
    /// A later change can replace the function, but cannot remove it.
    public var httpRequestSetup: HttpRequestSetup?

    /// Checks each segment that came from a peer, such as with a hash. Default: none.
    ///
    /// A later change can replace the function, but cannot remove it. It applies to the peers that
    /// connect after it.
    public var validateP2PSegment: P2PSegmentValidator?
}

/// The settings of a stream: the ones of ``DynamicStreamConfig``, and the ones that cannot change
/// during the playback.
@dynamicMemberLookup
public struct StreamConfig: Sendable {
    var dynamic = DynamicStreamConfig()

    /// Makes settings with nothing set.
    public init() {}

    /// Gives the settings of ``DynamicStreamConfig``.
    public subscript<Value>(
        dynamicMember setting: WritableKeyPath<DynamicStreamConfig, Value>
    ) -> Value {
        get { dynamic[keyPath: setting] }
        set { dynamic[keyPath: setting] = newValue }
    }

    /// The WebTorrent trackers, through which peers find each other: URLs that start with `wss://`
    /// or `ws://`. The core uses all of them.
    ///
    /// Default: the public trackers `wss://tracker.novage.com.ua`, `wss://tracker.webtorrent.dev`
    /// and `wss://tracker.openwebtorrent.com`. Use a tracker of your own in production.
    public var announceTrackers: [String]?

    /// The name of the content. Viewers with the same name share segments with each other. Default:
    /// the URL of the manifest that the player requested, without its query.
    ///
    /// Set it when viewers of one content have different URLs, such as another host or a token in
    /// the path. Use an ID that is the same for each viewer and belongs to this content only, such
    /// as the ID in your database. Two contents with one name mix their segments.
    ///
    /// **When only the query says which content it is,** such as `live.m3u8?id=5`, the default is
    /// the same for all of them. Set a name, or read this value of the query from
    /// ``SwarmIdContext/requestedUrl`` in ``StreamConfig/swarmIdFunction``.
    ///
    /// One text names every stream that the engine plays. For more than one content, use
    /// ``StreamConfig/swarmIdFunction`` in its place.
    public var swarmId: String?

    /// Gives each content its own name, where one engine plays more than one. Set this or
    /// ``StreamConfig/swarmId``, not both: the initializer of the engine then throws.
    public var swarmIdFunction: SwarmIdFunction?

    /// Names the streams of a manifest, such as its video qualities. Default: none, the core names
    /// them by their place in the manifest.
    ///
    /// Set it only when the manifest lists its streams in another order for each viewer.
    public var streamIdBuilder: StreamIdBuilder?

    /// Keeps some segments off P2P, such as ads for one viewer. Default: none, P2P for all.
    public var segmentFilter: SegmentFilter?
}

/// The settings of the library. A setting that is `nil` has the core's default, so an app sets only
/// what it wants to change:
/// ```swift
/// var config = CoreConfig()
/// config.announceTrackers = ["wss://tracker.example.com"]
/// config.swarmId = "movie-42"
/// // For the audio only, where it has streams of its own.
/// var audio = StreamConfig()
/// audio.p2pMaxPeers = 20
/// config.secondaryStream = audio
/// ```
///
/// It has all settings of ``StreamConfig`` and ``DynamicStreamConfig``, for both types of streams.
/// ``mainStream`` and ``secondaryStream`` have the ones for one type, which win over the ones here.
@dynamicMemberLookup
public struct CoreConfig: Sendable {
    var stream = StreamConfig()

    /// Makes settings with nothing set.
    public init() {}

    /// Gives the settings of ``StreamConfig``.
    public subscript<Value>(dynamicMember setting: WritableKeyPath<StreamConfig, Value>) -> Value {
        get { stream[keyPath: setting] }
        set { stream[keyPath: setting] = newValue }
    }

    /// The memory for the segments that the core keeps for the player and for peers, in MiB.
    /// Default, also for 0: a tenth of the device's memory, 1024 at most.
    ///
    /// With VOD and a peer, the core uses almost all of it. ``ProxyP2PEngine/getConfig()`` gives
    /// the value in use.
    public var segmentMemoryStorageLimit: Double?

    /// The start of the ID that this device has for trackers and peers, such as `-AB0100-`.
    /// Default: `-PM` and the version of the core.
    public var trackerClientVersionPrefix: String?

    /// The settings for the main stream only: the video, or the video with its audio.
    public var mainStream: StreamConfig?

    /// The settings for the secondary streams only, such as audio with a playlist of its own.
    public var secondaryStream: StreamConfig?
}

/// A change of the settings during the playback. Only the settings that are not `nil` change:
/// ```swift
/// var changes = DynamicCoreConfig()
/// changes.isP2PUploadDisabled = true
/// try engine.applyDynamicConfig(changes)
/// ```
///
/// It has all settings of ``DynamicStreamConfig``, for both types of streams. To go back to a
/// default, set the value of the default.
@dynamicMemberLookup
public struct DynamicCoreConfig: Sendable {
    var stream = DynamicStreamConfig()

    /// Makes a change of nothing.
    public init() {}

    /// Gives the settings of ``DynamicStreamConfig``.
    public subscript<Value>(
        dynamicMember setting: WritableKeyPath<DynamicStreamConfig, Value>
    ) -> Value {
        get { stream[keyPath: setting] }
        set { stream[keyPath: setting] = newValue }
    }

    /// The memory for segments, in MiB. `nil` or 0 changes nothing. A new value applies from the
    /// next content, not to the one that plays.
    public var segmentMemoryStorageLimit: Double?

    /// The changes for the main stream only.
    public var mainStream: DynamicStreamConfig?

    /// The changes for the secondary streams only.
    public var secondaryStream: DynamicStreamConfig?
}

/// The servers that help peers to connect, for ``DynamicStreamConfig/rtcConfig``.
public struct RtcConfig: Sendable, Hashable {
    /// The servers. An empty list uses none: then mostly peers of the same network connect.
    public var iceServers: [IceServer]

    /// Makes a list of servers.
    public init(iceServers: [IceServer]) {
        self.iceServers = iceServers
    }
}

/// A STUN or a TURN server.
public struct IceServer: Sendable, Hashable {
    /// The addresses of the server, such as `stun:stun.example.com:3478`.
    public var urls: [String]
    /// The user name, for a TURN server.
    public var username: String?
    /// The password, for a TURN server.
    public var credential: String?

    /// Makes a server. Only a TURN server has a user name and a password.
    public init(urls: [String], username: String? = nil, credential: String? = nil) {
        self.urls = urls
        self.username = username
        self.credential = credential
    }
}
