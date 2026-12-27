# To do

Work that is not started, and what must be decided first. Finished work removes
its entry. A defect, or a gap between the code and a spec, goes in
[KNOWN-ISSUES.md](KNOWN-ISSUES.md).

## Before v1

### Media3

#### Let an app build the player with the engine's parts

`Media3P2PEngine.buildPlayer` takes the app's `ExoPlayer.Builder` and builds
the player. That is the simple way, and it stays the main one. Some apps
cannot use it, or lose settings of their own:

- **The app does not build the player itself.** Media3's
  `DefaultPreloadManager` or a player library builds it.
- **The app has settings of its own for a part that the engine replaces.** The
  engine sets the media source factory, the load control and the bandwidth
  meter on the builder. The app's own three are lost with no error. The app
  also cannot reach the engine's media source factory, so it cannot set a DRM
  session manager provider, a retry policy (`LoadErrorHandlingPolicy`) or CMCD
  on it.

**To do:** give the three parts as one object, and bind the engine to a player
that the app built, as `getConfigForHlsJs()` and `bindHls()` do in the web
library:

```kotlin
val parts = engine.getPartsForExoPlayer(context, upstream, myLoadControl, myMeter)
val player = parts.applyTo(ExoPlayer.Builder(context)).build()
engine.bindPlayer(player)
```

- `applyTo` sets all three parts, so an app does not forget one.
- The parts are also fields of the object, for code that sets them itself,
  such as a player library with setters of its own.
- The engine's load control and bandwidth meter work on top of the app's, as
  they do on Media3's defaults now.
- `buildPlayer` stays, and is these three steps, so there is one
  implementation.
- The documentation says that an app which leaves a part out gets less P2P or
  a wrong choice of quality, with no error.

**Not included:** a player that is already built. ExoPlayer fixes its load
control and its bandwidth meter at `build()`, so such a player would play with
P2P, but with no limit of its live buffer and with a wrong bandwidth.

#### Play items that are not HLS or DASH

The engine's media source factory makes HLS and DASH sources only. An item of
another type, such as an MP4 trailer in a playlist of HLS items, fails.

**To do:** make the source of such an item with Media3's
`DefaultMediaSourceFactory`, over the app's `upstream`. The item then plays
without P2P.

**Not included:** side-loaded subtitles, clipping and ads of an HLS or a DASH
item, which `DefaultMediaSourceFactory` also adds (KNOWN-ISSUES.md,
"`Media3P2PEngine` makes HLS and DASH sources only").

### Check AVPlayer with the local server

The design of the local server ([specs/local-server.md](specs/local-server.md))
expects these things of AVPlayer. On macOS 27 they are tested, with the local
server and a live stream that has separate audio. On an iPhone none of them is:

- **Bandwidth.** It counts from the headers of a response. With an origin of
  10 Mbit/s it measured 7.6 Mbit/s, and with one of 2.4 Mbit/s it measured 2.4 and
  changed to the lower quality with no stall.
- **Redirects.** It follows one from a local port to another, and resolves the
  relative URLs of a playlist against the new one.
- **Segments.** It plays a segment whose response has no length, waits 90 s or
  more for the first byte without a new request, and loads one segment of each
  type at a time.
- **A segment that breaks off.** It does not request the rest (KNOWN-ISSUES.md).
- **URLs.** It asks for a playlist with the URL of the master, and an escaped URL
  stays as it is.
- **Live delay.** An offset that is set during the playback moves the player with
  no seek and no stall.
- **AirPlay video.** With the local URL, the Mac loads the segments and passes them
  to the TV, and P2P works in both directions. With the public URL of the origin,
  the TV loads the stream itself, and the Mac loads almost nothing. The position
  starts near 0 again when AirPlay starts. If an iPhone does not pass on a local
  URL, the app needs the real one while `isExternalPlaybackActive` is true, with no
  P2P.

