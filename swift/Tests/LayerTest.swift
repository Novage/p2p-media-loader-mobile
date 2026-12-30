// The layer in Swift, with the library. `:proxy:swiftTest` compiles this program in the mode of a
// new app in Xcode, and runs it. What the library does has its tests in Kotlin.
import AVFoundation
import Foundation
import Network
@testable import P2PMediaLoader
@preconcurrency import P2PMediaLoaderKotlin

typealias CoreConfig = P2PMediaLoader.CoreConfig
typealias DynamicCoreConfig = P2PMediaLoader.DynamicCoreConfig
typealias StreamConfig = P2PMediaLoader.StreamConfig
typealias HttpRequest = P2PMediaLoader.HttpRequest
typealias PlaybackState = P2PMediaLoader.PlaybackState
typealias PlayerAdapter = P2PMediaLoader.PlayerAdapter
typealias ProxyP2PEngine = P2PMediaLoader.ProxyP2PEngine
typealias ProxyStream = P2PMediaLoader.ProxyStream

nonisolated func check(_ condition: Bool, _ what: String, line: Int = #line) {
    guard condition else { fatalError("Not true, line \(line): \(what)") }
}

@main
struct LayerTest {
    static func main() async throws {
        try nothingIsForgotten()
        eachValueArrives()
        try await eachSettingArrives()
        try wrongSettings()
        asyncFunctions()
        urls()
        let origin = try await Origin()
        try await functionsAndEvents(origin)
        try await noEventAfterTheEnd(origin)
        try await anErrorOfAFunction(origin)
        try await playerAndServer(origin)
        try await nothingOfTheAppStays(origin)
        print("The layer in Swift is good")
    }

    static func eachSettingArrives() async throws {
        var config = CoreConfig()
        config.isP2PUploadDisabled = true
        config.isP2PDisabled = false
        config.urgentBufferThreshold = 1.5
        config.httpDownloadTimeWindow = 2.5
        config.httpDownloadInitialTimeoutMs = 3
        config.p2pDownloadTimeWindow = 4.5
        config.simultaneousHttpDownloads = 5
        config.simultaneousP2PDownloads = 6
        config.webRtcMaxMessageSize = 7
        config.p2pNotReceivingBytesTimeoutMs = 8
        config.p2pInactiveLoaderDestroyTimeoutMs = 9
        config.httpNotReceivingBytesTimeoutMs = 10
        config.httpFirstByteTimeoutMs = 11
        config.httpErrorRetries = 12
        config.p2pErrorRetries = 13
        config.rtcConfig = RtcConfig(iceServers: [
            IceServer(urls: ["turn:a.example"], username: "user", credential: "password")
        ])
        config.p2pMaxPeers = 14
        config.p2pChurnMaxPeersMultiplier = 15.5
        config.p2pChurnCleanupIntervalMs = 16000
        config.p2pChurnGracePeriodMs = 17
        config.webRtcOffersCount = 18
        config.webRtcOfferTimeoutMs = 19
        config.webRtcIceGatheringTimeoutMs = 20
        config.webRtcConnectionTimeoutMs = 21
        config.announceTrackers = ["wss://a.example"]
        config.swarmId = "content"
        config.segmentMemoryStorageLimit = 22.5
        config.trackerClientVersionPrefix = "-AB0100-"
        // The settings of one stream win.
        var audio = StreamConfig()
        audio.p2pMaxPeers = 23
        config.secondaryStream = audio

        // One table of the layer writes a setting and reads it: so also without it.
        let kotlin = config.kotlin
        compareValues(
            config.stream.dynamic, kotlin, "config", except: "httpRequestSetup",
            "validateP2PSegment")

        let engine = try ProxyP2PEngine(config: config)
        defer { engine.close() }
        let used = await engine.getConfig()
        check(used.segmentMemoryStorageLimit == 22.5, "\(used)")
        check(used.trackerClientVersionPrefix == "-AB0100-", "\(used)")
        guard let main = used.mainStream else { fatalError("No settings of the main stream") }
        // All fields of both, as texts: but the functions, which are nil here.
        check("\(main)" == "\(config.stream)", "\(main)\n\(config.stream)")
        for field in Mirror(reflecting: main.dynamic).children
        where !["httpRequestSetup", "validateP2PSegment"].contains(field.label) {
            check("\(field.value)" != "nil", "\(field.label ?? "") arrives")
        }
        check(used.secondaryStream?.p2pMaxPeers == 23, "the setting of one stream")
        check(used.secondaryStream?.swarmId == "content", "the setting of both streams")

        var changes = DynamicCoreConfig()
        changes.isP2PUploadDisabled = false
        changes.secondaryStream = DynamicStreamConfig()
        changes.secondaryStream?.p2pMaxPeers = Int.max
        try engine.applyDynamicConfig(changes)
        let changed = await engine.getConfig()
        check(changed.mainStream?.isP2PUploadDisabled == false, "a change")
        check(changed.mainStream?.p2pMaxPeers == 14, "no change")
        check(changed.secondaryStream?.p2pMaxPeers == Int(Int32.max), "a large number")
    }

