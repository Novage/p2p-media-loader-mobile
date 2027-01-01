# AVPlayer

AVPlayer does not let an app load the segments of a stream. So the library runs a small
HTTP server inside your app, and AVPlayer plays the stream from there. This works for HLS
on iOS, macOS and tvOS. AVPlayer does not play DASH.

The [main page](../README.md) has the installation and a complete example. The names:

- **`ProxyP2PEngine`** has the settings, the events and the peers. Make one for each
  player, and use it for all the streams of that player.
- **`ProxyStream`** is one open stream. Its `localURL` is what AVPlayer plays.

## Info.plist

| Key                                                  | Why                                                                                                                                                      |
| ---------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `NSAppTransportSecurity` > `NSAllowsLocalNetworking` | The local URL is `http`.                                                                                                                                 |
| `NSLocalNetworkUsageDescription`                     | iOS and macOS ask the user before the first connection to a peer on the same network, and show this text. When the user refuses, other peers still work. |
| `UIBackgroundModes` with `audio`                     | Only for playback with the screen locked or in the background: [Background](background.md).                                                              |

### A macOS app in the App Sandbox

Xcode puts a new macOS app in the App Sandbox. Under "Signing & Capabilities" > "App
Sandbox", select "Incoming Connections (Server)" and "Outgoing Connections (Client)". Without
the first one, the local server cannot start, and the stream plays without P2P.

### No code for Intel

The library has no code for Macs with Intel, and none for a simulator on them. A build for all
architectures fails with "Undefined symbols for architecture x86_64". In the build settings of your
app:

- **For macOS,** set "Architectures" (`ARCHS`) to `arm64`. A Release build needs it.
- **For the iOS and tvOS simulators,** add `x86_64` to "Excluded Architectures"
  (`EXCLUDED_ARCHS`). A build for "Any iOS Simulator Device" needs it, such as on a CI server. In
  Xcode, a Debug build for one simulator works without it.

### Your own server

When your own server uses `http`, allow its host too. `NSAllowsArbitraryLoadsForMedia` is
not enough, because the library loads the stream, and not AVPlayer.

## Open, change and close a stream

```swift
let stream = engine.openStream(url, player: player)
player.replaceCurrentItem(with: AVPlayerItem(url: stream.localURL))
```

- **Keep the engine while the player plays,** such as in a property. An engine that the app
  drops closes itself, and the playback stops.
- **`openStream` belongs to the main actor,** as AVPlayer does.
- **For the next stream,** call `openStream` again and give the new local URL to the
  player. The stream before it closes, so call it only when the next stream starts to play.
  The engine cannot load the next stream ahead: an item that `AVQueuePlayer` loads ahead from
  the original URL plays without P2P.
- **At the end,** stop the player first, and then call `engine.close()`. A closed engine
  cannot open a stream.
- **Do not keep the local URL and do not log it.** It is another one each time, and it
  contains a secret that keeps other apps out. An error of AVPlayer can have this URL in
  its text.
- **When P2P is not possible,** `localURL` is the URL that you gave. The stream then plays
  without P2P. For a stream that needs a token, read [Tokens and headers](#tokens-and-headers).

## Settings

A setting that you do not set is `nil`, and the library uses its default:

```swift
var config = CoreConfig()
config.announceTrackers = ["wss://tracker.example.com"]
config.p2pMaxPeers = 30
config.isP2PUploadDisabled = isOnCellular
let engine = try ProxyP2PEngine(config: config)
```

The engine throws a `ConfigError` for a wrong setting, such as a number that is not finite.

[Settings and events](settings.md) has the settings that most apps need.

## Events

```swift
engine.on(.chunkDownloaded) { [weak self] chunk in
    self?.count(chunk.bytesLength, isFromPeer: chunk.downloadSource == .p2p)
}
```

- **The function runs on the main actor,** so it can change the UI. Some events come often:
  do little work for each one.
- **Write `[weak self]`** when `self` owns the engine. The engine holds the function until
  `close()`, and an engine that is held does not close itself.
- **To stop one function,** keep what `on` returns, and call its `cancel()`.

## Live streams

The library places the player some segments behind the live edge, so that peers have
time to share the new segments. It sets `configuredTimeOffsetFromLive` and
`preferredForwardBufferDuration` of the item. A value that your app sets before stays.

**A seek must stay inside `seekableTimeRanges` of the item.** AVPlayer ends this range at
the place that the library sets, and not at the live edge. After a seek past the end of the
range, the picture stands still. A button that skips forward needs this limit:

```swift
func skipForward(_ seconds: Double) {
    guard let end = player.currentItem?.seekableTimeRanges.last?.timeRangeValue.end else { return }
    let target = player.currentTime() + CMTime(seconds: seconds, preferredTimescale: 600)
    player.seek(to: min(target, end))
}
```

## Tokens and headers

Give your headers to the library with `httpRequestSetup`, and not to AVPlayer:
[Settings](settings.md#tokens-and-headers). The library does not send an `Authorization`
header or a cookie of AVPlayer to your server. A key or subtitles with an absolute URL do not
go through the library: if they need a token, use a relative URL or a signed URL.

**This does not work when P2P is not possible,** such as in a network with a proxy that takes
also the requests to `127.0.0.1`. Then `localURL` is your own URL, and AVPlayer loads the
stream itself. For this case, use a signed URL, or compare the two and give the headers to
AVPlayer:

```swift
let stream = engine.openStream(url, player: player)
if stream.localURL == url {
    // The server of the library does not run: AVPlayer needs the token itself.
}
```

## FairPlay

Peers share the encrypted segments. The licence comes from your server, as without the
library: the library does not touch `skd://` URLs. **This is not tested with a FairPlay
stream:** test yours before you ship it.

## App Store

The App Store asks if your app has encryption that is not a part of the system. The library
has: it encrypts the connections to peers with its own copy of Mbed TLS.
