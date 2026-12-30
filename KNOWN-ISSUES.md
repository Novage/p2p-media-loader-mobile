# Known issues

Issues found and not fixed, and gaps between the code and a spec. A fix
removes its entry. A decision to keep a behaviour by design goes in the spec
that describes the behaviour, not here.

## Open

- **The library's Kotlin metadata is for Kotlin 2.4.** The build sets no
  `apiVersion` or `languageVersion`, so a published build could not be used
  by an app that compiles with Kotlin 2.2 or older (a Kotlin compiler reads
  metadata one version ahead). The oldest Kotlin the library supports is
  decided when publishing is set up, and these two options follow from it.
- **The licence notices an app must ship are not set up.** The library
  includes QuickJS (MIT), Ada (MIT) and the web core's bundle:
  p2p-media-loader-core (Apache-2.0) with the packages bundled into it,
  m3u8-parser (Apache-2.0), @videojs/vhs-utils, global, debug and ms (MIT).
  When `libp2pml.so` links the WebRTC library, it adds libdatachannel and
  libjuice (MPL-2.0, which also needs the app to say where their source is),
  usrsctp (BSD-3-Clause), plog (MIT) and Mbed TLS (Apache-2.0). Their notices
  must reach the app's users. How the library gives its notices to apps (a
  file in the AAR, the documentation) is decided when publishing is set up.
  The downloaded sources have their licence files, except Ada's archive
  (`singleheader.zip`): its MIT text is in its repository.
- **A fresh build needs bellard.org.** The build downloads QuickJS from
  bellard.org, its only source (`native/cmake/deps.cmake`), as it downloads
  the other native sources from GitHub. When that server is down, a new
  clone, a CI run and a pin change cannot build. A CI cache of
  `native/.deps`, keyed on the hash of `native/cmake/deps.cmake`, would keep
  CI building and save its download of about 60 MB.
- **The close cannot stop every endless loop.** The engine stops JS with an
  error that JS cannot catch (specs/engine.md, "Closing"), but QuickJS
  changes that error on some paths. An async function, a Promise executor,
  `Promise.try` and the other Promise functions that call JS turn it into a
  rejected Promise. The close of an iterator after an error (in `Array.from`
  with a map function, iterator helpers, the `Map` and `Set` constructors,
  spread and `Object.fromEntries`) makes it an error that `catch` catches. A
  loop around such a path goes on after the close and keeps the engine
  thread busy, such as `for (;;) spin()`, where `spin` is an async function
  with an endless loop. The core has no endless loop.
- **No native library for 32-bit x86.** `native/` builds arm64-v8a,
  armeabi-v7a and x86_64 only. On an x86 device or emulator, an app with no
  other x86 code runs the ARM library through translation where the system
  has it, and else does not install. An app that has other x86 code installs
  as x86: its first `JsEngine` throws `UnsatisfiedLinkError`, and each later
  one `NoClassDefFoundError`. `Core` then has no core: the player loads every
  request itself and plays without P2P (specs/api.md).
- **Tested on one iPhone only,** an iPhone 15 Pro with iOS 27: playback, P2P in both
  directions, redirects, separate audio, a slow network, AirPlay video to a TV, a minute
  in the background or with the screen locked, and the way back after iOS closed the port
  of a paused app (11 minutes with the screen locked). An older iOS ran in the simulator
  only.
- **P2P does not go on over another path when its network path ends,** such as when a phone
  leaves the Wi-Fi or a VPN closes. The core closes a peer after three requests in a row
  with no data, which takes up to about 20 s on a live stream with segments of 6 s. It meets
  the peer again at a later announce to the tracker: after 91 s in one measurement. Other
  peers are not affected, and the video plays on from HTTP with no stall.
- **In tests with an iPhone, the tunnel of Xcode's tools can end P2P.** `devicectl` opens a
  network tunnel between the Mac and the iPhone, and closes it 10 to 20 s after a command.
  Peers that connect in this time can choose the tunnel as their path, and lose it
  (CONTRIBUTING.md, "The iOS demo"). It is the probable reason why P2P with a Mac stopped in
  3 of 44 earlier runs, but their logs do not show the path. Without the tunnel, or with one
  that stays open, P2P did not stop in 5 runs.
