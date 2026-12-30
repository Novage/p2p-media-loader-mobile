import Foundation
@preconcurrency internal import P2PMediaLoaderKotlin

// From the types of the layer to Kotlin's, and back.

// The settings of a number or a Boolean, by type: each one of Swift with the one of Kotlin.
private typealias Setting<Value, Kotlin> = (
    WritableKeyPath<DynamicStreamConfig, Value?>,
    ReferenceWritableKeyPath<P2PMediaLoaderKotlin.DynamicStreamConfig, Kotlin?>
)
private var booleans: [Setting<Bool, KotlinBoolean>] {
    [(\.isP2PUploadDisabled, \.isP2PUploadDisabled), (\.isP2PDisabled, \.isP2PDisabled)]
}
private var ints: [Setting<Int, KotlinInt>] {
    [
        (\.simultaneousHttpDownloads, \.simultaneousHttpDownloads),
        (\.simultaneousP2PDownloads, \.simultaneousP2PDownloads),
        (\.webRtcMaxMessageSize, \.webRtcMaxMessageSize),
        (\.httpErrorRetries, \.httpErrorRetries),
        (\.p2pErrorRetries, \.p2pErrorRetries),
        (\.p2pMaxPeers, \.p2pMaxPeers),
        (\.webRtcOffersCount, \.webRtcOffersCount),
    ]
}
private var longs: [Setting<Int, KotlinLong>] {
    [
        (\.httpDownloadInitialTimeoutMs, \.httpDownloadInitialTimeoutMs),
        (\.p2pNotReceivingBytesTimeoutMs, \.p2pNotReceivingBytesTimeoutMs),
        (\.p2pInactiveLoaderDestroyTimeoutMs, \.p2pInactiveLoaderDestroyTimeoutMs),
        (\.httpNotReceivingBytesTimeoutMs, \.httpNotReceivingBytesTimeoutMs),
        (\.httpFirstByteTimeoutMs, \.httpFirstByteTimeoutMs),
        (\.p2pChurnCleanupIntervalMs, \.p2pChurnCleanupIntervalMs),
        (\.p2pChurnGracePeriodMs, \.p2pChurnGracePeriodMs),
        (\.webRtcOfferTimeoutMs, \.webRtcOfferTimeoutMs),
        (\.webRtcIceGatheringTimeoutMs, \.webRtcIceGatheringTimeoutMs),
        (\.webRtcConnectionTimeoutMs, \.webRtcConnectionTimeoutMs),
    ]
}
private var doubles: [Setting<Double, KotlinDouble>] {
    [
        (\.urgentBufferThreshold, \.urgentBufferThreshold),
        (\.httpDownloadTimeWindow, \.httpDownloadTimeWindow),
        (\.p2pDownloadTimeWindow, \.p2pDownloadTimeWindow),
        (\.p2pChurnMaxPeersMultiplier, \.p2pChurnMaxPeersMultiplier),
    ]
}

extension DynamicStreamConfig {
    var kotlin: P2PMediaLoaderKotlin.DynamicStreamConfig {
        let config = P2PMediaLoaderKotlin.DynamicStreamConfig()
        write(to: config)
        return config
    }

    func write(to config: P2PMediaLoaderKotlin.DynamicStreamConfig) {
        for (own, kotlin) in booleans {
            config[keyPath: kotlin] = self[keyPath: own].map { KotlinBoolean(bool: $0) }
        }
        for (own, kotlin) in ints {
            config[keyPath: kotlin] = self[keyPath: own].map { KotlinInt(int: Int32(clamping: $0)) }
        }
        for (own, kotlin) in longs {
            config[keyPath: kotlin] = self[keyPath: own].map { KotlinLong(longLong: Int64($0)) }
        }
        for (own, kotlin) in doubles {
            config[keyPath: kotlin] = self[keyPath: own].map { KotlinDouble(double: $0) }
        }
        config.rtcConfig = rtcConfig.map { rtc in
            P2PMediaLoaderKotlin.RtcConfig(
                iceServers: rtc.iceServers.map {
                    P2PMediaLoaderKotlin.IceServer(
                        urls: $0.urls, username: $0.username, credential: $0.credential)
                })
        }
        config.httpRequestSetup = httpRequestSetup.map { setup in
            SwiftFunctionsKt.httpRequestSetup { context in
                guard let url = URL(anyText: context.segmentUrl) else {
                    return SwiftResult(value: nil, error: "Not a URL: \(context.segmentUrl)")
                }
                let request = HttpRequestSetupContext(context, url: url)
                return answer { try await setup(request) }.kotlin { request in
                    request.map {
                        P2PMediaLoaderKotlin.HttpRequest(
                            // The text of the manifest, when the app did not change the URL.
                            url: $0.url == url ? context.segmentUrl : $0.url.absoluteString,
                            headers: $0.headers)
                    }
                }
            }
        }
        config.validateP2PSegment = validateP2PSegment.map { validate in
            SwiftFunctionsKt.p2pSegmentValidator { context in
                let segment = P2PSegmentContext(context)
                return answer { try await validate(segment) }.kotlin { KotlinBoolean(bool: $0) }
            }
        }
    }

