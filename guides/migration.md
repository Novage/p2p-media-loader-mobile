# From the old Android library

The old library is on JitPack as `com.github.Novage:p2p-media-loader-mobile`, with the
class `P2PMediaLoader`. Its last version is `v0.1.0`, and it stays there. This page shows how to move an app to the new one. The new library
is a new design with another API, so change all of it in one step.

**What you get:** DASH, live streams with a stable place behind the live edge, P2P in the
background, Google TV and Apple platforms. The library does not use a `WebView`, and no
port number is necessary.

**The two versions do not share segments with each other,** because the protocol between
the viewers is another one. The new library shares with P2P Media Loader 5 on the web. While
your viewers move to the new version of your app, there is less P2P.

## 1. The dependency

Remove the old one, and JitPack if nothing else uses it. Add the new one from Maven Central:

```kotlin
dependencies {
    implementation("ua.com.novage:p2p-media-loader-media3:0.0.0-trial.2")
}
```

## 2. The player

Before:

```kotlin
lateinit var p2pml: P2PMediaLoader
val exoPlayer = ExoPlayer.Builder(context).build()
p2pml = P2PMediaLoader(
    onP2PReadyCallback = {
        exoPlayer.setMediaItem(MediaItem.fromUri(p2pml.getManifestUrl(url)))
        exoPlayer.prepare()
    },
    onP2PReadyErrorCallback = { error -> },
    coreConfigJson = "{\"swarmId\":\"movie-42\"}",
    serverPort = 8081,
)
p2pml.start(context, exoPlayer)
```

Now:

```kotlin
val config = CoreConfig().apply { swarmId = "movie-42" }
val engine = Media3P2PEngine(Media3P2PEngineConfig(config))
val exoPlayer = engine.buildPlayer(context)
exoPlayer.setMediaItem(MediaItem.fromUri(url))
exoPlayer.prepare()
```

One `swarmId` is for an engine that plays one content. For more, use
[`swarmIdFunction`](settings.md#who-shares-with-whom).

There is no wait and no callback: the player can start at once. It plays the public URL of
the stream.

## 3. What replaces what

| Old                                                            | New                                                                                   |
| -------------------------------------------------------------- | ------------------------------------------------------------------------------------- |
| `P2PMediaLoader`                                               | `Media3P2PEngine`                                                                     |
| `start(context, exoPlayer)`                                    | `buildPlayer(context)`, or `getPartsForExoPlayer` and `bindPlayer`                    |
| `start(context, getPlaybackInfo)`                              | `ProxyP2PEngine` with a `PlayerAdapter`: [Other players](other-players.md)            |
| `getManifestUrl(url)`                                          | Not necessary. For another player: `ProxyP2PEngine.openStream(url, adapter).localUrl` |
| `coreConfigJson`                                               | `CoreConfig`, with almost the same names                                              |
| `applyDynamicConfig("{…}")`                                    | `applyDynamicConfig(DynamicMedia3P2PEngineConfig(DynamicCoreConfig()))`               |
| `serverPort`                                                   | Not necessary                                                                         |
| `onP2PReadyCallback`, `onP2PReadyErrorCallback`                | Not necessary. Without P2P, the stream plays over HTTP                                |
| `CoreEventMap.OnSegmentLoaded`                                 | `CoreEvent.OnSegmentLoaded`                                                           |
| `downloadSource == "p2p"`                                      | `downloadSource == DownloadSource.P2P`                                                |
| `SegmentLoadDetails.segmentUrl`                                | `segment.url`                                                                         |
| `error` as a text, `JsError`                                   | `EventError`                                                                          |
| `stop()`                                                       | `close()`, after `exoPlayer.release()`                                                |
| `customEngineImplementationPath`, `customJavaScriptInterfaces` | They do not exist: write the settings and functions in Kotlin                         |

## 4. What to remove

- **The `network_security_config` for `127.0.0.1`,** if you use `Media3P2PEngine`. The local
  server needs it, and Media3 does not use the local server.
- **P2P off in `onStop` and on in `onRestart`,** if your app stops the player there. The engine
  then leaves the swarm by itself. If your app only pauses the player, keep it: a paused
  player still downloads and uploads. To keep the playback in the background, read
  [Background](background.md).

## Settings with another meaning

The names in `CoreConfig` are those of the web library. The old library had version 2 of
it, and some settings changed since then. `highDemandTimeWindow` is now
`urgentBufferThreshold`, with another meaning: do not copy its value, and leave the default.
Read the comment of each setting that your app sets. For most apps, `announceTrackers` and
`swarmId` are enough.
