import AVFoundation
import Foundation
@preconcurrency internal import P2PMediaLoaderKotlin

/// Adds P2P to a player that plays an HLS URL, such as AVPlayer or VLC. ``openStream(_:player:)``
/// gives a URL of a small HTTP server in the app, and the player plays this URL:
/// ```swift
/// let engine = try ProxyP2PEngine()
/// let stream = engine.openStream(url, player: player)
/// player.replaceCurrentItem(with: AVPlayerItem(url: stream.localURL))
///
/// // At the end of the stream: stop the player first.
/// player.replaceCurrentItem(with: nil)
/// stream.close()
/// // At the end of the engine.
/// engine.close()
/// ```
///
/// **Keep the engine while the player plays,** such as in a property: an engine that the app drops
/// closes itself.
///
/// An engine has one open stream at a time. Use one engine for all contents of a player, one after
/// another.
public final class ProxyP2PEngine: @unchecked Sendable {
    /// The version of the library.
    public static let version = P2pMediaLoader.shared.version

    private let engine: P2PMediaLoaderKotlin.ProxyP2PEngine
    private let listeners = Listeners()

    /// Makes an engine.
    ///
    /// - Parameter config: the settings of P2P: trackers, the name of the content, limits.
    /// - Throws: ``ConfigError`` when `config` or one of its streams has both `swarmId` and
    ///   `swarmIdFunction`, or a number that is not finite.
    public init(config: CoreConfig = CoreConfig()) throws {
        let config = ProxyP2PEngineConfig(core: config.kotlin)
        do {
            engine = try P2PMediaLoaderKotlin.ProxyP2PEngine(config: config)
        } catch {
            throw ConfigError(error)
        }
    }

    deinit {
        close()
    }

    /// Opens an HLS stream for an AVPlayer. Give ``ProxyStream/localURL`` to the player. A stream
    /// that was open before closes.
    ///
    /// In a live stream, the engine sets the `configuredTimeOffsetFromLive` and the
    /// `preferredForwardBufferDuration` of the player's item, once for each item. A value that the
    /// app set before stays, except an offset that is the same as the
    /// `recommendedTimeOffsetFromLive` of the item.
    ///
    /// Sometimes the library cannot run its server. Then `localURL` is `url` itself, and the stream
    /// plays without P2P. ``DynamicStreamConfig/httpRequestSetup`` is then not used: when your
    /// server needs a token or a header, compare the two URLs, and give it to the player. This
    /// happens:
    /// - for a URL that is not `http` or `https`
    /// - in a network with a proxy that takes also the requests to `127.0.0.1`
    /// - when the system does not let the app open a port
    /// - after ``close()`` of the engine
    ///
    /// When the device moves to a network with such a proxy during the playback, open the stream
    /// again.
    ///
    /// - Parameters:
    ///   - url: the public URL of the master or the media playlist.
    ///   - player: the player that will play the stream.
    @MainActor
    public func openStream(_ url: URL, player: AVPlayer) -> ProxyStream {
        openStream(url, kotlinAdapter: AVPlayerAdapter(player: player))
    }

    /// Opens an HLS stream for a player other than AVPlayer: see ``openStream(_:player:)``.
    ///
    /// - Parameters:
    ///   - url: the public URL of the master or the media playlist.
    ///   - adapter: connects the engine to the player.
    @MainActor
    public func openStream(_ url: URL, adapter: any PlayerAdapter) -> ProxyStream {
        openStream(url, kotlinAdapter: KotlinAdapter(adapter))
    }

    @MainActor
    private func openStream(
        _ url: URL, kotlinAdapter: any P2PMediaLoaderKotlin.PlayerAdapter
    ) -> ProxyStream {
        // It throws only on another thread than the main one.
        let stream = try! engine.openStream(
            manifestUrl: url.absoluteString, adapter: kotlinAdapter)
        return ProxyStream(stream, manifestURL: url)
    }

    /// Calls a function on the main actor for each event, for all streams of the engine:
    /// ```swift
    /// engine.on(.chunkDownloaded) { [weak self] chunk in
    ///     self?.bytes += chunk.bytesLength
    /// }
    /// ```
    ///
    /// It ends with ``EventListener/cancel()`` or with the engine. Use `[weak self]` in an object
    /// that owns the engine: else the two keep each other until ``close()``.
    ///
    /// - Parameters:
    ///   - event: the event, such as ``CoreEvent/chunkDownloaded``.
    ///   - handler: gets the details of each event, in order.
    /// - Returns: the listener, to stop it. The app does not need to keep it.
    @discardableResult
    public func on<Details>(
        _ event: CoreEvent<Details>, _ handler: @escaping @MainActor (Details) -> Void
    ) -> EventListener {
        let handler = Handler(handler)
        let kotlin = event.listener { details in
            DispatchQueue.main.async {
                MainActor.assumeIsolated { handler.function?(details) }
            }
        }
        let listener = EventListener { [engine, weak listeners] listener in
            handler.drop()
            engine.removeEventListener(listener: kotlin)
            listeners?.remove(listener)
        }
        if listeners.add(listener) {
            engine.addEventListener(listener: kotlin)
        } else {
            handler.drop()
        }
        return listener
    }