- **DRM is not tested with a real stream.** The library shares encrypted segments as they
  are, and leaves the licences and the keys to the player, on Android (Widevine) and on
  Apple platforms (FairPlay). Low-latency DASH and multi-period DASH VOD are not tested
  either.
- **On iOS and macOS, a hostile app can disturb the playback.** It runs at the same time
  and opens connections to the local server without a pause: the server then closes the
  oldest ones that did not show the secret, and the player's can be among them. That app
  gets no content. On Android, the server closes such a connection at once.
- **On iOS, an app that took a closed port can use that port later.** iOS can close the
  ports of a suspended app. An app that then opens one of these numbers gets the secret of
  that port from the player. When it leaves the port and the server opens it again, that app
  can load what this port gives, with the user's token, until the stream closes. A new
  secret would stop the player, which has the old URL.
- **Idle threads of Ktor's sockets wake the CPU** on Apple platforms while the library has
  a stream. The sockets use `Dispatchers.IO` by name, and there, each of its threads
  wakes 10 to 20 times a second also when it is idle. On a Mac, two threads together wake
  about 24 times a second.
- **An iOS app without background audio cannot go on after the background.** iOS stops
  the app, while the player plays its buffer to the end and then stays paused. It does
  the same with the stream's real URL. An app with the background mode `audio`, as the
  demo, plays on. Any other app pauses its player before it leaves the screen, or
  opens the stream again when it comes back.
- **A cut body can look whole on iOS and macOS.** When a chunked body ends
  between two chunks, without the last one, `NSURLSession` reports no error. So
  the core or the player takes the part for the whole. Safari has the same
  client. A body with a length, and one that ends inside a chunk, fail as they
  must.
- **A redirect to a URL with letters that are not escaped fails on iOS and
  macOS.** Apple reads a header as Latin-1, so `Location: /bü.m3u8` leads to a
  wrong URL. A correct server escapes them.
- **The local server on iOS and macOS holds what a slow player did not take.**
  Ktor's client for Apple reads a body as fast as the network gives it. For a
  segment this is a few megabytes. For a film in one file, which the server
  passes on, it can be the whole film. AVPlayer does not play such a film as the
  first URL of a stream: the server is for HLS, and answers it with no range.
- **`tools/node-peer` can end on Node 26.** On Node 26.14.0, a run on BBB live
  ended after about 25 s with an unhandled `error` event of Node's own HTTP/2
  client (`InformationalError: socket idle timeout`, `UND_ERR_INFO`, from
  `undici`). Seen once; the cause in Node is not known, and Node 24 was not
  tried. The tool is a peer for tests: the library does not use Node.
- **The local server does not support every URL that starts with `//`.** Where
  the server does not rewrite such a URL (an initialization segment, a key,
  subtitles), the player asks for it with `http` in place of `https`, and the
  playback can fail (specs/local-server.md, "What it does not rewrite"). By
  design: the server rewrites only what it knows. The integrator gives
  manifests with the scheme in these URLs. Segments and playlists with such
  URLs work, except where the host is a variable that only the player knows
  (`QUERYPARAM`, `IMPORT`).
- **Some URLs with a `QUERYPARAM` variable give no P2P.** The core (5.1.1)
  does not read `EXT-X-DEFINE:QUERYPARAM`, or `IMPORT`, with which a media
  playlist takes a variable of the master. It does not know a variant with
  such a variable in the path or host of its URL, or a segment with one
  anywhere in its URL. The stream plays from the origin, and a live one plays
  as far behind the live edge as a stream with P2P. In the query of a
  variant's URL, such as a token, the variable works through the local server,
  when no other variant has the same URL without its query. A fix gives the
  manifest's URL to the core's parser.
