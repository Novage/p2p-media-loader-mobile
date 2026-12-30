// Each value of Kotlin comes into the field with its name. The fields have other values than the
// ones beside them, so that a wrong pair is found.
import Foundation
@testable import P2PMediaLoader
@preconcurrency import P2PMediaLoaderKotlin

func eachValueArrives() {
    let range = P2PMediaLoaderKotlin.ByteRange(start: 1, end: 2)
    let properties = P2PMediaLoaderKotlin.StreamProperties(
        bitrate: KotlinDouble(double: 3.5), codecs: "codecs", width: KotlinInt(int: 4),
        height: KotlinInt(int: 5), language: "language", channels: "channels", name: "name",
        frameRate: "frameRate", videoRange: "videoRange")
    let cause = P2PMediaLoaderKotlin.EventError(
        name: "cause", type: nil, message: "of the error", timestamp: nil, cause: nil)
    let error = P2PMediaLoaderKotlin.EventError(
        name: "error", type: "type", message: "message", timestamp: KotlinDouble(double: 6.5),
        cause: cause)
    let segment = P2PMediaLoaderKotlin.Segment(
        runtimeId: "segment", externalId: 7, url: "url", byteRange: range, startTime: 8.5,
        endTime: 9.5)
    compare(P2PMediaLoader.EventError.init, error)

    let types: [P2PMediaLoaderKotlin.StreamType] = [.main, .secondary]
    let sources: [P2PMediaLoaderKotlin.DownloadSource] = [.http, .p2p]
    for (type, source) in zip(types, sources) {
        compare(
            StreamAddedDetails.init,
            .init(
                stream: .init(
                    runtimeId: "runtimeId", type: type, properties: properties, swarmId: "swarmId",
                    streamId: "streamId", streamSwarmId: "streamSwarmId", infoHash: "infoHash")))
        compare(
            StreamRegistrationErrorDetails.init,
            .init(runtimeId: "runtimeId", streamType: type, properties: properties, error: error))
        compare(SegmentRegistryMissDetails.init, .init(url: "url", byteRange: range))
        compare(
            SegmentStartDetails.init,
            .init(
                segment: segment, downloadSource: source, peerId: "peerId", infoHash: "infoHash",
                streamType: type))
        compare(
            SegmentLoadDetails.init,
            .init(
                segment: segment, downloadSource: source, peerId: "peerId", infoHash: "infoHash",
                streamType: type, bytesLength: 10))
        compare(
            SegmentErrorDetails.init,
            .init(
                segment: segment, downloadSource: source, peerId: "peerId", infoHash: "infoHash",
                streamType: type, error: error))
        compare(
            SegmentAbortDetails.init,
            .init(
                segment: segment, downloadSource: source, peerId: "peerId", infoHash: "infoHash",
                streamType: type))
        compare(
            PeerDetails.init,
            .init(
                peerId: "peerId", infoHash: "infoHash", streamType: type, trackerUrl: "trackerUrl"))
        compare(
            PeerConnectErrorDetails.init,
            .init(
                peerId: "peerId", infoHash: "infoHash", streamType: type, trackerUrl: "trackerUrl",
                error: error))
        compare(
            PeerErrorDetails.init,
            .init(
                peerId: "peerId", infoHash: "infoHash", streamType: type, trackerUrl: "trackerUrl",
                error: error))
        compare(
            PeerWarningDetails.init,
            .init(
                peerId: "peerId", infoHash: "infoHash", streamType: type, trackerUrl: "trackerUrl",
                warning: error))
        compare(
            ChunkDownloadedDetails.init,
            .init(
                bytesLength: 11, downloadSource: source, peerId: "peerId", streamType: type,
                infoHash: "infoHash"))
        compare(
            ChunkUploadedDetails.init,
            .init(bytesLength: 12, peerId: "peerId", streamType: type, infoHash: "infoHash"))
        compare(
            TrackerErrorDetails.init,
            .init(trackerUrl: "trackerUrl", infoHash: "infoHash", streamType: type, error: error))
        compare(
            TrackerWarningDetails.init,
            .init(trackerUrl: "trackerUrl", infoHash: "infoHash", streamType: type, warning: error))
        compare(
            StreamIdBuilderContext.init,
            .init(
                swarmId: "swarmId", runtimeId: "runtimeId", streamType: type,
                properties: properties, defaultStreamId: "defaultStreamId",
                index: KotlinInt(int: 13),
                manifest: .init(
                    url: "url", text: "text",
                    streams: [
                        .init(
                            runtimeId: "runtimeId", streamType: type,
                            defaultStreamId: "defaultStreamId", index: KotlinInt(int: 14),
                            properties: properties)
                    ])))
        compare(
            SegmentFilterContext.init,
            .init(
                streamType: type, runtimeId: "runtimeId", url: "url", byteRange: range,
                startTime: 15.5, endTime: 16.5,
                hls: .init(
                    discontinuity: type == .main, cueOut: "cueOut", cueOutCont: "cueOutCont",
                    cueIn: "cueIn"),
                dash: nil))
    }
    compare(SwarmIdContext.init, .init(manifestUrl: "manifestUrl", requestedUrl: "requestedUrl"))
    compare(
        P2PSegmentContext.init,
        .init(url: "url", byteRange: range, data: KotlinByteArray(size: 2)), except: "data")
    compare(
        { P2PMediaLoader.HttpRequestSetupContext($0, url: URL(fileURLWithPath: "/")) },
        P2PMediaLoaderKotlin.HttpRequestSetupContext(
            segmentUrl: "", segmentByteRange: range,
            requestByteRange: .init(start: 17, end: KotlinLong(longLong: 18))),
        except: "segmentURL")

    let player = Player()
    let adapter = KotlinAdapter(player)
    compare({ _ in player.playbackState() }, adapter.playbackState())
    let delay = P2PMediaLoaderKotlin.LiveDelay(
        delay: 19.5, segment: 20.5, playerBuffer: 21.5, maxLiveLatency: 22.5)
    adapter.setLiveDelay(delay: delay)
    compare({ _ in player.delay }, delay)
}