    static func wrongSettings() throws {
        var config = CoreConfig()
        config.swarmId = "a"
        config.swarmIdFunction = { $0.manifestUrl }
        do {
            _ = try ProxyP2PEngine(config: config)
            fatalError("Two names for a swarm")
        } catch let error as ConfigError {
            check(error.localizedDescription.contains("swarmIdFunction"), "\(error)")
        }
        let engine = try ProxyP2PEngine()
        defer { engine.close() }
        var changes = DynamicCoreConfig()
        changes.urgentBufferThreshold = .nan
        do {
            try engine.applyDynamicConfig(changes)
            fatalError("Not a number")
        } catch let error as ConfigError {
            check(error.localizedDescription.contains("urgentBufferThreshold"), "\(error)")
        }
    }

    static func asyncFunctions() {
        check((try? answer { 1 }.get()) == 1, "a value")
        let cancelled = DispatchSemaphore(value: 0)
        let late = answer(limit: 0.1) {
            do { try await Task.sleep(nanoseconds: 60_000_000_000) } catch { cancelled.signal() }
        }
        guard case .failure(let error) = late else { fatalError("A function that never ends") }
        check(error.text.contains("0.1 seconds"), error.text)
        check(cancelled.wait(timeout: .now() + 5) == .success, "its task is cancelled")

        // The error of a request of the app names its URL, which can have a secret.
        let url = URL(string: "http://127.0.0.1:1/?secret")!
        let noServer = answer { try await URLSession.shared.data(from: url).0 }
        if case .failure(let error) = noServer {
            check(!error.text.isEmpty && !error.text.contains("secret"), error.text)
        } else {
            check(false, "no server is there")
        }
        enum OfTheApp: Error { case noToken(Int) }
        enum WithNoDescription: LocalizedError { case noToken(Int) }
        for error in [OfTheApp.noToken(3), WithNoDescription.noToken(3)] as [any Error] {
            check(FunctionError(error).text == "noToken(3)", FunctionError(error).text)
        }

        // As the library calls them.
        var config = StreamConfig()
        config.validateP2PSegment = { $0.data == Data([255, 0]) }
        let bytes = KotlinByteArray(size: 2) { index in KotlinByte(char: index.int8Value - 1) }
        for (data, isGood) in [(bytes, true), (KotlinByteArray(size: 0), false)] {
            let segment = P2PMediaLoaderKotlin.P2PSegmentContext(
                url: "", byteRange: nil, data: data)
            let isValid = config.kotlin.validateP2PSegment?.isValid(context: segment)
            check(isValid == isGood, "a validator gives \(isGood)")
        }
    }

    static func urls() {
        for (text, url) in [
            ("https://a.example/b%20c/d?e=f&g=h#i", nil),
            ("http://[::1]:80/a", nil),
            ("https://a.example/a|b c", "https://a.example/a%7Cb%20c"),
            ("https://a.example/[a]?b=[c]#d#e", "https://a.example/%5Ba%5D?b=%5Bc%5D#d%23e"),
            ("https://a.example/100%/%zz/%4", "https://a.example/100%25/%25zz/%254"),
            ("https://a.example/\u{e9}", "https://a.example/%C3%A9"),
        ] {
            let encoded = URL.encoded(text)
            check(encoded == url ?? text, encoded)
            // The strict rules of iOS 15 and 16.
            if #available(macOS 14, *) {
                check(URL(string: encoded, encodingInvalidCharacters: false) != nil, encoded)
            }
        }

