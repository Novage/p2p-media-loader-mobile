# ``P2PMediaLoader``

Viewers of a video stream share its segments with each other, so your servers and your CDN send
less data.

## Overview

The library runs a small HTTP server in the app. Your player gets its URL in place of the URL of
the stream:

```swift
import AVFoundation
import P2PMediaLoader

@MainActor
final class Playback {
    let player = AVPlayer()
    private let engine: ProxyP2PEngine

    init() throws {
        var config = CoreConfig()
        config.announceTrackers = ["wss://tracker.example.com"]
        engine = try ProxyP2PEngine(config: config)
    }

    func play(_ url: URL) {
        let stream = engine.openStream(url, player: player)
        player.replaceCurrentItem(with: AVPlayerItem(url: stream.localURL))
        player.play()
    }
}
```

It plays HLS on iOS, tvOS and macOS. How to install it, the settings of your app, and how to test it
are in the
[AVPlayer guide](https://github.com/Novage/p2p-media-loader-native/blob/v0.0.0-trial.2/guides/avplayer.md).
More guides:

- [Other players](https://github.com/Novage/p2p-media-loader-native/blob/v0.0.0-trial.2/guides/other-players.md)
- [Settings and events](https://github.com/Novage/p2p-media-loader-native/blob/v0.0.0-trial.2/guides/settings.md)
- [Playback in the background and on a TV](https://github.com/Novage/p2p-media-loader-native/blob/v0.0.0-trial.2/guides/background.md)
- [No P2P, and other problems](https://github.com/Novage/p2p-media-loader-native/blob/v0.0.0-trial.2/guides/troubleshooting.md)

## Topics

### Playback

- ``ProxyP2PEngine``
- ``ProxyStream``

### Settings

- ``CoreConfig``
- ``StreamConfig``
- ``DynamicStreamConfig``
- ``DynamicCoreConfig``
- ``RtcConfig``
- ``IceServer``
- ``ConfigError``

### Functions of the settings

- ``HttpRequestSetup``
- ``HttpRequestSetupContext``
- ``HttpRequest``
- ``P2PSegmentValidator``
- ``P2PSegmentContext``
- ``SwarmIdFunction``
- ``SwarmIdContext``
- ``StreamIdBuilder``
- ``StreamIdBuilderContext``
- ``ManifestInfo``
- ``ManifestStreamInfo``
- ``SegmentFilter``
- ``SegmentFilterContext``
- ``HlsSegmentMarkers``

### Events

- ``CoreEvent``
- ``EventListener``
- ``EventError``
- ``ChunkDownloadedDetails``
- ``ChunkUploadedDetails``
- ``PeerDetails``
- ``PeerConnectErrorDetails``
- ``PeerErrorDetails``
- ``PeerWarningDetails``
- ``SegmentStartDetails``
- ``SegmentLoadDetails``
- ``SegmentErrorDetails``
- ``SegmentAbortDetails``
- ``SegmentRegistryMissDetails``
- ``StreamAddedDetails``
- ``StreamRegistrationErrorDetails``
- ``TrackerErrorDetails``
- ``TrackerWarningDetails``

### Streams and segments

- ``P2PStream``
- ``StreamType``
- ``StreamProperties``
- ``Segment``
- ``DownloadSource``
- ``ByteRange``
- ``RequestByteRange``

### Other players

- ``PlayerAdapter``
- ``PlaybackState``
- ``LiveDelay``
