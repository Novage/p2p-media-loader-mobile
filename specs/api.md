# The public API

The library's API is the one of the web library, P2P Media Loader, with the
same names, shapes and meanings, so that its documentation and its users'
knowledge carry over. Where Kotlin must differ from JS, this spec says so.

**The names stay the web library's, also where the style of a platform differs:** in Swift,
`swarmId` and not `swarmID`, and `getConfig()` and not a property; in Kotlin, `CoreRequestError` for
an exception. One guide then fits all platforms. "In Swift" below gives the few exceptions.

## Modules and packages

As the web library has a package for its core and one for each player
(`p2p-media-loader-core`, `p2p-media-loader-hlsjs`, ...), the library has a
module for its core and one for each player integration. The table gives each
module's public package; its internal code can be in other packages, such as
`:core`'s engine in `com.novage.p2pml.engine`.

| Gradle module | Maven artifact                          | Kotlin package            | What it is                       |
| ------------- | --------------------------------------- | ------------------------- | -------------------------------- |
| `:core`       | `ua.com.novage:p2p-media-loader-core`   | `com.novage.p2pml.core`   | `Core`, its settings, the engine |
| `:media3`     | `ua.com.novage:p2p-media-loader-media3` | `com.novage.p2pml.media3` | The Media3 integration (Android) |
| `:proxy`      | `ua.com.novage:p2p-media-loader-proxy`  | `com.novage.p2pml.proxy`  | A local server for URL players   |

An app adds `:media3` or `:proxy`, and `:core` comes with them. `:core` brings one more artifact,
`ua.com.novage:p2p-media-loader-core-native`, from `:native`: the native library `libp2pml.so`. It has
no API.

- **Maven Central has the library for Android only.** An app on an Apple platform gets a Swift package,
  so there are no Kotlin/Native artifacts.
- **An app can use Kotlin 2.2.** The build of an app with Android Gradle plugin 9.0 to 9.5 has this
  version when the app names no other. A Kotlin compiler reads the files of one version ahead, so the
  library is written in the language and with the standard library of Kotlin 2.3, whatever compiler
  builds it. Each library that it depends on must follow this rule too, also one that
  `:core` hides: with an older setting of Gradle, an app compiles against the Kotlin library that the
  newest of them asks for.
- **The licences of the code of others** in `libp2pml.so` are one text file, an asset of
  `p2p-media-loader-core-native`. An asset goes into each app without work for its developer, and R8
  does not remove it. On Apple platforms, the framework has this file as a resource, with the
  licences of Kotlin and its libraries, which are in the framework too. The build makes the file
  from the licence files of the sources that it downloads, so a new part cannot be forgotten: a part
  with no licence file stops the build. For usrsctp it adds the notices in the code, because its
  licence file does not name all owners.

On Apple platforms, `:core` and `:proxy` are exported into one framework, and an app gets a
layer in Swift over it ("In Swift" below). Kotlin packages do not appear in the framework, so its
class names are Kotlin's while no two public classes of the modules have the same name;
Kotlin/Native renames a class whose name clashes.

What `:core` shares with the other modules, and an app does not use, is in
`com.novage.p2pml.internal`. It is public only because Kotlin's `internal`
ends at a module: each declaration there has `@InternalP2pmlApi`, and code
that uses it without an opt-in does not compile. Swift does not see it.

## Two levels

As in the web library, an app uses an engine for its player, and the engine
uses the core:

- **The player's engine,** as the web library's `HlsJsP2PEngine`: it is made
  with `{ core: CoreConfig }`, gives `getConfig()`, `applyDynamicConfig()`
  and `destroy()`, and plugs
  into the player. For Media3 it is `Media3P2PEngine`, in a module of its
  own (see "Media3"). For a player that plays a URL it is `ProxyP2PEngine`
  (see [local-server.md](local-server.md), "The API").
