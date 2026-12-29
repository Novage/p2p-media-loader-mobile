# Other players

`ProxyP2PEngine` gives P2P to a player that plays an HLS URL. It runs a small HTTP server
inside your app, and the player plays the stream from there. It works on Android, iOS,
macOS and tvOS. A DASH stream plays through it too, but without P2P.

For Media3, use [`Media3P2PEngine`](media3.md): it needs less work and also does DASH. For
AVPlayer, the adapter is ready: [AVPlayer](avplayer.md).

On Android, add this module:

```kotlin
dependencies {
    implementation("ua.com.novage:p2p-media-loader-proxy:1.0.0-beta.1")
}
```

## 1. Allow HTTP to 127.0.0.1 on Android

The local URL is `http`, which Android blocks by default. Make
`res/xml/network_security_config.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">127.0.0.1</domain>
    </domain-config>
</network-security-config>
```

Name it in `AndroidManifest.xml`:

```xml
<application android:networkSecurityConfig="@xml/network_security_config">
```

On Apple platforms, use the [keys of the AVPlayer guide](avplayer.md#infoplist).

## 2. Write an adapter

The adapter tells the library what your player does. The library asks once a second, on
the thread that called `openStream`:

```kotlin
class MyPlayerAdapter(private val player: MyPlayer) : PlayerAdapter {
    override fun playbackState() =
        PlaybackState(
            // Seconds that the player has loaded after its position.
            bufferAhead = player.bufferedSeconds,
            // 0 when the player is paused or stopped.
            rate = if (player.isPlaying) player.speed else 0.0,
        )

    // Only for live streams, and only when your player has these settings.
    override fun setLiveDelay(delay: LiveDelay) {
        player.setLiveOffset(delay.delay)
        player.setMaxBuffer(delay.playerBuffer)
    }
}
```

**Give the real buffer.** With `bufferAhead` 0, the library takes every segment as urgent
and loads it over HTTP at once. The video plays, but there is almost no P2P.

In Swift, the adapter needs both functions. Leave `setLiveDelay` empty when your player
has no such settings:

```swift
final class MyPlayerAdapter: PlayerAdapter {
    private let player: MyPlayer

    init(player: MyPlayer) {
        self.player = player
    }

    func playbackState() -> PlaybackState {
        PlaybackState(
            bufferAhead: player.bufferedSeconds, rate: player.isPlaying ? player.speed : 0)
    }

    func setLiveDelay(delay: LiveDelay) {}
}
```

The library calls the adapter on the thread that opened the stream. If your player belongs to
the main actor, and the main actor is not the default of your project, write
`@MainActor final class MyPlayerAdapter: @preconcurrency PlayerAdapter`.

## 3. Open the stream

```kotlin
val engine = ProxyP2PEngine(ProxyP2PEngineConfig(CoreConfig()))
val stream = engine.openStream(manifestUrl, MyPlayerAdapter(player))
player.play(stream.localUrl)
```

- Call `openStream` on the main thread. On Android, another thread with a `Looper` works
  too.
- An engine has one open stream. The next `openStream` closes the one before it.
- At the end, stop the player first, and then call `engine.close()`.
- When P2P is not possible, `localUrl` is the URL that you gave, and the stream plays
  without P2P.

## 4. Tokens and events

**Give tokens, headers and cookies to the library,** with `httpRequestSetup`:
[Tokens and headers](settings.md#tokens-and-headers). What you set in the player is not enough:

- **Cookies** of the player do not reach your server. On Apple platforms, its `Authorization`
  header does not either. A stream that needs them does not play.
- **Other headers,** and `Authorization` on Android, reach your server, but not with the
  requests that the library makes for P2P. The stream plays, but without P2P.

When `localUrl` is the URL that you gave, `httpRequestSetup` is not used. Then give the token
to the player.

The events and the statistics are the same for each engine:
[Events](settings.md#events-and-statistics).

## What your player must do

- **It runs in your app,** and on Android in the same process. The server does not answer
  other apps.
- **It follows redirects,** and resolves the relative URLs of a playlist from the new URL.
- **It plays without HLS delta updates.** On a live stream that offers them
  (`CAN-SKIP-UNTIL` in the playlist), peers can get wrong segments from each other. Switch them
  off on your server, or set `isP2PDisabled`.
- **It waits for the first byte of a segment.** The library sends a segment when it has all
  of it. Set a read timeout of 30 s or more where your player has this setting, because 8 s
  can be too short on a slow network.

VLC (libVLC 3.0) and ffmpeg play through the server on macOS, and ExoPlayer on Android. We
did not test other players.
