// The API as Swift sees it. `:proxy:swiftTest` compiles this program with the framework and runs
// it. What the library does has its tests in Kotlin.
import Foundation
// Swift does not know that Kotlin's classes are safe on each thread.
@preconcurrency import P2PMediaLoader

nonisolated func check(_ condition: Bool, _ what: String) {
    guard condition else { fatalError("Not true: \(what)") }
}

nonisolated let manifestUrl = "https://a.example/media.m3u8"
let playlist = """
    #EXTM3U
    #EXT-X-TARGETDURATION:4
    #EXTINF:4,
    0.ts
    #EXT-X-ENDLIST
    """

// The core calls it on a thread of its own.
nonisolated final class NamedSwarm: SwarmIdFunction {
    func swarmId(context: SwarmIdContext) -> String { "swarm of \(context.manifestUrl)" }
}

nonisolated final class NoPlayer: PlayerAdapter {
    func playbackState() -> PlaybackState { PlaybackState(bufferAhead: 0, rate: 0) }
    func setLiveDelay(delay: LiveDelay) {}
}

/// A part of an app that owns its engine, and that the engine calls in each way.
final class Owner: PlayerAdapter {
    private let engine: ProxyP2PEngine
    private var stream: ProxyStream?

    init() throws {
        let setup = Setup()
        let config = CoreConfig()
        config.httpRequestSetup = setup
        engine = try ProxyP2PEngine(config: ProxyP2PEngineConfig(core: config))
        setup.owner = self
        engine.addEventListener(
            listener: EventListener(event: CoreEventOnPeerConnect.shared) { @Sendable _ in
                _ = self
            })
        stream = try engine.openStream(manifestUrl: manifestUrl, adapter: self)
    }

    func playbackState() -> PlaybackState { PlaybackState(bufferAhead: 0, rate: 0) }
    func setLiveDelay(delay: LiveDelay) {}
    func close() { engine.close() }
}

nonisolated final class Setup: HttpRequestSetup {
    nonisolated(unsafe) var owner: Owner?
    func setUp(context: HttpRequestSetupContext) -> HttpRequest? { nil }
}

@main
struct ApiTest {
    static func main() async throws {
        try await settingsAndEvents()
        try await errors()
        try streams()
        try await aClosedEngineKeepsNothingOfTheApp()
        bytes()
    }

    static func settingsAndEvents() async throws {
        let config = CoreConfig()
        config.announceTrackers = []
        config.p2pMaxPeers = 7
        let isDisabled = true
        config.isP2PUploadDisabled = KotlinBoolean(bool: isDisabled)
        config.urgentBufferThreshold = 12.5
        config.swarmIdFunction = NamedSwarm()
        let core = try Core(config: config)
        defer { core.close() }

        // The closure knows the type of the details.
        let (added, continuation) = AsyncStream.makeStream(of: String.self)
        let listener = EventListener(event: CoreEventOnStreamAdded.shared) { @Sendable details in
            continuation.yield(details.stream.swarmId)
        }
        core.addEventListener(listener: listener)
        let manifest = try await core.processManifest(
            url: manifestUrl, requestedUrl: nil, data: playlist)
        check(manifest?.streams.first?.isLive == false, "the manifest")
        for await swarm in added {
            check(swarm == "swarm of \(manifestUrl)", swarm)
            break
        }

        let used = try await core.getConfig().mainStream
        check(used?.p2pMaxPeers == 7, "a number")
        check(used?.isP2PUploadDisabled == true, "a Bool")
        let streams: [P2PMediaLoader.Stream] = try await core.getStreams()
        check(streams.map(\.runtimeId) == [manifestUrl], "\(streams)")
        let isKnown = try await core.hasSegment(url: "https://a.example/0.ts", byteRange: nil)
        check(isKnown.boolValue, "the segment")

        // A second listener shows that the first one gets no more.
        core.removeEventListener(listener: listener)
        core.destroy()
        let (next, nextContinuation) = AsyncStream.makeStream(of: Void.self)
        core.addEventListener(
            listener: EventListener(event: CoreEventOnStreamAdded.shared) { @Sendable _ in
                nextContinuation.yield()
            })
        _ = try await core.processManifest(url: manifestUrl, requestedUrl: nil, data: playlist)
        for await _ in next { break }
        continuation.finish()
        for await _ in added { fatalError("A removed listener got an event") }
    }

    static func errors() async throws {
        let config = CoreConfig()
        config.swarmId = "a"
        config.swarmIdFunction = NamedSwarm()
        do {
            _ = try ProxyP2PEngine(config: ProxyP2PEngineConfig(core: config))
            fatalError("Two names for a swarm")
        } catch {
            check(!error.localizedDescription.isEmpty, "the text of an error")
        }

        let core = try Core(config: CoreConfig())
        defer { core.close() }
        do {
            _ = try await core.loadSegment(url: "https://a.example/0.ts", byteRange: nil)
            fatalError("A segment that the core does not know")
        } catch let error as NSError {
            check(error.userInfo["KotlinException"] is CoreRequestError, "\(error)")
        }
    }

    static func streams() throws {
        let engine = try ProxyP2PEngine(config: ProxyP2PEngineConfig(core: CoreConfig()))
        defer { engine.close() }
        engine.addEventListener(
            listener: EventListener(event: CoreEventOnPeerConnect.shared) { @Sendable in
                print($0.peerId)
            })
        let stream = try engine.openStream(manifestUrl: manifestUrl, adapter: NoPlayer())
        check(URL(string: stream.localUrl)?.host == "127.0.0.1", stream.localUrl)
        stream.close()
        let done = DispatchSemaphore(value: 0)
        // Not `sync`, which runs on this thread.
        DispatchQueue.global().async {
            check(
                (try? engine.openStream(manifestUrl: manifestUrl, adapter: NoPlayer())) == nil,
                "a thread with no loop")
            done.signal()
        }
        done.wait()
    }

    static func aClosedEngineKeepsNothingOfTheApp() async throws {
        weak var owner: Owner?
        func use() throws {
            let own = try Owner()
            owner = own
            own.close()
        }
        try use()
        for _ in 0..<100 where owner != nil {
            // Kotlin's garbage collector runs when there is much to collect.
            autoreleasepool { for _ in 0..<20 { _ = KotlinByteArray(size: 1_000_000) } }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        check(owner == nil, "a closed engine keeps nothing of the app")
    }

    static func bytes() {
        let array = KotlinByteArray(size: 2) { index in KotlinByte(char: index.int8Value - 1) }
        let context = P2PSegmentContext(url: "", byteRange: nil, data: array)
        check(context.data == Data([255, 0]), "\(context.data)")
        let response = SegmentResponse(
            data: KotlinByteArray(size: 0), bandwidth: 1, streamType: .main)
        check(response.data.isEmpty, "no bytes")
    }
}