private final class Player: PlayerAdapter {
    var delay: P2PMediaLoader.LiveDelay?

    func playbackState() -> PlaybackState { PlaybackState(bufferAhead: 23.5, rate: 24.5) }

    func setLiveDelay(_ delay: P2PMediaLoader.LiveDelay) { self.delay = delay }
}

private func compare<Own, Kotlin: NSObject>(
    _ own: (Kotlin) -> Own, _ kotlin: Kotlin, except: String = ""
) {
    compareValues(own(kotlin), kotlin, "\(Own.self)", except: except)
}

/// Compares a value of the layer with the one of Kotlin; a struct, field by field.
func compareValues(_ own: Any, _ kotlin: Any?, _ name: String, except: String...) {
    let mirror = Mirror(reflecting: own)
    if mirror.displayStyle == .optional {
        check((mirror.children.isEmpty) == (kotlin == nil), "\(name) is there")
        if let value = mirror.children.first?.value { compareValues(value, kotlin, name) }
        return
    }
    switch (own, kotlin) {
    case (let own as String, let kotlin as String): check(own == kotlin, "\(name): \(own)")
    case (let own as NSNumber, let kotlin as NSNumber): check(own == kotlin, "\(name): \(own)")
    case (let own as [Any], let kotlin as [Any]):
        check(own.count == kotlin.count, name)
        for (own, kotlin) in zip(own, kotlin) { compareValues(own, kotlin, name) }
    case (_, let kotlin as NSObject) where mirror.displayStyle == .enum:
        check("\(own)" == kotlin.description.lowercased(), "\(name): \(own)")
    case (_, let kotlin as NSObject) where mirror.displayStyle == .struct:
        for case (let label?, let value) in mirror.children where !except.contains(label) {
            // `cause` of an EventError is in a list with one element.
            let isCause = label == "causes"
            let other = kotlin.value(forKey: isCause ? "cause" : label)
            compareValues(
                value, isCause ? other.map { [$0] } ?? [Any]() : other, "\(name).\(label)")
        }
    default: check(false, "\(name): \(own) and \(kotlin ?? "nil")")
    }
}