        // The app gives back the URL that it got, or another one, or none.
        let text = "https://a.example/a|b"
        let other = URL(string: "https://b.example/c")
        check(requestedURL(text) { HttpRequest(url: $0.segmentURL) } == text, "the same URL")
        check(requestedURL(text) { _ in HttpRequest(url: other!) } == other?.absoluteString, "b")
        check(requestedURL(text) { _ in nil } == nil, "no request of the app")
        // The app adds its token to the query.
        let withToken = requestedURL("https://b\u{fc}cher.example/a%20[b]") {
            var parts = URLComponents(url: $0.segmentURL, resolvingAgainstBaseURL: true)
            parts?.queryItems = [URLQueryItem(name: "t", value: "1")]
            return parts?.url.map { HttpRequest(url: $0) }
        }
        check(withToken == "https://xn--bcher-kva.example/a%20%5Bb%5D?t=1", withToken ?? "nil")
    }

    private static func requestedURL(
        _ text: String, _ setup: @escaping P2PMediaLoader.HttpRequestSetup
    ) -> String? {
        var config = StreamConfig()
        config.httpRequestSetup = setup
        let context = P2PMediaLoaderKotlin.HttpRequestSetupContext(
            segmentUrl: text, segmentByteRange: nil, requestByteRange: nil)
        return config.kotlin.httpRequestSetup?.setUp(context: context)?.url
    }

    static func functionsAndEvents(_ origin: Origin) async throws {
        let filtered = Log()
        var config = noTracker
        config.swarmIdFunction = { "swarm of \($0.manifestUrl.suffix(11))" }
        config.streamIdBuilder = { $0.index.map { "stream \($0)" } }
        config.segmentFilter = { segment in
            filtered.add(segment.url)
            return true
        }
        config.httpRequestSetup = { request in
            try await Task.sleep(nanoseconds: 1_000_000)
            return HttpRequest(url: request.segmentURL, headers: ["X-Token": "secret"])
        }
        let engine = try ProxyP2PEngine(config: config)
        defer { engine.close() }
        var added: [P2PStream] = []
        engine.on(.streamAdded) { added.append($0.stream) }
        var bytes = 0
        engine.on(.chunkDownloaded) { bytes += $0.bytesLength }

        let stream = engine.openStream(origin.url("master.m3u8?t=1"), adapter: NoPlayer())
        let (status, master) = try await get(stream.localURL)
        check(status == 200, "\(status)")
        try await until("the streams") { added.count == 3 }
        check(added.map(\.streamId) == ["stream 0", "stream 1", "stream 2"], "\(added)")
        check(added.allSatisfy { $0.swarmId == "swarm of master.m3u8" }, "\(added)")
        check(added.map(\.properties.height) == [360, 720, nil], "\(added)")

        // The first quality, and its segment.
        let media = URL(string: firstLine(master), relativeTo: stream.localURL)!
        let (_, playlist) = try await get(media)
        let (_, segment) = try await get(URL(string: firstLine(playlist), relativeTo: media)!)
        check(segment.count == 1000, "\(segment.count) bytes")
        try await until("the bytes") { bytes == 1000 }
        check(filtered.all.first?.hasSuffix("/0.ts") == true, "\(filtered.all)")
        let requests = origin.requests.all
        check(requests.count == 3, "\(requests)")
        check(requests.allSatisfy { $0.lowercased().contains("x-token: secret") }, "\(requests)")
    }

    static func noEventAfterTheEnd(_ origin: Origin) async throws {
        let engine = try ProxyP2PEngine(config: noTracker)
        var all = 0
        var one = 0
        var untilTheEnd = 0
        var listener: P2PMediaLoader.EventListener?
        listener = engine.on(.streamAdded) { _ in
            one += 1
            listener?.cancel()
        }
        engine.on(.streamAdded) { _ in all += 1 }
        let master = origin.url("master.m3u8")
        _ = try await get(engine.openStream(master, adapter: NoPlayer()).localURL)
        try await until("all events") { all == 3 }
        check(one == 1, "\(one) events, and a cancel at the first one")

        engine.close()
        engine.on(.streamAdded) { _ in untilTheEnd += 1 }
        let closed = engine.openStream(master, adapter: NoPlayer())
        check(closed.localURL == master, "a closed engine gives the URL of the app")

        let other = try ProxyP2PEngine(config: noTracker)
        other.on(.streamAdded) { _ in
            untilTheEnd += 1
            other.close()
        }
        _ = try? await get(other.openStream(master, adapter: NoPlayer()).localURL)
        try await until("the first event") { untilTheEnd == 1 }
        try await Task.sleep(nanoseconds: 300_000_000)
        check(untilTheEnd == 1, "\(untilTheEnd) events, and a close at the first one")
    }

    static func anErrorOfAFunction(_ origin: Origin) async throws {
        struct NoToken: Error {}
        var config = noTracker
        config.httpRequestSetup = { _ in throw NoToken() }
        config.streamIdBuilder = { _ in "" }
        let engine = try ProxyP2PEngine(config: config)
        defer { engine.close() }
        var errors: [String] = []
        engine.on(.streamRegistrationError) { errors.append($0.error.message) }
        let before = origin.requests.all.count
        let master = origin.url("master.m3u8")
        let failed = engine.openStream(master, adapter: NoPlayer())
        let status = try? await get(failed.localURL).0
        check(status != 200, "a request without its token")
        check(origin.requests.all.count == before, "no request went out")

        // A change in the playback.
        var changes = DynamicCoreConfig()
        changes.httpRequestSetup = { _ in nil }
        try engine.applyDynamicConfig(changes)
        _ = try await get(engine.openStream(master, adapter: NoPlayer()).localURL)
        try await until("the errors of the streams") { errors.count == 3 }
    }

    static func playerAndServer(_ origin: Origin) async throws {
        let engine = try ProxyP2PEngine(config: noTracker)
        defer { engine.close() }
        let first = engine.openStream(origin.url("master.m3u8"), player: AVPlayer())
        check(first.localURL.host == "127.0.0.1", "\(first.localURL)")
        // The engine asks the player, and gives it the place in a live stream.
        let player = LivePlayer()
        let live = engine.openStream(origin.url("live.m3u8"), adapter: player)
        check((try? await get(first.localURL).0) != 200, "the first stream is closed")
        _ = try await get(live.localURL)
        try await until("the calls of the adapter") { player.states > 0 && player.delay != nil }
        live.close()
        check((try? await get(live.localURL).0) != 200, "the second stream is closed")
        // An URL that the library cannot serve.
        let file = URL(fileURLWithPath: "/a b.m3u8")
        check(engine.openStream(file, player: AVPlayer()).localURL == file, "a file")
        check(!ProxyP2PEngine.version.isEmpty, "the version")
    }

    static func nothingOfTheAppStays(_ origin: Origin) async throws {
        weak var closed: Owner?
        weak var dropped: Owner?
        var url: URL?
        func use() async throws {
            // One that the library calls in each way, and one that holds the engine only.
            let one = try Owner(origin, isHeld: true)
            closed = one
            _ = try await get(one.stream.localURL)
            one.engine.close()
            let other = try Owner(origin, isHeld: false)
            dropped = other
            url = other.stream.localURL
            let status = try await get(other.stream.localURL).0
            check(status == 200, "\(status)")
        }
        try await use()
        for _ in 0..<100 where closed != nil || dropped != nil {
            // Kotlin's garbage collector runs when there is much to collect.
            autoreleasepool { for _ in 0..<20 { _ = KotlinByteArray(size: 1_000_000) } }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        check(closed == nil, "a closed engine keeps nothing of the app")
        check(dropped == nil, "the app drops an engine")
        check((try? await get(url!).0) != 200, "a dropped engine closes itself")
    }
}