    /// Changes settings during the playback, such as no upload on a mobile network:
    /// ```swift
    /// var changes = DynamicCoreConfig()
    /// changes.isP2PUploadDisabled = true
    /// try engine.applyDynamicConfig(changes)
    /// ```
    ///
    /// Only the settings that are not `nil` change.
    ///
    /// - Throws: ``ConfigError`` when a number is not finite.
    public func applyDynamicConfig(_ config: DynamicCoreConfig) throws {
        do {
            try engine.applyDynamicConfig(config: DynamicProxyP2PEngineConfig(core: config.kotlin))
        } catch {
            throw ConfigError(error)
        }
    }

    /// Gives the settings in use, with the defaults of the core. The stream settings are in
    /// ``CoreConfig/mainStream`` and ``CoreConfig/secondaryStream``, also the ones that were given
    /// for both. The functions of the app are not there: they are `nil`.
    ///
    /// After ``close()``, it gives the settings of the start.
    public func getConfig() async -> CoreConfig {
        // It throws only on the thread of the core, where no task of Swift runs.
        CoreConfig(try! await engine.getConfig().core)
    }

    /// Ends the open stream and the engine, and frees its threads and memory. Stop the player
    /// first. The engine cannot be used again. An async function of the settings that runs goes on
    /// until its end or its limit.
    ///
    /// After a call on the main actor, no event comes any more.
    public func close() {
        listeners.close()
        engine.close()
    }
}

/// A stream that ``ProxyP2PEngine/openStream(_:player:)`` opened.
public final class ProxyStream: @unchecked Sendable {
    /// The URL to give to the player. It is another one for each stream: do not build it and do not
    /// keep it.
    ///
    /// It contains a secret that keeps other apps out: do not log it and do not send it away.
    public let localURL: URL
    private let stream: P2PMediaLoaderKotlin.ProxyStream

    init(_ stream: P2PMediaLoaderKotlin.ProxyStream, manifestURL: URL) {
        self.stream = stream
        // With no server, exactly the URL of the app.
        localURL =
            stream.localUrl == manifestURL.absoluteString
            ? manifestURL : URL(string: stream.localUrl) ?? manifestURL
    }

    /// Ends the stream: the library leaves its peers, and the local URL works no more. Stop the
    /// player first.
    public func close() {
        stream.close()
    }
}

/// A listener that ``ProxyP2PEngine/on(_:_:)`` added.
public final class EventListener: Sendable {
    private let end: @Sendable (EventListener) -> Void

    init(end: @escaping @Sendable (EventListener) -> Void) {
        self.end = end
    }

    /// Stops the listener. After a call on the main actor, no event comes any more.
    public func cancel() {
        end(self)
    }
}

/// A wrong setting: see ``ProxyP2PEngine/init(config:)``.
public struct ConfigError: LocalizedError {
    /// What is wrong.
    public let errorDescription: String?

    init(_ error: any Error) {
        errorDescription = error.localizedDescription
    }
}

/// The function of a listener, until the listener ends: then what it holds of the app is free, also
/// when Kotlin's garbage collector still has the listener.
private final class Handler<Details>: @unchecked Sendable {
    private let lock = NSLock()
    private var current: (@MainActor (Details) -> Void)?

    init(_ function: @escaping @MainActor (Details) -> Void) {
        current = function
    }

    var function: (@MainActor (Details) -> Void)? {
        lock.withLock { current }
    }

    func drop() {
        // The app's objects can end here, and call the library: not under the lock.
        _ = lock.withLock {
            defer { current = nil }
            return current
        }
    }
}

/// The listeners of an engine, until it closes.
private final class Listeners: @unchecked Sendable {
    private let lock = NSLock()
    private var isClosed = false
    private var listeners: [ObjectIdentifier: EventListener] = [:]

    /// Gives false after `close`.
    func add(_ listener: EventListener) -> Bool {
        lock.withLock {
            if !isClosed { listeners[ObjectIdentifier(listener)] = listener }
            return !isClosed
        }
    }

    func remove(_ listener: EventListener) {
        lock.withLock { _ = listeners.removeValue(forKey: ObjectIdentifier(listener)) }
    }

    func close() {
        let open = lock.withLock {
            defer { listeners = [:] }
            isClosed = true
            return listeners
        }
        for listener in open.values { listener.cancel() }
    }
}