- **The local server does not keep the origin's cookies.** A stream whose CDN
  sets a cookie during the playback, and needs it in the later requests, fails
  through the local server. By design (specs/local-server.md, "Cookies"): the
  app gives the cookies that it knows with `httpRequestSetup`. A player that
  keeps cookies itself can play such a stream without the library. Ktor has a
  cookie storage for Android and iOS, if an integrator needs it.
- **A steering server that gives whole URLs costs P2P.** A new pathway of a steering
  server can have a whole URL for each variant (`PER-VARIANT-URIS`). The local server
  does not change such a pathway, so the player plays it with no P2P. With a new host
  only (`HOST`), it has P2P. When it has whole URLs for one part only, such as the
  variants, and a host for the other part, such as the audio, that other part does not
  load. Not fixed: the server would have to know the stable IDs of the variants, to
  tell the core which one a URL is (specs/local-server.md, "Content steering").
- **A steering manifest in a `data:` URL cannot make a new host.** The player reads
  such a manifest directly from the master, so the local server does not change it.
  The player puts the new host in a local URL, where nothing answers, and stays on the
  old host. A steering server with an `https` URL works (specs/local-server.md,
  "Content steering"). Not fixed: the server would have to decode the URL and write it
  again, and we know of no stream that has one.
- **A new pathway does not move from a host that only the player knows.** When a
  variant has a `QUERYPARAM` or `IMPORT` variable in its host, its URL stays as it is,
  and the player asks the old host for the new pathway too, with the parameter
  `p2pml-pathway`. When that host fails, the new pathway fails too. Not fixed: the
  server would have to know which pathways have such URLs, and we know of no stream
  that has both (specs/local-server.md, "Content steering").
- **The local server gives no P2P for a host in an unusual form.** A manifest that
  names a host with letters that are not ASCII (`bücher.example`), or an IPv6
  address that is not in its short form, plays with no P2P: the core writes such a
  host in another way (Punycode), so the server and the core have two names for one
  URL. The integrator writes the host in its usual form. A fix needs a Punycode
  encoder. In the same way, a URL with a character that some players encode and
  others do not, such as `|`, can give no P2P, or another swarm.
- **A player of the local server can time out while the core loads a segment.**
  The server has no byte to send until the core has the whole segment. A slow
  download, or a wait for a peer while the buffer is long, can take longer than
  the player's read timeout, which is 8 s in ExoPlayer. The player then asks
  again, and the core's download goes on. On a phone with one peer, 1080p and a
  fast network, each wait was below 0.7 s. An app sets a longer timeout where its
  player has one (`DefaultHttpDataSource.Factory.setReadTimeoutMs`). AVPlayer on
  macOS 27 waited 90 s, the longest wait tested, with no new request.
- **AVPlayer can stop when the local server does not get the rest of a segment.**
  When the core fails to load a segment, and the origin's connection then breaks
  in the middle of it, the server requests the rest of it. When no byte comes for
  60 s, or the origin does not support ranges, the body breaks off.
  AVPlayer (tested on macOS 27) does not request the segment again: it plays on
  without the rest, or waits and does not start again.
- **AVPlayer does not play a URL with a space through the local server.** It sends
  a space in a playlist's URLs as it is, which is not correct HTTP. The server
  refuses the request, and many web servers do too. With `%20` in the playlist, it
  plays. AVPlayer also refuses an initialization segment whose URL has letters
  that are not ASCII, with or without this library.
- **AVPlayer gives less P2P on a live stream that has just started.** The core's
  delay grows with the playlist, but the library places the player once,
  because each new place is a jump in the picture. A viewer who joins in the first
  minute stays near the live edge, with few segments left to peers. The
  buffer has one value for each item too: a viewer who joined such a stream early
  and later goes far back in it has only 8 to 12 s ahead, not the 56 s of a long
  playlist. A short network fault can then stop the picture, and most requests are
  urgent, so they go to HTTP.
