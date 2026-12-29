# Settings and events

The settings are in `CoreConfig`, which is the same for each engine. A setting that you do
not set has its default, and the defaults are good for most apps. The comment of each
setting in the code says its unit, its default and its effect.

```kotlin
val config = CoreConfig().apply {
    announceTrackers = listOf("wss://tracker.example.com")
    swarmId = "movie-42"
}
val engine = Media3P2PEngine(Media3P2PEngineConfig(config))
```

```swift
let config = CoreConfig()
config.announceTrackers = ["wss://tracker.example.com"]
config.swarmId = "movie-42"
let engine = try ProxyP2PEngine(config: ProxyP2PEngineConfig(core: config))
```

## Trackers

A tracker tells the viewers of a stream about each other. It does not get the video. The
default is a list of public trackers, which are good for tests and for small audiences.
**Run your own tracker in production.** The web library's page names
[trackers that you can run](https://github.com/Novage/p2p-media-loader#key-features).

The app and the web page must use one tracker in common, or their viewers do not meet.

## Who shares with whom

Viewers share segments when these are the same:

1. **The name of the content.** By default, it is the URL of the playlist or the MPD that
   your app plays, without the part after `?`. A token in the query thus makes no
   difference. A token in the path, or another host for each region, does. **When only the
   query says which video it is** (`live?id=5` and `live?id=6`), the name is the same for all:
   set it yourself.
2. **The stream:** the video quality, or the audio track.
3. **A tracker.**

When the URLs of your viewers differ, set the name yourself, in the app and in the web
page. Use an ID that belongs to this content only: with one name for two contents, viewers
get segments of the wrong video.

- `swarmId` is one name for all that the engine plays. Use it only when an engine plays one
  content: with two, their segments mix.
- `swarmIdFunction` gives a name for each content, for an engine that plays more than one.

```kotlin
val config = CoreConfig().apply {
    // https://example.com/<token>/movies/42/master.m3u8 -> movies/42/master.m3u8
    swarmIdFunction = SwarmIdFunction { it.manifestUrl.substringAfter("example.com/").substringAfter("/") }
}
```

When the query says which video it is, read this value, and no other, from `requestedUrl`:
`manifestUrl` has no query. Keep `manifestUrl` in the name: then a URL without this value, or
with another path, does not get the name of another video.

```kotlin
val config = CoreConfig().apply {
    // https://example.com/live.m3u8?id=5&token=abc -> https://example.com/live.m3u8?id=5
    swarmIdFunction = SwarmIdFunction { source ->
        val id = Uri.parse(source.requestedUrl).getQueryParameter("id")
        if (id == null) source.manifestUrl else "${source.manifestUrl}?id=$id"
    }
}
```

The functions of the settings must be fast, and must not wait for the engine.

## Tokens and headers

`httpRequestSetup` changes the requests that the library sends to your server. It runs
before each request, on background threads:

```kotlin
class TokenSetup(private val tokens: TokenStore) : HttpRequestSetup {
    override fun setUp(context: HttpRequestSetupContext): HttpRequest? {
        // A redirect can lead to another host: do not give it the token.
        if (!context.segmentUrl.startsWith("https://cdn.example.com/")) return null
        return HttpRequest(
            context.segmentUrl,
            mapOf("Authorization" to "Bearer ${tokens.current}"),
        )
    }
}

val config = CoreConfig().apply { httpRequestSetup = TokenSetup(tokens) }
```

```swift
nonisolated final class TokenSetup: HttpRequestSetup, @unchecked Sendable {
    private let tokens: TokenStore

    init(tokens: TokenStore) {
        self.tokens = tokens
    }

    func setUp(context: HttpRequestSetupContext) -> HttpRequest? {
        // A redirect can lead to another host: do not give it the token.
        guard context.segmentUrl.hasPrefix("https://cdn.example.com/") else { return nil }
        return HttpRequest(
            url: context.segmentUrl, headers: ["Authorization": "Bearer \(tokens.current)"])
    }
}
```

- **Put a secret only in `Authorization` or `Cookie`** when your server can redirect to another
  host. After a redirect of a segment, the library does not call the function again. It removes
  these two headers, and sends all others to the new host.
- **In Swift, write `nonisolated`** at a class for the settings, such as an
  `HttpRequestSetup`, a `SwarmIdFunction` or a `SegmentFilter`. The library calls it on threads
  of its own. In a project whose default is the main actor, the app crashes at the first call
  without it.
- **Give the library one object,** which reads the token that changes. Do not make a new
  object for each token: each one stays in memory until the engine closes.
- **With Media3,** it applies to the segments that have P2P. Your `upstream` has the
  headers for the rest: [Media3](media3.md#tokens-headers-and-caches).
- **With the local server** (AVPlayer and other players), it applies to playlists and
  segments, and to all other relative URLs of a playlist. The player itself loads a key,
  an initialization segment or subtitles with an absolute URL. If these need a token, use a
  relative URL in the playlist, or a signed URL. On Android, you can also give the token to the
  player. Do not give an `Authorization` header to AVPlayer: it needs this header for the local
  server, and the stream can stop.
- **Set it on `CoreConfig` itself.** A function in `mainStream` or `secondaryStream` gets the
  segments only, and a playlist then goes out without the token.

## Change a setting during the playback

An app can switch the upload off on a mobile network:

```kotlin
val changes = DynamicCoreConfig().apply { isP2PUploadDisabled = true }
engine.applyDynamicConfig(DynamicMedia3P2PEngineConfig(changes))
```

```swift
let changes = DynamicCoreConfig()
changes.isP2PUploadDisabled = true
try engine.applyDynamicConfig(config: DynamicProxyP2PEngineConfig(core: changes))
```

`isP2PDisabled` switches off the download from peers too. Trackers and names of content
cannot change: for these, make a new engine.

## Memory and data

| Setting                     | Default                                          | Change it when                                                               |
| --------------------------- | ------------------------------------------------ | ---------------------------------------------------------------------------- |
| `segmentMemoryStorageLimit` | A tenth of the device's memory, 1024 MiB at most | Your app needs the memory. Less memory gives less P2P in VOD.                |
| `p2pDownloadTimeWindow`     | 6000 seconds                                     | Viewers of VOD pay for data: a smaller value loads less that nobody watches. |
| `isP2PUploadDisabled`       | `false`                                          | The device must not upload, such as on a mobile network.                     |

## Events and statistics

This counts where the video comes from:

```kotlin
class P2PStatistics {
    val fromServer = AtomicLong()
    val fromPeers = AtomicLong()
    val toPeers = AtomicLong()

    fun listenTo(engine: Media3P2PEngine) {
        engine.addEventListener(CoreEvent.OnChunkDownloaded) { chunk ->
            when (chunk.downloadSource) {
                DownloadSource.HTTP -> fromServer.addAndGet(chunk.bytesLength)
                DownloadSource.P2P -> fromPeers.addAndGet(chunk.bytesLength)
            }
        }
        engine.addEventListener(CoreEvent.OnChunkUploaded) { toPeers.addAndGet(it.bytesLength) }
    }
}
```

In Swift, an event is an object such as `CoreEventOnChunkDownloaded.shared`:
[AVPlayer](avplayer.md#events).

The listeners run on a background thread, one after another. Go to the main thread before
you change the UI. The errors in the events are for your logs: the library handles them,
and the playback goes on.

| Event                       | It comes when                                               |
| --------------------------- | ----------------------------------------------------------- |
| `OnChunkDownloaded`         | A part of a segment arrived, from a peer or over HTTP       |
| `OnChunkUploaded`           | A part of a segment went to a peer                          |
| `OnPeerConnect`             | A connection to a peer opened                               |
| `OnPeerClose`               | A connection to a peer closed                               |
| `OnPeerConnectError`        | A connection to a peer did not open                         |
| `OnPeerError`               | An open connection to a peer failed                         |
| `OnPeerWarning`             | A download from a peer timed out                            |
| `OnSegmentStart`            | The download of a segment started                           |
| `OnSegmentLoaded`           | A segment is complete                                       |
| `OnSegmentError`            | A try to download a segment failed                          |
| `OnSegmentAbort`            | The library stopped a download, such as after a seek        |
| `OnStreamAdded`             | The library read a stream, such as a quality, in a manifest |
| `OnStreamRegistrationError` | A stream has no P2P, because a function of your app failed  |
| `OnSegmentRegistryMiss`     | The player requested a URL that is not a known segment      |
| `OnTrackerError`            | A request to a tracker failed                               |
| `OnTrackerWarning`          | A tracker sent a warning                                    |

## For users of the web library

The settings and the events have the names and the meanings of
[P2P Media Loader](https://github.com/Novage/p2p-media-loader) for the web, with these
differences:

| Web                                                                       | Here                                                                   |
| ------------------------------------------------------------------------- | ---------------------------------------------------------------------- |
| `swarmId` as a function                                                   | `swarmIdFunction`                                                      |
| Event `"onChunkDownloaded"`                                               | `CoreEvent.OnChunkDownloaded`                                          |
| Arguments of `onChunkDownloaded`, `onChunkUploaded`                       | One object: `ChunkDownloadedDetails`, `ChunkUploadedDetails`           |
| `httpRequestSetup` gives a `Request`                                      | It gives an `HttpRequest`. The library adds the `Range` header itself. |
| `rtcConfig: RTCConfiguration`                                             | `RtcConfig`, with the ICE servers only                                 |
| `segmentMemoryStorageLimit`                                               | Its default depends on the memory of the device                        |
| `customSegmentStorageFactory`, `validateHTTPSegment`, `p2pMaxSegmentSize` | Not available                                                          |
| `HlsJsP2PEngine` and the engines of other players                         | `Media3P2PEngine`, `ProxyP2PEngine`                                    |