- **The core,** as the web library's `Core`: `Core(config)`, `getConfig()`,
  `applyDynamicConfig(config)`, `setManifestResponseUrl(url)`,
  `processManifest(url, requestedUrl, data)`, `getStreams()`,
  `getStream(runtimeId)`, `hasSegment(url, byteRange)`,
  `isSegmentLoadable(url, byteRange)`, `isSegmentIndex(url, byteRange)`,
  `processSegmentIndex(url, byteRange, data)`, `loadSegment(url, byteRange)`,
  `abortSegmentLoading(url, byteRange)`, `updatePlayback(state)`,
  `addEventListener(event, listener)`, `removeEventListener(event, listener)`
  and `destroy()`. A player integration calls it as a web adapter calls the JS
  core: it gives the core every manifest, asks `isSegmentLoadable` for each
  segment, loads it with `loadSegment` when it is true, loads every other
  request itself, and reports the playback state (`PlaybackState`: the
  seconds buffered ahead of the playhead, and the rate, 0 when the player
  does not play). With no report, the core takes an empty buffer, and every
  request is urgent.

For DASH `SegmentBase` representations, whose segments are in a `sidx`
index and not in the MPD, the integration gives the core the index too, as
the dash.js adapter does: `isSegmentIndex` says whether a request is the
index of a representation that the core knows, and `processSegmentIndex`
takes its bytes (the index, or data that starts at a box and holds it) and
gives the same answer as `processManifest`. With no core, they give false
and null.

## The settings

`CoreConfig` and `StreamConfig` have the JS settings, with the same names and
meanings; `null` is "unset", the core's default, as an absent JS field.
`mainStream` and `secondaryStream` override the stream settings for each
stream type. As in JS, `getConfig()` gives the common settings, and the
stream settings of each stream type in `mainStream` and `secondaryStream`.