    /// Without the functions.
    init(_ config: P2PMediaLoaderKotlin.DynamicStreamConfig) {
        for (own, kotlin) in booleans { self[keyPath: own] = config[keyPath: kotlin]?.boolValue }
        for (own, kotlin) in ints { self[keyPath: own] = config[keyPath: kotlin]?.intValue }
        for (own, kotlin) in longs { self[keyPath: own] = config[keyPath: kotlin]?.intValue }
        for (own, kotlin) in doubles { self[keyPath: own] = config[keyPath: kotlin]?.doubleValue }
        rtcConfig = config.rtcConfig.map { rtc in
            RtcConfig(
                iceServers: rtc.iceServers.map {
                    IceServer(urls: $0.urls, username: $0.username, credential: $0.credential)
                })
        }
    }
}

extension StreamConfig {
    var kotlin: P2PMediaLoaderKotlin.StreamConfig {
        let config = P2PMediaLoaderKotlin.StreamConfig()
        write(to: config)
        return config
    }

    func write(to config: P2PMediaLoaderKotlin.StreamConfig) {
        dynamic.write(to: config)
        config.announceTrackers = announceTrackers
        config.swarmId = swarmId
        config.swarmIdFunction = swarmIdFunction.map(KotlinSwarmIdFunction.init)
        config.streamIdBuilder = streamIdBuilder.map(KotlinStreamIdBuilder.init)
        config.segmentFilter = segmentFilter.map(KotlinSegmentFilter.init)
    }

    /// Without the functions.
    init(_ config: P2PMediaLoaderKotlin.StreamConfig) {
        dynamic = DynamicStreamConfig(config)
        announceTrackers = config.announceTrackers
        swarmId = config.swarmId
    }
}

extension CoreConfig {
    var kotlin: P2PMediaLoaderKotlin.CoreConfig {
        let config = P2PMediaLoaderKotlin.CoreConfig()
        stream.write(to: config)
        config.segmentMemoryStorageLimit = segmentMemoryStorageLimit.map(KotlinDouble.init)
        config.trackerClientVersionPrefix = trackerClientVersionPrefix
        config.mainStream = mainStream?.kotlin
        config.secondaryStream = secondaryStream?.kotlin
        return config
    }

    /// Without the functions.
    init(_ config: P2PMediaLoaderKotlin.CoreConfig) {
        stream = StreamConfig(config)
        segmentMemoryStorageLimit = config.segmentMemoryStorageLimit?.doubleValue
        trackerClientVersionPrefix = config.trackerClientVersionPrefix
        mainStream = config.mainStream.map(StreamConfig.init)
        secondaryStream = config.secondaryStream.map(StreamConfig.init)
    }
}

extension DynamicCoreConfig {
    var kotlin: P2PMediaLoaderKotlin.DynamicCoreConfig {
        let config = P2PMediaLoaderKotlin.DynamicCoreConfig()
        stream.write(to: config)
        config.segmentMemoryStorageLimit = segmentMemoryStorageLimit.map(KotlinDouble.init)
        config.mainStream = mainStream?.kotlin
        config.secondaryStream = secondaryStream?.kotlin
        return config
    }
}

private final class KotlinSwarmIdFunction: P2PMediaLoaderKotlin.SwarmIdFunction {
    private let function: SwarmIdFunction
    init(_ function: @escaping SwarmIdFunction) { self.function = function }
    func swarmId(context: P2PMediaLoaderKotlin.SwarmIdContext) -> String {
        function(SwarmIdContext(context))
    }
}