- **On an iPhone, AVPlayer keeps a small buffer of a live stream after the background.** When
  the app goes to the background, AVPlayer loads nothing until about 11 s are left, and then
  holds 11 to 15 s, also after the app comes back. Before, it held about 50 s. The item still
  has the `preferredForwardBufferDuration` that the library set. AVPlayer does the same with
  the stream's real URL and the same values, without this library. The video plays on, but
  peers have less time to give a segment. The iOS simulator does not show this.
- **AVPlayer stops after a seek past the end of its `seekableTimeRanges`.** With the
  live delay that the library sets, this range ends at that delay behind the live
  edge. A seek inside it plays at once. An app that calculates a position
  nearer to the edge itself, such as for a button that skips 10 s forward, gets a still
  picture until the edge is far enough away: 6 s for such a button, and up to about 50
  s for a playlist of a minute. Limit the position to the end of the range.
- **Apple's player controls can end an app on macOS 27.** The macOS demo crashed in
  5 of 18 starts with a live playlist of two or three segments, also when AVPlayer
  played the origin's URL without the library: AVKit sets up its time slider
  (`Binding.init` in the report) and stops the app. Later starts with the same
  playlists did not crash, so there is one more condition, which is not known. If
  other controls of AVKit avoid the crash is not known either. BBB live, with a
  playlist of 60 s, did not crash.
- **The first segment of a file with byte ranges can give no P2P in AVPlayer.**
  AVPlayer joins the requests for the initialization segment and for the first
  segment when one follows the other in the file. The core does not know this
  range, so it comes from the origin.
- **The local server does not run in an Apple app with more than 1024 open files.**
  It is a limit of Ktor's sockets. The app gets a local URL, but the port is closed
  at once, and the log has a warning. An app that raised its limit of open files
  can give the player the real URL.
- **On Apple platforms, the library does not see a proxy script that the network
  announces itself (WPAD).** When such a script sends `127.0.0.1` to a proxy, a
  stream of the local server does not play. Not seen on a real network.
- **A network change can stop a stream of the local server.** When the device
  moves to a network whose proxy also takes the requests to `127.0.0.1`, the
  player's next connection goes to that proxy. The app opens the stream again,
  and the player then gets the real URL (specs/local-server.md).
- **A player that loads two segments of one type at once costs traffic with the
  local server.** The core has one load for each stream type, and a new one ends
  the open one. The server then loads the first segment from the origin again.
  ExoPlayer loads one at a time.
- **The local server refuses a request with a line above 8192 characters,** such
  as a very long URL: it closes the connection. It is a fixed limit of Ktor's
  parser, and many web servers have the same one.
- **The API is not complete.** `Core`'s settings do not have the JS
  function setting `customSegmentStorageFactory`
  (specs/api.md, "Functions in the settings"), nor two settings that the web
  core has since 5.1.0: `validateHTTPSegment` and `p2pMaxSegmentSize` (its
  default, 256 MiB, applies). `CoreRequestError` does not have the JS error's
  `httpStatus`.