// The tools of the tests.

/// The tests announce nothing to the public trackers.
var noTracker: CoreConfig {
    var config = CoreConfig()
    config.announceTrackers = []
    return config
}

struct NoPlayer: PlayerAdapter {
    func playbackState() -> PlaybackState { PlaybackState(bufferAhead: 0, rate: 0) }
}

final class LivePlayer: PlayerAdapter {
    var states = 0
    var delay: P2PMediaLoader.LiveDelay?
    func playbackState() -> PlaybackState {
        states += 1
        return PlaybackState(bufferAhead: 1, rate: 1)
    }
    func setLiveDelay(_ delay: P2PMediaLoader.LiveDelay) { self.delay = delay }
}

/// A part of an app that owns its engine.
final class Owner {
    let engine: ProxyP2PEngine
    let stream: ProxyStream

    init(_ origin: Origin, isHeld: Bool) throws {
        let holder = Holder()
        var config = noTracker
        config.httpRequestSetup = { _ in
            await holder.use()
            return nil
        }
        engine = try ProxyP2PEngine(config: config)
        stream = engine.openStream(origin.url("master.m3u8"), adapter: holder)
        guard isHeld else { return }
        holder.owner = self
        engine.on(.peerConnect) { _ in _ = self }
    }

    final class Holder: PlayerAdapter {
        var owner: Owner?
        func use() {}
        func playbackState() -> PlaybackState { PlaybackState(bufferAhead: 0, rate: 0) }
    }
}