private final class KotlinStreamIdBuilder: P2PMediaLoaderKotlin.StreamIdBuilder {
    private let function: StreamIdBuilder
    init(_ function: @escaping StreamIdBuilder) { self.function = function }
    func streamId(context: P2PMediaLoaderKotlin.StreamIdBuilderContext) -> String? {
        function(StreamIdBuilderContext(context))
    }
}

private final class KotlinSegmentFilter: P2PMediaLoaderKotlin.SegmentFilter {
    private let function: SegmentFilter
    init(_ function: @escaping SegmentFilter) { self.function = function }
    func isShared(context: P2PMediaLoaderKotlin.SegmentFilterContext) -> Bool {
        function(SegmentFilterContext(context))
    }
}

/// Runs an async function of the app and waits for it, on a thread of Kotlin's that is there to
/// wait. After `limit` seconds, it cancels the function's task and gives an error.
func answer<Value: Sendable>(
    limit: Double = 30, of function: @escaping @Sendable () async throws -> Value
) -> Result<Value, FunctionError> {
    let answer = Answer<Value>()
    let task = Task.detached(priority: .userInitiated) {
        do {
            answer.result = .success(try await function())
        } catch {
            answer.result = .failure(FunctionError(error))
        }
        answer.isThere.signal()
    }
    guard answer.isThere.wait(timeout: .now() + limit) == .success, let result = answer.result
    else {
        task.cancel()
        return .failure(FunctionError(text: "The function gave nothing in \(limit) seconds"))
    }
    return result
}

struct FunctionError: Error {
    let text: String

    init(text: String) {
        self.text = text
    }

    /// The text goes to the events and to the log. The `userInfo` of a system's error stays out of
    /// it: the one of a `URLSession` has the URL of the app's request, maybe with a secret.
    init(_ error: any Error) {
        let isOfSystem = !(error as NSError).userInfo.isEmpty
        text =
            (error as? any LocalizedError)?.errorDescription
            ?? (isOfSystem ? error.localizedDescription : String(describing: error))
    }
}

extension Result where Failure == FunctionError {
    /// For Kotlin, which throws the text of an error.
    func kotlin(_ convert: (Success) -> Any?) -> SwiftResult {
        switch self {
        case .success(let value): SwiftResult(value: convert(value), error: nil)
        case .failure(let error): SwiftResult(value: nil, error: error.text)
        }
    }
}

/// The task writes it before the signal, and the thread reads it after.
private final class Answer<Value: Sendable>: @unchecked Sendable {
    let isThere = DispatchSemaphore(value: 0)
    var result: Result<Value, FunctionError>?
}

extension URL {
    /// Takes also a text with characters that a URL cannot have, such as `|`, as the players do.
    init?(anyText text: String) {
        if #available(iOS 17, tvOS 17, macOS 14, *) {
            // Foundation gives a host such as `bücher.example` its ASCII name. It would also encode
            // a `|`, but then each `%` beside it too.
            self.init(string: Self.encoded(text, withHost: false))
        } else {
            self.init(string: Self.encoded(text))
        }
    }

    /// The text with `%XX` for each character that a URL cannot have.
    static func encoded(_ text: String, withHost: Bool = true) -> String {
        let bytes = Array(text.utf8)
        // `[` and `]` are of an IPv6 host only.
        let path = text.range(of: "://").map { start in
            text[start.upperBound...].firstIndex { "/?#".contains($0) } ?? text.endIndex
        }
        let pathStart = path.map { text.utf8.distance(from: text.startIndex, to: $0) } ?? 0
        let fragment = bytes.firstIndex(of: UInt8(ascii: "#"))
        var result = withHost ? "" : String(text[..<(path ?? text.startIndex)])
        for (index, byte) in bytes.enumerated() where withHost || index >= pathStart {
            let character = UnicodeScalar(byte)
            let isAllowed =
                switch character {
                case "%":
                    index + 2 < bytes.count && isHexDigit(bytes[index + 1])
                        && isHexDigit(bytes[index + 2])
                case "#": index == fragment
                case "[", "]": index < pathStart
                default: byte < 128 && CharacterSet.urlQueryAllowed.contains(character)
                }
            result += isAllowed ? String(character) : String(format: "%%%02X", byte)
        }
        return result
    }

    private static func isHexDigit(_ byte: UInt8) -> Bool {
        Character(UnicodeScalar(byte)).isHexDigit
    }
}