`DynamicCoreConfig` and `DynamicStreamConfig`, for `applyDynamicConfig`,
are the JS types of the same names: the settings that the core can change
while it runs. As in JS, they do not have `announceTrackers` and `swarmId`
(the swarm's name, which the core gives a stream when it registers it).
`StreamConfig` extends `DynamicStreamConfig` with these two and the
synchronous function settings (see below), which are not dynamic either,
so a `StreamConfig` given in place of a `DynamicStreamConfig` compiles;
`applyDynamicConfig` does not send them. Of a config given as
`mainStream` or `secondaryStream`, only the stream settings apply. As in
JS, `DynamicCoreConfig` has the common settings: `segmentMemoryStorageLimit`
applies from the next segment storage that the core makes (at the first
load, and at the first after `destroy()`), and `trackerClientVersionPrefix`
does not apply.

As in JS, `httpErrorRetries` counts all the HTTP tries of a prefetch, not
the retries after the first. A request of the player gets one HTTP try, and
after it one try from a peer that has the segment: then `loadSegment` fails,
and the player tries again by its own rules. `0` makes the core load nothing
over HTTP.

### Functions in the settings

`StreamConfig` has the JS core's synchronous function settings, as Kotlin
`fun interface`s with the JS context types: `streamIdBuilder`
(`StreamIdBuilder`), `segmentFilter` (`SegmentFilter`), and `swarmId` as a
function, which is `swarmIdFunction` (`SwarmIdFunction`), beside `swarmId`
as a string. A config sets one of the two: `Core`'s constructor throws
`IllegalArgumentException` for both in one config. A stream type's own
config wins over the one for both, as in JS, also a string over a
function. They are not dynamic, as in JS. `getConfig()` gives the same
function objects back.

- **Where they run:** on the core's thread, which waits for each answer, as
  the JS core waits for its function. So a function must be fast: a
  `segmentFilter` is asked for each segment each time a manifest lists it,
  also at each refresh of a live playlist. A call to `Core` that waits for
  an answer (`getConfig`, `getStreams`, `processManifest`, …) would wait for
  itself there: it throws `IllegalStateException`. A wait for such a call
  on another thread (such as `runBlocking(Dispatchers.IO) { … }`) is not
  seen: it stops the core for good. The calls with no answer (`destroy`,
  `applyDynamicConfig`, `close`, …) do not wait.
- **The cost of a call:** the bridge's own cost, with a function that does
  nothing, is about 35 µs on a OnePlus 7 (2019), JSON both ways. A
  `segmentFilter` about doubles the core's work on a live playlist: on that
  phone, a refresh of a playlist of 3600 segments (a two-hour window of 2 s
  segments) takes about 240 ms in place of 120 ms; one of 30 segments,
  about 1 ms more (KNOWN-ISSUES.md).
- **A throw,** any `Throwable`, also an `Error` such as `TODO()`, is a
  throw of the JS function, with its message (or its class, when it has
  none) as the message: of a `swarmIdFunction` or a `streamIdBuilder`, it
  fails the stream's registration (`OnStreamRegistrationError`), and the
  stream plays without P2P; of a `segmentFilter`, it keeps the segment off
  P2P.
- **One object, one function:** the same object given for both stream
  types is one function for the core, which calls a `swarmIdFunction` once
  for each source while it gives an answer; after a throw, the next stream
  of the source asks again.

`DynamicStreamConfig` has the JS core's async function settings, which
are dynamic in JS too: `applyDynamicConfig` can set or replace them, and
`getConfig()` gives the current objects back.

- **`httpRequestSetup`** (`HttpRequestSetup`): before each HTTP request of
  a segment, with an `HttpRequestSetupContext`: the segment's URL and byte
  range, and the bytes that the request asks for (`requestByteRange`). It
  gives an `HttpRequest(url, headers)` of the app's own, such as a signed
  URL or a token header, or null for the core's request. Where the request
  asks for part of the file, the core adds its `Range` header unless the
  app's headers have one: in JS, the app's `Request` must have it. The
  app's headers can have a `Cookie`, which a browser does not allow. A
  redirect to another host, also to a subdomain, does not take the cookie
  or an `Authorization` header with it. It takes the app's other headers,
  such as a token in a header of the app's own. A throw fails that request,
  as an HTTP error does. This is how the core's own requests get what
  Media3's `upstream` adds to the player's (KNOWN-ISSUES.md).
- **`validateP2PSegment`** (`P2PSegmentValidator`): for each download that
  holds a peer's bytes, with `P2PSegmentContext(url, byteRange, data)`;
  false (or a throw) closes the connection to that peer.
- **Where they run:** on background threads, at most 64 at once, not on the
  core's thread: they can take their time, as an async JS
  function does, and a call to `Core` from them does not deadlock. A
  function must return, such as with a timeout on its own I/O: one that
  never returns holds its thread, and each later try starts a
  new call on another one. The core waits for the answer as for a Promise,
  with no time limit. The JS abort signal does not reach the function: the
  core drops a late answer, as in JS. `close()` does not interrupt a
  function that runs. A throw is handled as for the synchronous functions.
  Unlike a JS async function, a function can run on several threads at
  once: it must be thread-safe.
- **Dynamic:** a change replaces a function, and cannot remove it (JSON has
  no `undefined`): to switch one off, set one that gives null or true. Each
  new object stays with the core until `close()`: give the core one object
  that reads what changes, such as a token (KNOWN-ISSUES.md). A validator
  that a change sets applies to the peers that connect after it, as in JS.

The function setting `customSegmentStorageFactory` is not in the API
(KNOWN-ISSUES.md).

## Where Kotlin differs from JS

- **Suspending calls:** each Kotlin call that gives a value is a `suspend`
  function: it suspends until the engine's
  thread answers, also where JS answers at once (`getConfig`, `getStreams`,
  `getStream`, `hasSegment`, `isSegmentLoadable`). It holds no thread, so it
  can be called from the main thread. `loadSegment` throws `CoreRequestError`
  with the JS error's `type`, `"failed"` or `"aborted"`, where JS rejects. A
  cancel of the caller's coroutine ends the wait, and aborts the load of
  `loadSegment`. A player that loads on threads of its own, such as Media3,
  waits with `runBlocking`: an interrupt of the thread then cancels the call.
- **`close()`:** the core runs in a JS engine with a thread of its own (see
  [engine.md](engine.md)), which JS's garbage collector would end. `Core` is
  `AutoCloseable`: `close()` ends the engine, and every open call fails.
  `destroy()` keeps its JS meaning: it readies the core for the next source.
- **`processManifest`** takes the manifest as a `String` only (JS also
  takes bytes, and an optional `protocol`). It returns the JS
  `ProcessedManifest` (`streams`, each a `ProcessedStream`), or null, with
  one more value, `liveDelay`: where to place a live player, as the JS
  core's `liveDelayFor` gives it for that manifest, with `playerBuffer` and
  `maxLiveLatency`, the JS core's `playerBufferFor` and `maxLiveLatencyFor`
  of that placement. JS exports these rules as functions for the adapters;
  here the core computes them, so that its rules have one source.
- **`manifestParsers`** is not a setting: the core has the HLS and DASH
  parsers.
- **`applyDynamicConfig`** sends only the set fields: a `null` field is not
  sent, and the core keeps its value. To go back to a default, set the
  default's value. `urgentBufferThreshold` has no default value: in JS, when
  it is `undefined`, the core derives it from the live window. JSON has no
  `undefined`, so after `applyDynamicConfig` sets it, the core keeps a value
  until it closes.
- **`segmentMemoryStorageLimit`** has the library's own default, from the
  memory of the device ([engine.md](engine.md), "The memory for segments").
  `getConfig()` gives it: to go back to it after a change, read it before the
  change. The library does not send a limit of `0`, which JS takes as no limit
  of the app.
- **Swift:** "In Swift" below.
- **Java:** a `suspend` function takes a `Continuation` in Java, so an app
  uses the core's calls that give a value from Kotlin. `Media3P2PEngine` has
  none: its `getConfig()` blocks, so call it off the main thread. The calls
  with defaults at the end have overloads (`@JvmOverloads`), except
  `processManifest`: its overload would be `(url, data)`, which reads as
  `(url, requestedUrl)`.
- **Threads:** every call can come from any thread; the core's work is on
  the engine thread. The code after a suspending call runs where the
  caller's dispatcher puts it. A caller with no dispatcher, or with
  `Dispatchers.Unconfined`, goes on on a background thread, never on the
  engine thread.
- **Events:** the key of an event is an object with its JS name, of
  `CoreEvent` (`CoreEvent.OnSegmentLoaded`, ...), which gives the type of its
  details: `core.addEventListener(CoreEvent.OnSegmentLoaded) { details -> }`.
  The details are data classes in the JS shapes; the two chunk events, whose
  JS details are arguments, give an object too (`ChunkDownloadedDetails`,
  `ChunkUploadedDetails`). An error or a warning is an `EventError`, with
  the JS class's `name`, its `type`, its `message`, a `RequestError`'s
  `timestamp`, and its `cause`. The listeners run one at a time, in
  order, on a background thread, never on the engine thread, so that they
  can call the core and take their time; an app that updates its UI posts to
  its main thread. As in JS, the listeners stay across `destroy()`, a
  listener added twice is called twice, and one that throws stops no other
  (the engine's log has it). The listeners of an event are the ones that it
  has when the event is delivered: a listener added late can get an
  event that was already on its way, and one removed can still get such an
  event. `close()` drops the events whose delivery has not started; the one that is
  delivered then still reaches all its listeners. The
  engine forwards an event from JS only while it has a listener: an event that
  no app listens to costs nothing. With no core, nothing calls a listener.

## Changes of the API

`core/api` and `proxy/api` have the public API of these modules in text files, for Android and for the
Apple targets. `check` fails when the code has another one, so an API does not change by accident, and
a review shows each change.

Most `data class`es are objects that the library makes and an app reads: the details of the events,
the streams, what a function of the settings gets, and `ProcessedManifest`. For these:

- **The fields stay.** A new one goes at the end, because `component1()` and the next ones follow the
  order.
- **The constructor and `copy()` can change in any version,** because a new field changes them. They
  are public so that an app can make the objects in its tests. `:proxy` and the tests in Swift make
  some too, and Kotlin's `internal` ends at a module.

An app makes an `HttpRequest`, a `PlaybackState` or a `ByteRange` itself. When one of them gets a new
field, its old constructor stays.

## Media3

`Media3P2PEngine` (`:media3`) is the player's engine for Media3, as
`HlsJsP2PEngine` is for HLS.js: `Media3P2PEngine(Media3P2PEngineConfig(core))`,
`getConfig()`, `applyDynamicConfig(DynamicMedia3P2PEngineConfig(core))`,
`addEventListener`, `removeEventListener` and `destroy()` with their JS
meanings (the events are its core's, as HlsJsP2PEngine's), and
`close()`, which ends its core. `buildPlayer(context, builder, upstream)` is its counterpart
of `getConfigForHlsJs()` and `bindHls()` together: one call, so that an app
cannot set up a part of it only. On the app's `ExoPlayer.Builder` it sets the
media source factory, whose HLS and DASH sources play through the core, the
bandwidth meter and the load control; then it builds the player and watches
it for the core.
`upstream` (default: `DefaultDataSource`) loads what the core does not. An
engine has one player: a second call throws. An app that builds the player itself uses the
parts (below).

```kotlin
val engine = Media3P2PEngine(Media3P2PEngineConfig(CoreConfig()))
val player = engine.buildPlayer(context, ExoPlayer.Builder(context).setHandleAudioBecomingNoisy(true))
// Later: release the player first, which loads through the engine until then.
player.release()
engine.close()
```

**A player that the app builds.** `buildPlayer` replaces the app's own load control, bandwidth
meter and media source factory with no error, and some players are built by other code, such as
Media3's `DefaultPreloadManager` or a player library. Such an app takes the engine's parts, and
gives the engine the player: the two steps of `getConfigForHlsJs()` and `bindHls()`.
`buildPlayer` is these steps in one call.

```kotlin
val parts = engine.getPartsForExoPlayer(context, upstream, myLoadControl, myMeter)
parts.mediaSourceFactory.setDrmSessionManagerProvider(myDrm)
val player = parts.applyTo(ExoPlayer.Builder(context)).build()
engine.bindPlayer(player)
```

- **Only `context` is required.** The engine's load control and meter work on top of the ones
  that the app gives, or of Media3's defaults.
- **`applyTo` sets all three parts.** `mediaSourceFactory`, `loadControl` and `bandwidthMeter`
  are also fields, for code with setters of its own.
- **The app sets what it wants on `mediaSourceFactory`:** a DRM session manager provider, an
  error policy (`LoadErrorHandlingPolicy`), CMCD. The engine's sources take it.
- **`bindPlayer` comes on the player's thread, once, before the app prepares the player.** The
  engine does its part from this call on. A player that has its items already gets P2P too, but
  a live one stays where Media3 started it, near the live edge, where peers have little to give,
  until it seeks to its default position. Where Media3 can change a live player's speed (a
  playlist with a program date time and `HOLD-BACK`, or an item with live speeds), it goes back to
  the core's place at 0.97 of the speed. An error before the call is the app's to handle.
- **A player needs all of it,** and the engine cannot see what is missing, because ExoPlayer does
  not say which parts it has. Without `bindPlayer` or the media source factory, there is no P2P.
  Without the load control, a live player loads the segments itself that are left to peers.
  Without the meter, it can choose a wrong quality. ExoPlayer takes the parts only when it is
  built, so a player that exists already cannot get them.

In both ways, the engine does this:

- **Playlists:** they load through `upstream`, and the core gets each one of
  the source that it serves (see below), with its URL after redirects, which its URIs resolve against, and the URL
  that the player asked for, as the HLS.js engine gives them. The core
  reads HLS delta updates, so Media3 asks for them as without the engine. A
  source that waits for the core, such as the next item's, asks for whole
  playlists: the engine removes `_HLS_skip` from its requests. It keeps only
  the latest text of each playlist for the core, and a delta update alone
  does not have the segments that it skips. The playlist of a load that
  Media3 cancelled, such as one of a source that it released, does not reach
  the core.
- **Segments:** a segment of the source that the core serves, which the core
  knows (`isSegmentLoadable`, with the request's byte range), loads through
  the core. Every other segment request,
  such as an init segment or an LL-HLS part, loads through `upstream`. A
  segment that the core loads does not go through `upstream`: a cache or a
  URL signer in `upstream` does not see it (KNOWN-ISSUES.md).
- **The type of an item** comes from its MIME type or its URL, by Media3's own
  rule. An HLS or a DASH item gets a source that plays through the core. An
  item of another type, such as an MP4 file, gets the source of Media3's
  `DefaultMediaSourceFactory`, with the settings that the app made on the
  engine's factory: it loads through `upstream` with no P2P, and the core is
  in no swarm while it plays. No item gets ads (KNOWN-ISSUES.md). SmoothStreaming and RTSP need Media3's module
  for them, as without the engine. An HLS or a DASH item whose URL does not
  show its type, such as `https://example.com/live?id=5`, needs the MIME
  type: `MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8)`.
- **DASH:** the MPD loads as a playlist does, and the core
  gets it. The source keeps one MPD, the latest, as an MPD describes the
  whole presentation and its URL can change at each refresh (a `Location`
  with a token). Media3 loads the time of the MPD's `UTCTiming` through the
  same data source: a text that is not an MPD, by the core's own rule (an
  `MPD` element in its first 2 KB), is not kept and does not go to the
  core. Media3 loads a `SegmentBase` representation's index (its
  `indexRange`) through the data source of the segments, with no data type
  in the request, often with the init segment in one request. The engine
  takes the index requests from Media3's own parsed MPD: such a request
  loads through `upstream`, whole, and its bytes go to Media3 and, when the
  source has the core, to `processSegmentIndex`. The source keeps them, as
  it keeps its MPD, for the hand-over (below): Media3 loads an index once.
  At each new MPD, the source drops the indexes that the MPD no longer
  names, such as those of a period that left a live window.
  Media3 1.11 does not follow `PatchLocation`, so the engine has no step of
  the web adapters' `stripPatchLocation`: Media3 always loads the whole MPD.