/// Texts from more than one thread.
nonisolated final class Log: @unchecked Sendable {
    private let lock = NSLock()
    private var texts: [String] = []
    var all: [String] { lock.withLock { texts } }
    func add(_ text: String) { lock.withLock { texts.append(text) } }
}

/// The server of the app's content.
nonisolated final class Origin: Sendable {
    let requests = Log()
    private let listener: NWListener

    init() async throws {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        listener = try NWListener(using: parameters)
        let (states, continuation) = AsyncStream.makeStream(of: NWListener.State.self)
        listener.stateUpdateHandler = { continuation.yield($0) }
        listener.newConnectionHandler = { [requests] in Self.serve($0, requests) }
        listener.start(queue: .global())
        for await state in states where state == .ready { break }
    }

    func url(_ path: String) -> URL {
        URL(string: "http://127.0.0.1:\(listener.port!.rawValue)/\(path)")!
    }

    private static func serve(_ connection: NWConnection, _ requests: Log) {
        connection.start(queue: .global())
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65536) { data, _, _, _ in
            let request = String(decoding: data ?? Data(), as: UTF8.self)
            requests.add(request)
            let body = body(of: request)
            let head = "HTTP/1.1 200 OK\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n"
            connection.send(
                content: Data(head.utf8) + body, contentContext: .finalMessage,
                completion: .contentProcessed { _ in connection.cancel() })
        }
    }

    private static func body(of request: String) -> Data {
        if request.hasPrefix("GET /master.m3u8") {
            return Data(
                """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=640x360
                0.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
                1.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=3000000
                2.m3u8
                """.utf8)
        }
        if request.contains(".m3u8") {
            let segments = (0..<10).map { "#EXTINF:4,\n\($0).ts" }.joined(separator: "\n")
            let end = request.contains("live") ? "" : "\n#EXT-X-ENDLIST"
            return Data("#EXTM3U\n#EXT-X-TARGETDURATION:4\n\(segments)\(end)".utf8)
        }
        return Data(count: 1000)
    }
}

/// The status and the text of an answer.
func get(_ url: URL) async throws -> (Int, String) {
    let (data, response) = try await URLSession.shared.data(from: url)
    return ((response as? HTTPURLResponse)?.statusCode ?? 0, String(decoding: data, as: UTF8.self))
}

func firstLine(_ playlist: String) -> String {
    playlist.split(separator: "\n").first { !$0.hasPrefix("#") }.map(String.init) ?? ""
}

func until(_ what: String, line: Int = #line, _ isTrue: () -> Bool) async throws {
    for _ in 0..<200 where !isTrue() { try await Task.sleep(nanoseconds: 50_000_000) }
    check(isTrue(), what, line: line)
}
