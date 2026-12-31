# P2P Media Loader Native

**Beta.** Viewers of a video stream share its segments with each other, so your
servers and your CDN send less data. This library does it in native apps on Android,
Google TV, iOS and macOS. The viewers of your app also share with the viewers of your
web page that uses [P2P Media Loader](https://github.com/Novage/p2p-media-loader),
version 5 or later.

- **The playback does not depend on peers.** A segment that no peer can give in time
  comes from your server over HTTP.
- **You keep your player.** The library works with Media3 ExoPlayer, AVPlayer, and
  other players that play an HLS URL.
- **Your server does not change.** The library needs a tracker, through which viewers
  find each other. It uses public trackers by default.

| Platform           | Player                                   | Protocols | From version                              |
| ------------------ | ---------------------------------------- | --------- | ----------------------------------------- |
| Android, Google TV | [Media3 ExoPlayer](guides/media3.md)     | HLS, DASH | Android 7.0                               |
| Android, Google TV | [Other players](guides/other-players.md) | HLS       | Android 7.0                               |
| iOS, macOS, tvOS   | [AVPlayer](guides/avplayer.md)           | HLS       | iOS 15, macOS 12 (Apple silicon), tvOS 15 |
| iOS, macOS, tvOS   | [Other players](guides/other-players.md) | HLS       | The same                                  |

Live streams and VOD work.

## Android

Add the library to `build.gradle.kts` of your app:

```kotlin
dependencies {
    implementation("ua.com.novage:p2p-media-loader-media3:0.0.0-trial.1")
}
```

It is on Maven Central. Your app needs `compileSdk` 37 or later. An app in Kotlin
needs Kotlin 2.2 or later.

Let the library build the player:

```kotlin
class PlayerActivity : Activity() {
    private lateinit var engine: Media3P2PEngine
    private lateinit var player: ExoPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = Media3P2PEngine(Media3P2PEngineConfig(CoreConfig()))
        player = engine.buildPlayer(this)
        setContentView(PlayerView(this).also { it.player = player })

        player.setMediaItem(MediaItem.fromUri("https://example.com/master.m3u8"))
        player.prepare()
        player.play()
    }

    override fun onDestroy() {
        // The player first: it loads through the engine.
        player.release()
        engine.close()
        super.onDestroy()
    }
}
```

`PlayerView` is in `androidx.media3:media3-ui`. All Media3 modules of an app must have the
same version: the library has 1.11.1. More: [Media3](guides/media3.md).

## iOS and macOS

In Xcode, select File > Add Package Dependencies, and add
`https://github.com/Novage/p2p-media-loader-native`. Under "Dependency Rule", select "Exact
Version" and enter `0.0.0-trial.1`: Xcode does not offer a beta by itself.

Add this to the `Info.plist` of your app. The first key lets the player load from the
library inside your app. The second one is the text that the system shows before the
first connection to a viewer on the same network. A macOS app in the App Sandbox needs
[two entitlements](guides/avplayer.md#a-macos-app-in-the-app-sandbox) too.

```xml
<key>NSAppTransportSecurity</key>
<dict>
    <key>NSAllowsLocalNetworking</key>
    <true/>
</dict>
<key>NSLocalNetworkUsageDescription</key>
<string>The player gets parts of the video from viewers on the same network.</string>
```

Open the stream with the library, and give its local URL to the player:

```swift
import AVFoundation
import P2PMediaLoader

@MainActor
final class StreamPlayer {
    let player = AVPlayer()
    private let engine: ProxyP2PEngine

    init() throws {
        engine = try ProxyP2PEngine()
    }

    func play(_ url: URL) {
        let stream = engine.openStream(url, player: player)
        player.replaceCurrentItem(with: AVPlayerItem(url: stream.localURL))
        player.play()
    }

    func close() {
        // The player first: it loads through the engine.
        player.replaceCurrentItem(with: nil)
        engine.close()
    }
}
```

More: [AVPlayer](guides/avplayer.md).

## See it work

Play one stream on two devices, or in your app and in the
[web demo](https://novage.com.ua/p2p-media-loader/demo.html). Both must play the
same video quality. The event `OnChunkDownloaded` (`.chunkDownloaded` in Swift) says where each part of the video came
from: [Settings and events](guides/settings.md). When nothing comes from peers, read
[No P2P](guides/troubleshooting.md).

## Documentation

- [Media3](guides/media3.md)
- [AVPlayer](guides/avplayer.md)
- [Other players](guides/other-players.md)
- [Settings and events](guides/settings.md)
- [Playback in the background and on a TV](guides/background.md)
- [No P2P, and other problems](guides/troubleshooting.md)
- [From the old Android library](guides/migration.md)

Each class and each setting has a description, which Android Studio and Xcode show. The API
reference has them all:
[for Android, in Kotlin](https://novage.github.io/p2p-media-loader-native/docs/v0.0/), and
[for iOS, macOS and tvOS, in Swift](https://novage.github.io/p2p-media-loader-native/docs/v0.0/swift/documentation/p2pmedialoader/).

- [Known issues](KNOWN-ISSUES.md)
- [Scope](specs/scope.md): what the library does and does not do
- [Specs](specs/README.md): how it works inside, and why

## Support

Ask questions and report defects in the
[issues](https://github.com/Novage/p2p-media-loader-native/issues). To build the library
or to change it, read [CONTRIBUTING.md](CONTRIBUTING.md).

## License

[Apache License 2.0](LICENSE)

The library includes code of other projects, such as QuickJS and libdatachannel. Their
licences go into your app by themselves: on Android as the asset
`p2p-media-loader/licenses.txt`, on Apple platforms as `licenses.txt` in the framework,
`Bundle(identifier: "com.novage.p2pml")`. Show this text where your app shows its licences.