- **Other requests,** such as keys and steering manifests, go to `upstream`
  untouched: the engine handles playlists, MPDs, indexes and segments only.
- **The item that plays has the core:** the core serves the engine's source
  of the player's current item, as the HLS.js engine readies its core for
  the source that it plays. Media3 prepares sources ahead of their items:
  the next item of a playlist, every item when lazy preparation is off, and
  a preload. Such a source loads its playlists and segments through
  `upstream`, and keeps its playlists. When its item becomes the current
  one (a transition, a seek to it), the engine readies the core
  (`destroy()`), and gives it the source's kept playlists on a thread of
  its own (`p2pml-handover`): the core then knows the item's streams and
  segments at once, with no new playlist load, also for an item that the
  player has buffered to its end. The source of the item that played no
  longer reaches the core: its late playlists go to `upstream` only. An
  item whose source is not the engine's (`setMediaSource` of the app's own)
  has no core. After an error, Media3 releases the source and prepares it
  again: the source keeps the core, as the HLS.js engine keeps its core
  when it recovers. The core recovers on its own, and falls back to HTTP
  where it must; a case that it cannot recover from is a defect of the
  core. An engine serves one player.
- **A swarm for each item:** a configured `swarmId` string names every item's
  swarm, so a playlist needs `swarmIdFunction`, which the core calls for
  each item: the same item gives every viewer the same ID, such as the
  app's own ID of the item.

  ```kotlin
  // Each item has a mediaId of its own: MediaItem.fromUri gives none.
  val idsByUrl = items.associate { it.localConfiguration!!.uri.toString() to it.mediaId }
  CoreConfig().apply {
      // The URL names the swarm of an item that is not in the map.
      swarmIdFunction = SwarmIdFunction { idsByUrl[it.requestedUrl] ?: it.manifestUrl }
  }
  ```

