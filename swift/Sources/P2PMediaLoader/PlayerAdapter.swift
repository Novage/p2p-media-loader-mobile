@preconcurrency internal import P2PMediaLoaderKotlin

/// Connects the engine to the player of the app, for ``ProxyP2PEngine/openStream(_:adapter:)``.
/// AVPlayer needs none: see ``ProxyP2PEngine/openStream(_:player:)``. For another player, write
/// one:
/// ```swift
/// struct MyPlayerAdapter: PlayerAdapter {
///     let player: MyPlayer
///
///     func playbackState() -> PlaybackState {
///         PlaybackState(
///             bufferAhead: player.bufferedSeconds, rate: player.isPlaying ? player.speed : 0)
///     }
///
///     // Optional, for a player that has these settings.
///     func setLiveDelay(_ delay: LiveDelay) {
///         player.setLiveOffset(delay.delay)
///         player.setMaxBuffer(delay.playerBuffer)
///     }
/// }
/// ```
///
/// The engine calls it on the main actor. Its functions must return at once.
@MainActor
public protocol PlayerAdapter {
    /// Gives what the player does now. The engine asks once a second while the stream is open.
    ///
    /// **Give the real buffer:** with a buffer of 0, the engine loads each segment over HTTP at
    /// once, and there is almost no P2P.
    func playbackState() -> PlaybackState

    /// Places the player in a live stream: how far behind the live edge it plays, and how much it
    /// buffers. The engine calls it before the player gets the first live playlist, and again when
    /// the values change. It does not call it for VOD.
    ///
    /// Without it, a live stream plays with less P2P. In a stream that has just started, the values
    /// grow for some time: a player that jumps at each change must take only the first ones. When
    /// the player goes on to another content, the app removes these settings from the player.
    func setLiveDelay(_ delay: LiveDelay)
}

extension PlayerAdapter {
    /// Does nothing: the player stays where it is.
    public func setLiveDelay(_ delay: LiveDelay) {}
}

/// What the player does now. The core uses it to decide what is urgent. Both values are finite and
/// not negative.
public struct PlaybackState: Sendable, Hashable {
    /// How many seconds the player has buffered after its position, without a gap. 0 when there is
    /// nothing at the position.
    public let bufferAhead: Double
    /// The speed of the playback, such as 1. 0 when the player does not play.
    public let rate: Double

    /// Makes a state of the player.
    public init(bufferAhead: Double, rate: Double) {
        self.bufferAhead = bufferAhead
        self.rate = rate
    }
}

/// Where the core wants the player in a live stream. The player stays some time behind the newest
/// segment, so that peers have time to share the segments between them. All values are in seconds.
public struct LiveDelay: Sendable, Hashable {
    /// How far behind the live edge the player must play. The live edge is the end of the newest
    /// segment.
    public let delay: Double
    /// The average length of a segment, from which the core computed ``delay``.
    public let segment: Double
    /// How much the player may load ahead of its position. If it loads more, it takes segments over
    /// HTTP that peers could give.
    public let playerBuffer: Double
    /// How far behind the live edge the player may fall, such as after a pause, before it must go
    /// back to ``delay``.
    public let maxLiveLatency: Double

    init(_ details: P2PMediaLoaderKotlin.LiveDelay) {
        delay = details.delay
        segment = details.segment
        playerBuffer = details.playerBuffer
        maxLiveLatency = details.maxLiveLatency
    }
}

/// Kotlin's adapter over the one of the app, which only the main actor uses.
final class KotlinAdapter: P2PMediaLoaderKotlin.PlayerAdapter, @unchecked Sendable {
    private let adapter: any PlayerAdapter

    init(_ adapter: any PlayerAdapter) {
        self.adapter = adapter
    }

    // Kotlin calls it on the thread of `openStream`, which is the main one.
    func playbackState() -> P2PMediaLoaderKotlin.PlaybackState {
        let state = MainActor.assumeIsolated { adapter.playbackState() }
        return P2PMediaLoaderKotlin.PlaybackState(bufferAhead: state.bufferAhead, rate: state.rate)
    }

    func setLiveDelay(delay: P2PMediaLoaderKotlin.LiveDelay) {
        let delay = LiveDelay(delay)
        MainActor.assumeIsolated { adapter.setLiveDelay(delay) }
    }
}
