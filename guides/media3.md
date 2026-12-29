# Media3

`Media3P2PEngine` gives P2P to a Media3 `ExoPlayer`, for HLS and DASH, on phones,
tablets and Google TV. The [main page](../README.md) has a complete example. This page
says what to do when your app needs more than that.

```kotlin
val engine = Media3P2PEngine(Media3P2PEngineConfig(CoreConfig()))
val player = engine.buildPlayer(context)
```

- One engine has one player. Make both together, and end both together.
- Release the player before you call `engine.close()`, because it loads through the
  engine.
- `buildPlayer` takes your own `ExoPlayer.Builder` as its second argument, such as for
  audio focus.

## Which items have P2P

HLS and DASH items have P2P. Every other item, such as an MP4 file, plays as in Media3.

Media3 finds the type of an item from its URL. When the URL does not show the type, set
it, or the item does not play:

```kotlin
val item = MediaItem.Builder()
    .setUri("https://example.com/live?id=5")
    .setMimeType(MimeTypes.APPLICATION_M3U8) // DASH: MimeTypes.APPLICATION_MPD
    .build()
```

## More than one item

You can give the player a playlist, or a new item at any time. The item that plays has
P2P. Media3 loads the start of the next item ahead of time, and this part comes over
HTTP.

By default, the URL of the item without its query (the part after `?`) is the name under
which its viewers find each other. When only the query says which video it is, such as
`live?id=5`, set a name yourself. If you set `CoreConfig.swarmId`, all items get the same
name, and their segments mix. Use `swarmIdFunction` in its place:

```kotlin
// Each item needs a mediaId, which MediaItem.fromUri does not set.
val idsByUrl = items.associate { it.localConfiguration!!.uri.toString() to it.mediaId }
val config = CoreConfig().apply {
    swarmIdFunction = SwarmIdFunction { idsByUrl[it.requestedUrl] ?: it.manifestUrl }
}
```

For the most P2P, do not preload items. A preload loads everything over HTTP.

## Tokens, headers and caches

Two parts load the stream:

- **The library** loads the segments that have P2P. Give it your headers and signed URLs
  with `httpRequestSetup`: [Settings](settings.md#tokens-and-headers).
- **`upstream`,** the third argument of `buildPlayer`, loads all the rest: playlists,
  keys, and segments without P2P. It is a `DataSource.Factory` of Media3.

An app that needs a token gives it to both. Look at the host first: a playlist
can name segments on another host, which must not get the token.

```kotlin
// Reads the token at each request, because a token can change during the playback.
fun headers() = mapOf("Authorization" to "Bearer ${tokens.current}")

val upstream = ResolvingDataSource.Factory(DefaultDataSource.Factory(context)) { spec ->
    if (spec.uri.host == "cdn.example.com") spec.withAdditionalHeaders(headers()) else spec
}
val config = CoreConfig().apply {
    httpRequestSetup = HttpRequestSetup { request ->
        if (request.segmentUrl.startsWith("https://cdn.example.com/")) {
            HttpRequest(request.segmentUrl, headers())
        } else {
            null
        }
    }
}
val engine = Media3P2PEngine(Media3P2PEngineConfig(config))
val player = engine.buildPlayer(context, ExoPlayer.Builder(context), upstream)
```

Both functions run on background threads. Do not put a token in
`setDefaultRequestProperties` of `DefaultHttpDataSource.Factory`: it goes to every host.

`ResolvingDataSource`, and the load control and the error policy below, are in the part of
Media3 that can still change. Write `@OptIn(UnstableApi::class)`, with the `OptIn` of
`androidx.annotation`, at your function or class.

A cache in `upstream` (`CacheDataSource`) does not see the segments that have P2P.

## DRM

The library shares encrypted segments as they are. The licences and the keys always come
from your server. Set the DRM configuration of the `MediaItem` as you do without the
library. **This is not tested with a DRM stream:** test yours before you ship it.

## A player that you build

`buildPlayer` sets its own media source factory, load control and bandwidth meter on the
player. When your app has one of these, take the parts of the engine and build the player
yourself:

```kotlin
val parts = engine.getPartsForExoPlayer(context, loadControl = myLoadControl)
parts.mediaSourceFactory.setLoadErrorHandlingPolicy(myErrorPolicy)

val player = parts.applyTo(ExoPlayer.Builder(context)).build()
engine.bindPlayer(player)
```

- The engine puts its own work on top of your load control and your bandwidth meter.
- Call `bindPlayer` before `player.prepare()`. Without it, there is no P2P.
- A player that exists already cannot get the parts.

## Live streams

The engine places the player some segments behind the live edge. Peers need this time to
share the new segments. The engine also:

- moves the player back to this place when it falls too far behind, such as after a long
  pause
- starts the player again after `ERROR_CODE_BEHIND_LIVE_WINDOW`. Your listeners still get
  the error, but your app does not need to do anything

When you need another delay, set the target offset of the item
(`MediaItem.LiveConfiguration`). The engine then leaves the place to Media3. A shorter
delay gives less P2P.

## Google TV

The library needs nothing special on a TV. Your app does what each TV app does: the entry
in the launcher, the control with a remote, and a pause when the viewer leaves the app.

## What does not work

- **Ads** through Media3's ads loader, on all items.
- **Subtitles in files of their own and clipping** (`setSubtitleConfigurations`,
  `setClippingConfiguration`), on HLS and DASH items. Subtitles in the stream work.
- **CMCD in the query of the URL:** a DASH stream with `SegmentBase` plays without P2P. The
  `requestedUrl` of a `swarmIdFunction` can also have a `CMCD` parameter, and a comparison of
  the whole URL then fails. CMCD in headers, the default of Media3, has no such problem.
- **Live HLS with delta updates** (`CAN-SKIP-UNTIL` in the playlist): peers can get wrong
  segments from each other. Switch the delta updates off on your server, or set
  `isP2PDisabled`.

The [known issues](../KNOWN-ISSUES.md) have the details.