- **Preload:** for the best P2P ratio, an app does not preload through the
  engine: no `DefaultPreloadManager` and no `setPreloadConfiguration`. Both
  work: the manager takes the three parts (the factory through
  `setMediaSourceFactorySupplier`), and `bindPlayer` its player. The player
  gets each item that the manager has from `getMediaSource`, not as a `MediaItem`
  (KNOWN-ISSUES.md). A preload plays, but a preloaded item loads over HTTP until it plays. The
  next item of a playlist, which Media3 prepares before the current one
  ends, loads its first playlists and segments over HTTP in the same way.
- **The playback state:** the engine reports it to the core
  (`updatePlayback`) on each change of the player's state, play, pause,
  seek, speed and timeline, after each chunk that the player loads, and once
  a second: the buffer ahead is the player's buffered position less its
  position, in the current item, and the rate is the player's speed while
  it plays, else 0. Media3 has no event when its buffer grows, and gives its
  state on its application thread only.
- **A stop:** when the app stops the player (`STATE_IDLE` with no error) or
  clears its items, the engine readies the core (`destroy()`), so that it
  leaves its swarm, as the HLS.js engine's core when it is destroyed. A
  prepare gives it to the current item's source again. An error also makes
  the player idle; the core stays for the recovery, until the app prepares
  the player again. A stop, a clear of the items and a release of the player
  take it out, also after an error (KNOWN-ISSUES.md).