- **A function of a dynamic change stays until `close()`.** Each new
  `httpRequestSetup` or `validateP2PSegment` object that `applyDynamicConfig`
  gives the core keeps a number in the bridge, in Kotlin and in JS, with
  what it holds, until the core closes. An app that makes a new object at
  each change, such as for each new token, grows the core's memory: it
  gives one object that reads what changes (specs/api.md, "Functions in
  the settings"). A fix releases a number that no setting uses.
- **A `segmentFilter` is slow on long live windows.** The core asks it for
  each listed segment at each playlist refresh, and each call crosses from
  JS to Kotlin and back with JSON: about 35 µs on a OnePlus 7. A two-hour
  window of 2 s segments, 3600 segments, then costs about 120 ms of the
  core's thread for each refresh of each playlist, and the core's own work
  on it is as much again (specs/api.md, "Functions in the settings"). A
  call for all the segments of a refresh at once would need a change in the
  web core, which asks for each segment.
- **A preloaded item starts without the core.** The core serves the item
  that plays (specs/api.md, "Media3"). An item that Media3 prepares ahead,
  as a preload or the next item of a playlist, loads over HTTP until it
  plays. A preloaded live item starts where Media3 places it, and the
  core's placement applies from the hand-over, at its next playlist. The
  first item gets the core on the player's thread, after Media3 prepares
  its source: when that thread is busy, its first playlists load before the
  hand-over, and a live item can start where Media3 places it.
- **The engine finds a source by what its `MediaItem` loads.** Of two items
  of one URL in one playlist, it can give the core to the other one's
  source, whose loads then go over HTTP. A source of the app's own
  (`setMediaSource`) for the URL of the engine's item that it replaces
  keeps the core in that item's swarm until the item changes again. A preload
  manager that prepares a source of its own for the URL that plays takes the core
  from the source that plays, whose segments then load over HTTP: the player must
  get such an item from the manager's `getMediaSource`. A fix needs a way to tell such
  a source from a recovery, where Media3 prepares the engine's source again.
- **A playlist can reach the core of the next item.** The engine gives a
  playlist to the core when its source has the core. A playlist whose load
  ends just when the current item changes can pass that check and reach
  the next item's core, which then registers its streams; when it is the
  first, it also names the next item's swarm, which then plays without P2P.
  The hand-over (specs/api.md, "Media3") has the same window: the old
  item's playlist that it gives can land after the next change, and a
  playlist that the new item loads while its hand-over waits can reach the
  core before the master. A kept live playlist that the hand-over gives
  after a newer one that a loading thread gave makes the core drop the
  newest segment, which loads over HTTP, until the next refresh. After a stop, such a playlist brings the core
  back into the old item's swarm until the next item or `close()`. A fix
  runs the core's change and the hand-over in one order, and holds a
  source's playlists until its hand-over.
- **A stop after an error keeps the core in its swarm.** `stop()` after a
  player error leaves the player idle with the error, which the engine
  takes for a recovery: the core stays until the next item, a clear of the
  items, a release of the player, or `close()`.
- **The core does not use Media3's `upstream` for its segments.** A cache
  (`CacheDataSource`), a URL signer (`ResolvingDataSource`) or request
  headers in `upstream` apply to the playlists, keys and the segments that
  the core does not load, but the core loads its segments itself, as in a
  browser. A cached segment loads again, and a segment from the core does
  not go into the cache. A segment that needs the signer or the headers
  fails in the core, after one HTTP try, and then loads through `upstream`,
  unless the app gives the core the same with `httpRequestSetup`
  (specs/api.md, "Functions in the settings").
- **An HLS or a DASH item in Media3 gets no side-loaded subtitles or clipping,
  and no item gets ads.** `Media3P2PEngine`'s factory takes the place of
  `DefaultMediaSourceFactory` for HLS and DASH items, and does not add what
  that one adds to an item. Items of other types get subtitles and clipping,
  but no ads: the app cannot set Media3's ads loader, server-side ads factory
  or external image loader through the engine. An `ssai://` item, or one of
  the type `application/x-image-uri`, throws when the app sets it.
- **A live DASH `SegmentBase` stream starts where Media3 places it.** Its
  segments, and thus the core's placement, come from its index, which Media3
  loads after the MPD's first timeline. The first window keeps Media3's
  placement; the core's placement applies from the next MPD refresh. Live
  streams with `SegmentBase` are rare.
- **The bandwidth estimate can stay at an old value.** After the core gives
  one bandwidth, the meter keeps its last value: when every later load fails
  in the core and goes to `upstream`, or an item that is not HLS or DASH
  plays, the estimate does not follow the network.
- **A playback report can come after the next request.** The Media3 engine
  reports the buffer after each chunk on the player's application thread,
  and the player can ask for the next segment first, on its loading thread.
  Near the core's urgent threshold, the core then reads that request as
  urgent and loads it over HTTP.
- **A date that the engine cannot read breaks the core's timeline.** An
  `EXT-X-PROGRAM-DATE-TIME` with an offset such as `+01` or `+1:00`, or a
  lowercase `z`, is valid ISO 8601, and Media3 reads it. The `Date` of
  QuickJS (and of V8, in the web library) gives NaN for it, so the core lays
  out the stream's segments at NaN times: `processManifest` gives NaN bounds
  and no live placement, every segment is in the core's download windows, and
  its storage evicts what it holds. Playback goes on; P2P works badly. A fix
  is in the core's HLS parsing.
- **Media3's segment URLs and the core's keys can differ.** The core
  resolves a playlist's URIs with the WHATWG URL parser, which lowercases
  the host, drops a default port and percent-encodes spaces and non-ASCII
  characters; Media3 resolves them as written. For a stream with such a
  URL, `isSegmentLoadable` is false for every segment, and the stream plays
  without P2P. A browser resolves both with the same parser. A fix
  normalises the request URL in the core.
- **CMCD in query mode costs the P2P of DASH `SegmentBase` streams.** With a
  `CmcdConfiguration` in query mode on the engine's factory, Media3 adds a
  `CMCD` query parameter to its requests. The core removes it before it looks
  for a segment, but the engine compares the URL of a `SegmentBase` index as it
  is: it does not see the index, so the stream plays without P2P. The
  `requestedUrl` that a `swarmIdFunction` gets can have the parameter too.
  CMCD's default mode, request headers, does not change the URL. A fix removes
  the `CMCD` parameter in the engine. Found in the code, not run on a device.
- **A live DASH MPD with a long window costs much CPU.** At each refresh
  the core processes the whole MPD again on the engine thread and makes a
  URL for each segment of the window. QuickJS has no JIT, so on a OnePlus 7
  (livesim2, 2 s segments, a new MPD every 2 s, no peer) the engine thread
  used 3 % of one core with a 60 s window, 10-13 % with a 1 h window, and
  about 22 % with a 1 h window of 61 periods. The cost grows with the
  segments in the window: a 1 h window is at the limit of about 10 % for
  the library with no peer, and a longer window or a slower phone is over
  it. Playback did not stall, but the core then has less time for P2P. A fix
  processes only what changed since the last MPD.
- **The core can get an MPD that Media3 rejects.** A DASH source keeps each
  MPD and gives it to the core when it loads, before Media3 parses it. When a
  CDN edge that lags serves an older MPD (an older `publishTime`, or fewer
  periods), Media3 rejects it and loads again, but the core already has it:
  its live window moves back until the next MPD, and a later hand-over gives
  the core the old MPD again. Playback does not change, as Media3 keeps its
  own MPD; P2P can ask for or announce older segments for one refresh. A fix
  keeps and gives an MPD only after Media3 accepts it.
- **A delta update can give live byte-range segments wrong ranges.** An
  `EXT-X-BYTERANGE` with no offset continues from the segment before it. When
  a delta update skips that segment, the core (5.1.1) starts at byte 0:
  segment 7 of 1000 bytes gets 0-999 in place of 7000-7999. Media3 asks for
  the right range, which the core does not know, so the playback is right, but
  the core can prefetch and share the wrong bytes under the segment's ID. The
  next whole playlist corrects the ranges. It needs a server that offers delta
  updates of such a playlist and writes no offset on the first listed segment,
  which is not valid HLS: the segment before it must be in the same playlist.
  Thus no fix is planned in the web core.
- **A hand-over can give the core a delta update only.** A source that waits
  for the core asks for whole playlists, but its latest kept text can be a
  delta update: it lost the core and gets it back before its next reload, or a
  reload ends before a hand-over that waits. The core then does not know the
  skipped segments: they load without P2P, and a live delay can be shorter,
  until the window moves on. Found in review, not observed.
- **A resumed byte-range segment counts as a registry miss.** When a read
  from `upstream` fails, Media3 asks for the rest of the segment, and the
  Media3 engine asks the core with that partial range. The core does not
  know it, so it logs and counts a registry miss, though the playlists
  agree. The request loads through `upstream`, as it would anyway.
- **A Gradle deprecation does not fail the build.** Two plugins call
  `Configuration.setVisible`, which Gradle 9.9 deprecates and Gradle 11
  removes: detekt
  2.0.0-alpha.6 (`DetektBasePlugin`, `DetektPlugin`) and Spotless 8.9.0
  (`GradleProvisioner`, when it fetches ktfmt). So
  `org.gradle.warning.mode=fail` would fail the build, and Gradle prints a
  summary of deprecations instead. Set the mode to `fail` in
  `gradle.properties` once releases of both stop the call.
- **Ktor can change a request's URL.** `fetch`, `WebSocket` and the local
  server give Ktor the URL as the WHATWG parser writes it, and Ktor parses it
  again before OkHttp sends it: a repeated query name is regrouped
  (`?a=1&b=2&a=3` goes out as `?a=1&a=3&b=2`), an empty pair is dropped
  (`?x=1&&y=2`, `?=x&k`), and OkHttp encodes `|` and `^` in a path. On iOS and
  macOS, characters that Apple's URL does not take, such as `[` in a query,
  are escaped (`UrlEscapes`). A URL that a CDN signed over its exact text, or
  a cache key that uses it, can then fail where a browser succeeds. Ktor
  refuses a query with a `%` that is no correct escape (`?b=50%`; in a path, Apple
  escapes it): the request
  fails, and the local server gives the player a 502. A fix that sent the
  exact URL through an OkHttp interceptor needed OkHttp to follow the
  redirects, which blocked those from http to https; it was removed. See
  specs/engine.md, "The platform's network clients".
- **Some request headers make a fetch fail.** OkHttp refuses a header value
  with a character above U+007F, which `Headers` accepts up to U+00FF, and
  Ktor refuses the headers that it sets itself: `Content-Length`,
  `Content-Type`, `Transfer-Encoding` and `Upgrade`. The request then fails as
  a network error, where a browser sends the Latin-1 value and drops or keeps
  the header. The core sends only `Range`; only an app's `httpRequestSetup`
  can add such a header. The local server leaves out `Content-Type` itself, but a
  value above U+007F in a header of the player gives the player a 502.
- **A data channel's `bufferedAmount` counts less than a browser's.**
  libdatachannel counts only its own queue, not the bytes that usrsctp took
  into its send buffer (1 MiB, usrsctp's default, which `rtcSetSctpSettings`
  can change for the whole process before the first peer connection). So
  the core's pacing of uploads (`bufferedamountlow` at 64 KiB) starts later
  than in a browser, and more data waits in the buffer.
- **A peer connection that is "disconnected" does not recover.**
  libdatachannel closes it after a disconnection, where a browser can go back
  to "connected"; there is no ICE restart. The core then connects again
  through its tracker.
- **libjuice uses one STUN server.** Of the configuration's STUN servers,
  libdatachannel's ICE (libjuice) takes one, at random, and it has no STUN
  or TURN over TCP or TLS: the polyfill skips `stuns:`, `turns:` and a TCP
  or TLS transport, and uses the other servers of the list. A browser tries
  every server.
- **A slow Wi-Fi link into the phone closes its peers.** On a 2.4 GHz link
  whose delay into the phone reached hundreds of milliseconds, the phone's
  peer timed out and closed every 10 to 60 s (the core's timeout strikes,
  once an ICE connection lost). On 5 GHz, a live peer held, but on VOD the
  phone's own fast HTTP download filled the link, and the peer closed twice.
  The rules are the web core's; a phone's Wi-Fi meets them more often than a
  computer. Not fixed: P2P falls back to HTTP, with no stall.
- **A data channel never fires `error`.** libdatachannel has no error for a
  data channel; a channel that fails closes (`closing`, then `close`).
- **A WebRTC event is lost when native memory is out.** When
  `p2pml_channel_post` cannot copy an event on libdatachannel's thread, the
  event is lost and the peer connection stays up, also for a `message`,
  `open` or `datachannel` event that JS must get. The core sees the missing
  bytes of a segment as a size mismatch or a timeout, and loads the segment
  again. Not fixed: a close of the peer connection from inside
  libdatachannel's callback can deadlock the library. A safe fix needs new
  state: a task that is allocated in advance for each peer connection, which
  then fails it on the engine thread.