**Not tested on any platform: content steering.** What AVPlayer does when a
steering server names a new host.

**How the server knows the app's own player on iOS** is chosen with these checks
("Who can use the ports" in the design). They need an iPhone, also one with the
oldest iOS that the library supports: apps in the simulator run on the Mac.

1. **The process of the connection,** as on Android. It works if AVPlayer opens
   its connections in the process of the app. On macOS 27 it does.
2. **If not, a secret in the user part of the URL,** most likely:
   `http://p2p:<secret>@127.0.0.1:41234/`. The server answers 401 to a request
   without it. On macOS 27, AVPlayer then sends it, also for root-relative URLs,
   keys, and a second port after a redirect. To check: real playback, and players
   other than AVPlayer.
3. **A secret host name** (`http://<secret>.localhost:41234/`) works with each
   player, but only since iOS 26 on each network, as Apple's code for macOS 26
   shows. Before it, a DNS server gets the name, and some do not know it.

### A memory limit for a phone

The core keeps the segments in memory, up to `segmentMemoryStorageLimit`. With
no setting, the limit on Android and iOS is 1024 MiB, because the core reads
our user agent as it reads one of a WebView or an iPhone
([specs/engine.md](specs/engine.md)). On VOD the
core loads up to 100 minutes ahead of the player, and less as the storage
fills. So a long VOD can use much of that memory, and the system can stop the
app.

**To do:** measure the memory of a long VOD on real phones, also one with
little memory, and set a lower default in the library. The default can depend
on the memory of the phone. A limit that the app sets wins.

**To decide:** the value. A lower limit keeps fewer segments for the peers.

### Documentation for the people who use the library

The repository has specs, which explain the design to the people who change the
library. It has no documentation for an app developer.

**To decide:** what to write, and whether to publish it on the web. A proposal:

- **Guides,** short and by task: add the library to an app, play with Media3,
  play with another player through the local server, play in the background,
  the settings, what to check when there is no P2P.
- **An API reference,** made from the KDoc comments in the code with Dokka.
  The public API has these comments already.
- **Published on GitHub Pages,** one folder for each minor version, as the
  [web library's documentation](https://novage.github.io/p2p-media-loader/docs/v5.1/)
  is. An app on an older version then still finds its own documentation.
- **iOS:** the reference for Swift needs its own choice, because Dokka shows
  the Kotlin API, not the one that Swift sees.

The guides are written when the public API is final. The reference can be set up
earlier.

## After v1

### DASH through the local server

The local server gives P2P to HLS only. A DASH stream plays through it with no
P2P. The design for DASH is the proposal
[local-server-dash.md](specs/proposals/local-server-dash.md), which also says
when to build it. The API does not change.

### A disk storage for segments

On the web, an app can give the core its own segment storage with
`customSegmentStorageFactory`. The Kotlin API does not have this setting
([KNOWN-ISSUES.md](KNOWN-ISSUES.md), "The API is not complete"). A disk storage
is useful for VOD: a phone keeps more segments for its peers and uses less
memory. Live needs it little, because the core keeps only a short part behind
the player.

**To do:** a disk storage that is ready to use, in the library, with a folder
and a size limit as its settings. It works with every integration, and the core
does not change:

- The list of the segments stays in JS, because the core needs an answer at
  once from `hasSegment`, `getStoredSegmentIds` and `getUsage`.
- Only the bytes go to Kotlin, to write, read and delete a file. The core
  already waits for the methods that write and read a segment.
- The files are in the app's private folder, because the segments of a stream
  with no encryption are readable. The library deletes them when the stream
  closes, and at the next start after a crash.

**To decide:**

- Whether an app can also write a storage of its own in Kotlin. The core's
  thread would wait for each method that must answer at once.
- Whether the segments stay for the next play of the same stream. The core
  must then find them again, and they need an age limit.

**To check:** the battery use, the writes to the flash storage, and whether the
disk is fast enough for the player and the peers at the same time.