- **Background:** the engine does nothing of its own when the app goes to
  the background ([scope.md](scope.md), "In the background"). For playback
  with the screen locked or with another app in front, the app keeps the
  player in a `MediaSessionService`, as Media3's guide says, and sets
  `setWakeMode(C.WAKE_MODE_NETWORK)` on the builder that it gives to
  `buildPlayer`: the wake mode holds the CPU and Wi-Fi while the player
  plays, which the core's threads need as the player's loads do. The sample
  app does both.
- **Live placement:** a live player plays where the core's `liveDelayFor`
  places it, as the web adapters place theirs: as deep in the live window as
  the window allows, so that the segments between the player and the live
  edge are left to peers. The engine takes the placement of the main
  stream's playlist (`ProcessedManifest.liveDelay`), and gives it to Media3
  in the source's timeline: the window's target live offset, and its default
  position, where the player starts, at the start of its segment (for DASH,
  a segment of the first video representation, of the period at the
  position), never the window's first segment. A media item with a target
  offset of the app's own, a playlist with `EXT-X-START`, and an MPD with a
  `ServiceDescription` latency target keep Media3's placement. A live
  `SegmentBase` stream has its placement from its index (KNOWN-ISSUES.md).
- **Forward buffer:** the load control (on top of the app's, or of a `DefaultLoadControl`) stops the
  loads of a live player that the engine placed at the core's
  `playerBufferFor`, a segment short of the delay, as the web adapters hold
  their players' buffers. The limit is measured from the engine's delay, so
  where the app's target offset, `EXT-X-START` or the MPD's latency target
  keeps Media3's placement,
  the buffer is Media3's too (the web library's
  `specs/player-adapters.md`, "Settings an adapter writes", rule 1). On VOD,
  and for a stream that ended, the buffer is Media3's: the core treats the
  requests past its urgent threshold as not urgent.
- **Re-sync:** a live player that falls more than the core's
  `maxLiveLatencyFor` behind the live edge, or more than the window where the
  window is wider (DVR), such as after a long pause, goes back to its
  placement (`seekToDefaultPosition`) while it is to play (`playWhenReady`,
  and no other app's audio, such as an alarm, holds it), as the HLS.js
  adapter re-syncs HLS.js. Media3 plays a plain HLS stream at speed 1, and
  would stay behind. Where the app's target offset, `EXT-X-START` or the
  MPD's latency target owns the
  delay, the re-sync still applies: its threshold is never less than the
  window, so it moves only a player that has left the window, to Media3's
  default position, which keeps the app's offset. The check also runs at once
  when the app plays, or when another app's audio lets the player go on,
  before the player loads from where it stopped. A live
  player that falls out of the window, such as after a stall at its
  placement, fails with
  `ERROR_CODE_BEHIND_LIVE_WINDOW`; the engine then starts it again at its
  default position (`seekToDefaultPosition` and `prepare`), as Media3's
  documentation recommends and as HLS.js recovers from a stall, with no limit
  on the tries, as HLS.js. The app's listeners still get the error, when the
  player is already preparing again; the app needs no recovery of its own.
- **Cancellation:** Media3 interrupts the thread of a load that it cancels,
  and the interrupt aborts the core's load.
- **Errors:** a load that the core fails or aborts goes to `upstream`, which
  can have what the core does not, such as the app's request headers: a
  failure costs P2P for that request, not the playback. The core keeps one
  load for each stream type, and aborts the open one when Media3 loads two
  renditions of one type at once, such as two audio renditions.
- **Bandwidth:** the core is the source of the player's bandwidth estimate.
  The engine's bandwidth meter gives the player's adaptive bitrate the
  `bandwidth` that the core gave with its last segment of the main stream,
  as the web adapters do: the core measures its downloads, HTTP and P2P, and
  the clock says nothing about the network for a segment from a peer or from
  the core's store, which can come at once. The core measures each stream
  type in its own way, so the meter does not count a segment of a secondary
  stream (`SegmentResponse.streamType`), such as an audio rendition, as
  HLS.js counts only its main fragments. Until the core gives a bandwidth
  (no core, P2P off, or before its first main segment), the estimate is the
  app's meter's, or a `DefaultBandwidthMeter`'s, which times the transfers of `upstream`.

## In Swift

An app on iOS, tvOS or macOS gets a Swift package, `P2PMediaLoader`, with a layer of its own
(`swift/Sources/P2PMediaLoader`) over the framework that Kotlin makes. The framework,
`P2PMediaLoaderKotlin`, has `:core` and `:proxy`. It is a dynamic one, so that the Mbed TLS and
libdatachannel in it do not clash with an app's own. The app does not see it: the layer imports it
with `internal import`, so that the compiler refuses a type of Kotlin in the public API.

```swift
var config = CoreConfig()
config.p2pMaxPeers = maxPeers
let engine = try ProxyP2PEngine(config: config)
engine.on(.chunkDownloaded) { chunk in print(chunk.downloadSource, chunk.bytesLength) }
let stream = engine.openStream(url, player: player)
player.replaceCurrentItem(with: AVPlayerItem(url: stream.localURL))
```

**Why a layer.** Kotlin gives its API to Swift through an Objective-C header, and some of it is lost
on the way: default arguments, plain optional numbers (`KotlinInt(int: 10)`), and an app in Swift 6
crashes at its first event when the listener lacks `@Sendable`. Kotlin's
[Swift export](https://kotlinlang.org/docs/native-swift-export.html) needs iOS 18, tvOS 18
and macOS 15. It has no default arguments either, and an event's details lose their type, because it
drops the parameters of generic classes. The app does not see what is under the layer, so a change
there is not a change for the app.

The names and the meanings are the ones of Kotlin. The differences:

- **`Core` is not there.** The layer has all of `ProxyP2PEngine`: the settings, the events, the
  functions of the settings and the player adapter. A setting or a field that has no meaning there is
  left out: what is only for DASH, and `trackerClientVersionPrefix` of a change.
- **`Stream` is `P2PStream`,** because Foundation has a `Stream`. A URL that somebody loads is a
  `URL`, with Swift's spelling: `localURL`, `segmentURL`. A URL that only names something stays a
  text with Kotlin's name, such as `manifestUrl` of `swarmIdFunction`.
- **The settings and the details of the events are structs.** `CoreConfig`, `StreamConfig` and
  `DynamicCoreConfig` contain the settings that Kotlin's classes inherit, and pass them on with
  `@dynamicMemberLookup`. So each setting is declared once. A number above Kotlin's 32 bits becomes
  the largest one.
- **An event is a member of `CoreEvent`,** `.chunkDownloaded` for `OnChunkDownloaded`, whose type
  gives the type of the details. The details become Swift values on the library's thread and go to the
  main queue, which keeps their order. The function runs on the main actor.
- **After `cancel()` of a listener or `close()` on the main actor, no event comes any more,** also
  not one that is on its way: in Kotlin, it can still come. The listener's function goes at that
  moment, and with it what it holds of the app.
- **`httpRequestSetup` and `validateP2PSegment` are `async throws`.** Kotlin's functions are blocking
  ones, on threads that are there to wait. The layer starts a task and waits for it on such a thread,
  30 seconds at most. Then it cancels the task, and the request or the segment fails. The core's
  own timeout of a segment (`httpFirstByteTimeoutMs`) counts from before the function, so it can end
  the request first; nothing cancels the function then, as in Kotlin. A Swift class
  cannot throw through a protocol of Kotlin, so the error goes to Kotlin as a text
  (`SwiftFunctions.kt`).
- **`swarmIdFunction`, `streamIdBuilder` and `segmentFilter` are plain functions,** because the
  core's thread waits for them. They cannot throw.
- **`openStream` and the player adapter belong to the main actor.** So `openStream` cannot be on a
  wrong thread, and does not throw. The initializer and `applyDynamicConfig` throw a `ConfigError`.
- **`getConfig()` gives no functions:** they are `nil`.
- **An engine closes itself when the app drops it.** So an app keeps it while the player plays. An
  engine that a listener or a function holds is not dropped: the app writes `[weak self]`, or calls
  `close()`.
- **A URL with characters that Foundation refuses** on iOS 15 and 16, such as `|`, comes to
  `httpRequestSetup` with their `%XX`. When the app gives the same URL back, the library requests
  the original text.

`:proxy:swiftTest` compiles the layer and its tests (`swift/Tests`) on a Mac and runs them, as a part
of `check`, in Swift 6 with the main actor as the default, as in a new app of Xcode. One test compares
the layer with Kotlin's API: a class, a field, a setting or an event that is new in Kotlin fails it,
until the layer has it too or the test names it as left out.

## Without the native code

On a device that cannot load the library's native code (32-bit x86, see
KNOWN-ISSUES.md), `Core` has no core: no segment is loadable, `loadSegment`
fails, and `getConfig()` gives the given settings and the library's memory
limit, in the JS `getConfig()` shape (the common settings, and each stream
type's own over the ones for both). `getStreams()` is empty, `getStream` gives
null, `hasSegment` gives false, and `applyDynamicConfig` and `setManifestResponseUrl` do nothing.
The functions of the settings are never called. Nothing says that P2P is
off. The player loads every request itself,
and plays without P2P. `ProxyP2PEngine` has no local server then, and gives the
player the real URL.
