# The JS engine

The library runs the web core, unchanged, in QuickJS. This spec describes the
engine that hosts it: why it is built this way, its thread, its loop of tasks,
the globals it adds, and the rules for the code that calls it.

## Why the web core in a JS engine

A mobile peer and a browser peer help each other only when they agree on every
detail: the swarm IDs, the identity of the segments, the peer messages, and the
rules of scheduling and prefetch. The library runs the same published build of
the core as the web, so they agree by construction, also after an update.

The alternatives have a larger cost:

- **A core written again in Kotlin** removes the engine and its CPU cost, which
  is small ("What it costs"). But it must match the web core in every rule, and
  a difference splits the swarm with no error. The largest cost, WebRTC, stays.
- **A WebView that runs the core** needs a visible view on iOS to keep running,
  can be suspended while the sound plays in the background, and has no API that
  keeps its WebRTC connections alive. Each of these stops P2P while the player
  goes on.

**The engine is Bellard's QuickJS, with a binding of our own.** One engine on all
platforms shares the binding and the native code. The core is driven by events of
other threads: network callbacks, messages of data channels, timers. The C API of
QuickJS has what this needs: ES modules, a loop of Promise jobs that the host
runs, JS functions that are kept as values, and typed arrays over native memory
with no copy. The Kotlin wrappers of QuickJS do not give all of this. quickjs-ng
has almost the same C API and was 1.1 to 1.4 times slower at the work that the core does.
JavaScriptCore on Apple platforms is a proposal,
[javascriptcore-on-ios.md](proposals/javascriptcore-on-ios.md).

**WebRTC is libdatachannel,** because it is small and has only what the core
needs. libwebrtc is twice its size and has no `bufferedAmountLowThreshold`.
libdatachannel has one main maintainer, and its usrsctp is that maintainer's
fork. An app that ships it has its own copy of Mbed TLS, so its developer answers
the questions of the stores about encryption with that in mind.

## What it costs

Measured on a OnePlus 7 (2019, Snapdragon 855, Android 12) with the release build of
the sample, BBB at 1080p, compared with Media3 alone. CPU is in percent of one
core. The limits are the ones that a change of this design must keep. The scripts are in
[`tools/phone-measure`](../tools/phone-measure/README.md).

| Check                  | Limit                                             | Measured                                                         |
| ---------------------- | ------------------------------------------------- | ---------------------------------------------------------------- |
| CPU, no peer           | The library adds less than about 10 %             | 3 to 5 %, by the network                                         |
| CPU, sharing           | No more than Chrome's sharing of the same traffic | About 6 % for 0.37 MiB/s; Chrome 9.8 %                           |
| Memory                 | Stable in a run of 15 minutes                     | Live: 115 to 147 MiB, against 71 to 77 MiB for Media3 alone      |
| Temperature            | No change of the thermal state in 15 minutes      | No change                                                        |
| Copies from the origin | Near those of two browsers on the same stream     | 1.002 with one browser, 1.000 with two; two browsers alone 1.000 |

- **WebRTC is the largest part:** 9 to 10 % with one peer, for a full share. The JS engine
  takes 1 to 2 %.
- **With no peer, the cost is the path of the bytes after HTTPS:** the coroutines
  of Ktor that hand a response to `fetch`, in pieces of about 7 KiB. HTTPS costs
  about the same as in Media3's own loader.
- **On VOD, the memory grows** with the segments that the core keeps for the
  peers, up to the limit ("The memory for segments"). A stream of 245 MB with a peer went
  from 149 to 338 MiB, and stayed there.
- **A paused player that stays a peer** used 9 % of the battery in 10 minutes, at a full share.
- **A live DASH MPD with a long window** costs much more
  ([KNOWN-ISSUES.md](../KNOWN-ISSUES.md)).
- **Not measured:** a current mid-range phone, peers behind NATs or on other networks, and the
  use of the battery against Media3 alone.
- **Measure a release build,** and compare only runs of one day and one network. In a
  debuggable build, ART interprets most of the Kotlin code. The sample's own
  listeners cost about 1.5 %.

## Where the code is

| Part                                     | Code                                                                                       |
| ---------------------------------------- | ------------------------------------------------------------------------------------------ |
| QuickJS, Bellard's release as released   | `native/cmake/deps.cmake` (the downloaded sources)                                         |
| The engine: the loop, globals, eval      | `native/src/engine.h`, `native/src/engine.c`                                               |
| The polyfills: JS, and their C helpers   | `native/src/polyfills/*.js`, `native/src/encoding.c`, `native/src/engine.c`                |
| URL parsing: Ada (C++), and its C glue   | `native/cmake/deps.cmake` (the downloaded sources), `native/src/url.c`                     |
| The web core's bundle, as a module       | `native/package.json` (the npm package), `native/src/modules.c`                            |
| DOMParser: xmldom, as CommonJS files     | `native/package.json` (the npm package), `native/src/modules.c`, `polyfills/dom_parser.js` |
| The channels of the network's items      | `native/src/channel.h`, `native/src/channel.c`                                             |
| fetch: the requests, and their events    | `native/src/http.h`, `native/src/http.c`, `native/src/polyfills/fetch.js`                  |
| WebSocket: the sockets, and their events | `native/src/websocket.h`, `native/src/websocket.c`, `native/src/polyfills/websocket.js`    |
| The network clients, over Ktor           | `core/src/commonMain/…/http/HttpBridge.kt`, `WsBridge.kt`                                  |
| WebRTC's library, libdatachannel         | `native/cmake/deps.cmake` (the downloaded sources), `native/test/rtc_test.c`               |
| WebRTC: the peers, over libdatachannel   | `native/src/rtc.h`, `native/src/rtc.c`, `native/src/polyfills/webrtc.js`                   |
| The player bridge: the core of a player  | `native/src/player.h`, `native/src/player.c`, `native/src/polyfills/player.js`             |
| The player bridge for Kotlin             | `core/src/commonMain/…/player/CoreSession.kt`                                              |
| The public Core and its settings         | `core/src/commonMain/…/core/Core.kt`, `CoreConfig.kt` (see [api.md](api.md))               |
| The JNI glue, nothing else               | `native/src/jni.c`                                                                         |
| Who connects to the local server         | `native/src/peer.h`, `native/src/peer.c` (see [local-server.md](local-server.md))          |
| The engine, as the public Core uses it   | `core/src/commonMain/…/engine/CoreEngine.kt`                                               |
| The engine for Kotlin                    | `core/src/commonMain/…/engine/JsEngine.kt`                                                 |
| The C engine's functions for Kotlin      | `…/engine/NativeEngine.kt`: `androidMain` over JNI, `appleMain` over cinterop              |

The engine is plain C, so that iOS calls the same code through cinterop, and
native libraries such as libdatachannel call it with no JNI. The C code,
QuickJS, Ada and libdatachannel make one shared library, `libp2pml.so`. Ada
and libdatachannel are C++: the library links libc++ statically on Android,
and exports only the JNI functions. For iOS, tvOS and macOS, the same sources without
the JNI glue make one static library, `libp2pml.a`, which Kotlin/Native puts
into its own (`core/src/nativeInterop/cinterop/p2pml.def`). Each API that the
engine uses is on all of them, so one source set, `appleMain`, serves them. A Mac
is where this code is developed and tested first.

The external sources are downloaded at build time, not kept in the
repository: QuickJS, Ada, and the WebRTC library (see "The WebRTC
library"). `native/cmake/deps.cmake` gives the URL and the sha256 of each
archive, and the Gradle task `:native:fetchNativeDeps` downloads them once
into `native/.deps` (outside `build/`, as AGP's `.cxx`: `clean` keeps them),
before any CMake configure. A wrong hash fails the build. Only usrsctp is
patched (see "The WebRTC library"), and a patch that does not fit fails the
build too. Their code is compiled without warnings and outside clang-tidy;
their headers are system headers.

## One engine, one thread

An engine has one QuickJS runtime and one thread. The platform creates the
thread (with a 2 MiB stack) and calls the engine's blocking `run` on it. `run`
creates the runtime on that thread, so that QuickJS measures its stack from
there (it stops JS at 1 MiB of stack, its default), runs the loop until the
engine is closed, then frees the runtime and returns.

Only the engine thread touches the runtime. A call that needs the runtime
from another thread posts a task. In Kotlin, a call that needs the runtime
throws `IllegalStateException` on any other thread.

## The loop

The engine runs posted tasks one at a time, in the order they were posted.
Any thread posts a task; posting returns false once the engine is closed, and
the task then stays with the caller.

After each task, the engine runs QuickJS's Promise jobs until none is left,
before the next task: as a browser runs microtasks after a task. So a Promise
that a task resolves has run its reactions before the next task starts.

A timer that is due (see "Globals") runs as a task does, with the Promise
jobs after it. Tasks and due timers take turns, so a long queue of one does
not stop the other.

## Globals

The engine adds the globals of a browser that the web core uses and QuickJS
does not have. They are in C or in the built-in JS polyfills (see
"Polyfills"), so iOS gets the same ones.

- **`setTimeout(callback, delay, ...args)` and `clearTimeout(id)`**, as in a
  browser, with two differences: the callback must be a function, else
  `setTimeout` throws a `TypeError` (a browser also takes a string of code);
  and there is no `setInterval`, which the core does not use. The delay is
  converted as WebIDL's `long` is: NaN and Infinity are 0, a number is taken
  modulo 2³² as a signed 32-bit integer (so 2³¹ is negative), and a negative
  delay is 0. As in a browser, a timer set by a timer that is nested more
  than 5 deep has a delay of at least 4 ms, so a chain of `setTimeout(f, 0)`
  does not keep the thread busy. The callback gets the global object as
  `this`. The id is a positive number that grows; `clearTimeout` with an
  unknown id does nothing. Due timers run in the order of their deadlines,
  then in the order of their `setTimeout` calls.
- **`performance.now()`**: milliseconds since the engine started, with a
  fraction.
- **The clock** of the timers and of `performance.now()` is monotonic
  (`CLOCK_MONOTONIC`, on Apple platforms `CLOCK_UPTIME_RAW`): it does not
  follow changes of the wall clock, and it stops while the device sleeps, as
  Chrome's does.
- **`console.debug`, `log`, `info`, `warn` and `error`** write one line to
  the log: the arguments, joined by spaces. A string is written as it is, an
  `Error` as its string and then its stack on the next lines, and any other
  value converted as `${value}` does (an object gives `[object Object]`; a
  Symbol, which cannot be converted, gives a placeholder). There is no `%s`
  or `%c` substitution. On Android the log is Logcat, with the tag `P2PML`:
  `debug` at DEBUG, `log` and `info` at INFO, `warn` at WARN, `error` at
  ERROR. On iOS and macOS it is the unified log, where each line starts with
  `P2PML`: `log` and `info` have its type Info, and `warn` its type Default,
  which has no name for a warning. The text is public there, as in Logcat, so
  whoever has the device can read it. A `console` call that the close stops,
  or that starts after it, writes nothing and throws the close's error.
- **`window`**, which is `globalThis`.
- **`navigator`**, with only `userAgent`: a string that the platform gives
  when it creates the engine. JS cannot assign either of them, as in a browser
  (in strict code, an assignment throws a `TypeError`). On Android it is
  `P2PMediaLoaderNative/<library version> (Android <release>)`, and on Apple
  platforms it has their name and version, such as `(iPhone; iOS 18.1)`,
  `(tvOS 18.1)` and `(macOS 15.1)` (`UserAgent.kt`). An iPad has "iPhone" in it too. The core reads it for its
  own default of the segment memory limit, which the library replaces ("The
  memory for segments"). The core's logger, the `debug`
  package, adds `%c` colour codes to its lines for "AppleWebKit/" or
  "Firefox/", which `console` does not substitute; this value has neither.
- **`TextEncoder` and `TextDecoder`** of the WHATWG Encoding Standard, for
  UTF-8 only: `encode`, and `decode` of an `ArrayBuffer`, a
  `SharedArrayBuffer` or a view of one, with the options `fatal` and
  `ignoreBOM`. A label of another encoding throws a `RangeError`, as an
  unknown label does. `decode` with `{stream: true}` and `encodeInto` throw a
  `TypeError`: the core does not use them.
- **`URL` and `URLSearchParams`** of the WHATWG URL Standard: Ada, the URL
  parser of Node.js, parses and serializes, as the standard defines, IDNA
  hosts included. `URL.createObjectURL` and `revokeObjectURL` (File API)
  are absent: the core does not use them.
- **`btoa` and `atob`** of the HTML Standard: `atob` is the forgiving base64
  decode. A code unit above U+00FF (`btoa`) or input that is not base64
  (`atob`) throws a `DOMException` named `InvalidCharacterError`.
- **`DOMException`** of WebIDL: an `Error`, with `name`, `message`, the
  legacy `code` and the legacy constants.
- **`Event` and `EventTarget`** of the DOM Standard. An `EventTarget` has no
  parent, so an event is dispatched at its target only: capture listeners
  first, then the others, in the order added; there is no capture or bubble
  path. `addEventListener` takes the options `capture`, `once`, `passive` and
  `signal`, and a function or an object with `handleEvent`. The legacy
  members of `Event` (`srcElement`, `returnValue`, `cancelBubble`,
  `initEvent`) are absent.
- **`AbortController` and `AbortSignal`**: `abort(reason)`, `aborted`,
  `reason`, `throwIfAborted`, `onabort` and `AbortSignal.abort`. The default
  reason is a `DOMException` named `AbortError`. `AbortSignal.timeout` and
  `AbortSignal.any` are absent: the core does not use them.
- **`ErrorEvent`** of the HTML Standard: `message`, `filename`, `lineno`,
  `colno` and `error`. The core makes one when a `WebSocket` cannot be
  created.
- **`fetch`, `Headers`, `Request` and `Response`** of the Fetch Standard, for
  what the core does: a GET or HEAD with headers, a streamed body, and an
  abort. The platform's HTTP client does the network work (see "The
  platform's network clients").
  - `Headers`: names are case-insensitive, values are joined with `, `, and
    iteration is sorted by name. A name that is not an HTTP token, or a value
    with NUL, CR, LF or a code point above U+00FF, throws a `TypeError`. A
    response's headers cannot change.
  - `Request(input, init)`: `url`, `method`, `headers` and `signal`. There is
    no document base, so a relative URL throws a `TypeError`; so does a
    `body`, which the core never sends. `mode`, `credentials`, `cache` and
    `priority` are taken and ignored: there are no cookies and no HTTP cache.
  - `Response`, which only `fetch` makes: `ok`, `status`, `statusText`,
    `url`, `redirected`, `headers`, `body`, `bodyUsed`, `arrayBuffer()` and
    `text()`. A HEAD response and a status without a body (101, 103, 204,
    205, 304) have no `body`.
  - The `body` is a stream with `getReader()` (`read`, `cancel`,
    `releaseLock`), `locked` and `cancel()`; `ReadableStream` is not a
    global. A cancel cancels the request.
  - `fetch(input, init)` sends `navigator.userAgent` as `User-Agent`, unless
    the request has one. An aborted signal rejects at once with its reason.
    An abort before the response rejects the `fetch`; after it and before
    the body's end arrives, the pending and later reads; both cancel the
    request. A network failure rejects with
    `TypeError("Failed to fetch: <reason>")`.
  - Absent, as the core does not use them: a request body, `clone()`,
    `json()`, `blob()`, `formData()`, `Response`'s constructor and static
    methods, cookies and the HTTP cache.
- **`WebSocket`** of the WebSockets Standard, with **`MessageEvent`** and
  **`CloseEvent`** of the HTML Standard, for the core's trackers. The
  platform's WebSocket client does the network work (see "The platform's
  network clients").
  - `new WebSocket(url, protocols)`: `ws:` and `wss:`, and `http:` and
    `https:`, which become `ws:` and `wss:`. Another scheme, a fragment, a
    subprotocol that is not an HTTP token, or one that is there twice, throws
    a `SyntaxError` `DOMException`.
  - `url`, `readyState` and its constants, `protocol` and `extensions` (the
    server's), `bufferedAmount`, `binaryType`, `send`, `close`, and the
    `onopen`, `onmessage`, `onerror` and `onclose` handlers.
  - `binaryType` is `"blob"` by default, as in a browser, but a binary
    message is always an `ArrayBuffer`: there is no `Blob`. The core sets
    `"arraybuffer"`.
  - `send(data)`: a string goes as UTF-8 text, an `ArrayBuffer` or a view as
    binary. While connecting it throws an `InvalidStateError`. After the
    close starts, the data is dropped and counts in `bufferedAmount`, as in a
    browser; else `bufferedAmount` is 0, because the platform queues.
  - `close(code, reason)`: a code other than 1000 or 3000–4999 throws an
    `InvalidAccessError`, a reason over 123 bytes of UTF-8 a `SyntaxError`.
    While connecting, it fails the connection: `error`, then `close` with
    1006, in a later task. With no code, the close frame has 1000 (OkHttp
    always sends a code; a browser sends none).
  - A failed connection, or one the network cuts, fires `error` (an `Event`),
    then `close` with 1006, not clean. A message's `origin` is the URL's
    origin.
  - The handshake sends `navigator.userAgent` as `User-Agent`, and no
    `Origin`: there is no page. There are no pings, as in a browser.
  - Not checked, as the core asks for no subprotocol: that the server's
    subprotocol is one that the socket asked for.
- **`RTCPeerConnection`**, **`RTCDataChannel`** and
  **`RTCSessionDescription`** of WebRTC, with **`RTCPeerConnectionIceEvent`**
  and **`RTCDataChannelEvent`**, for the core's peers: data channels only.
  libdatachannel does the network work (see "The WebRTC library").
  - `new RTCPeerConnection(configuration)`: `iceServers` (`urls`, a string or
    a list; `username` and `credential` for TURN) and `iceTransportPolicy`.
    A URL that is not STUN or TURN, one that libdatachannel cannot parse, or
    an empty `urls` list throws a `SyntaxError`; TURN with no credential an
    `InvalidAccessError`. STUN or TURN over TLS or TCP is skipped, as
    libjuice skips it (KNOWN-ISSUES.md).
  - The steps of the spec: `createOffer()` and `createAnswer()` resolve with
    a description that is not set; `setLocalDescription(description)` sets a
    new one of its type, equal to it (libdatachannel's ICE credentials and
    fingerprint belong to the transport; the given SDP is not read);
    `setRemoteDescription(description)`. Each sets `signalingState` and fires
    `signalingstatechange` before its promise resolves. There is no trickle
    ICE: `localDescription`, read when gathering is complete, has every
    candidate, as the core sends it; the one `icecandidate` event has a null
    candidate, after `icegatheringstatechange` to `"complete"`.
  - `iceGatheringState`, `iceConnectionState` and their events;
    `datachannel`, whose channel then fires `open`.
  - `createDataChannel(label)`: ordered and reliable; another option throws a
    `NotSupportedError`.
  - `RTCDataChannel`: `label`, `ordered`, `readyState`, `bufferedAmount`
    (libdatachannel's queue, read when asked), `bufferedAmountLowThreshold`,
    `binaryType`, `send`, `close`, and the `onopen`, `onmessage`,
    `onbufferedamountlow`, `onerror`, `onclosing` and `onclose` handlers. A
    binary message is always an `ArrayBuffer` (there is no `Blob`), as the
    core asks.
  - `send(data)`: a string as text, an `ArrayBuffer` or a view (only its
    bytes) as binary. Not open: an `InvalidStateError`; above the maximum
    message size: a `TypeError`.
  - `close()` of a channel: `"closing"`, then `close`; a channel that the
    other side closes fires `closing`, then `close`. `close()` of the peer
    connection: every state `"closed"`, its channels closed with no event, as
    the spec; again does nothing.
  - Not there, as the core does not use them: `RTCIceCandidate`,
    `addIceCandidate`, `getStats`, `connectionState`, `negotiationneeded`,
    renegotiation and ICE restart.
- **`DOMParser`**, for the core's DASH parser, which reads `DOMParser` from
  `window` once, when the bundle loads.
  `new DOMParser().parseFromString(text, type)` gives the document of
  `@xmldom/xmldom`'s `DOMParser` (the DOM that the core walks: elements,
  attributes, child nodes, text). `native/package.json` names xmldom apart from
  the core, and `native/package-lock.json` pins its exact version and its
  tarball's sha512. The core's DASH parser (mpd-parser) depends on xmldom
  too, but the bundle does not import it: a core update does not change the
  engine's xmldom. The build embeds its `lib/*.js` files as published
  (`p2pml_xmldom` in `native/CMakeLists.txt`), with no copy in the
  repository. The polyfill loads them at the first `parseFromString`, so an
  engine that parses no MPD never compiles them. A file loads through the
  native `commonJs(name)`, which compiles the embedded file as Node's wrapper
  does, `(function (exports, require, module) {` + source + `\n})`, under its
  file name, so that a stack trace names the file and its lines; an unknown
  name throws a `ReferenceError`. The polyfill's `require` takes `./name` and
  keeps each file's exports, as Node does.

## Polyfills

A global that is mostly API surface is written in JS, with its byte work in
C. The base64 byte work of `btoa` and `atob` is QuickJS's own: the
`Uint8Array` base64 functions, with `fromBase64` in its "loose" mode, which
is the forgiving decode. The parsing and serializing of `URL` and
`URLSearchParams` is Ada's, which `url.c` calls through Ada's C API. The JS
files are in `native/src/polyfills/`; the build turns each into a C array
(`embed_js` in `native/CMakeLists.txt`), so they are part of `libp2pml.so`.
When the engine starts, after the globals in C, it evaluates each file in the
order the build lists them. A file is one
function expression, `(natives) => { … }`, which the engine calls with an
object of C helpers; the helpers do not become globals. If a polyfill fails,
the engine does not start, as when the runtime cannot be created.

A polyfill can also put helpers on that object for the polyfills after it:
`webidl.js` gives WebIDL's object test, the conversions of a USVString, of
options and of a sequence of pairs or a record, the count of required
arguments, interface constants, the iterator of a pair iterable, and the way a
class or an operation becomes a global; `events.js` gives `on…` handler properties,
the dispatch of a trusted event, and abort steps that run before a signal's
`abort` event, for the shims of `fetch`, `WebSocket` and WebRTC.

## The platform's network clients

The network work is the platform's. The engine keeps the items that it runs
for JS in channels (`native/src/channel.c`): an id for each item, the open
ones, one JS listener, and the item's events, which the platform posts from
any thread and the engine gives to JS in tasks. When JS cannot take an event
that it needs (out of memory, or a defect of the polyfill), the channel stops
the item and gives JS a failure in its place, if JS can take that (if JS's
own memory is out too, the item waits until the core's own timeout). At the
close, it stops each open item.

For `fetch`, the engine calls the platform's client (`p2pml_http_client` in
`native/src/http.h`) on the engine thread, to start a request (method, URL and
headers) and to cancel one. The platform then gives the request's events from
any thread: a response (status, status text, URL after redirects, headers),
any data, then an end; or a failure at any point. Each event is copied into a
task, so JS gets it on the engine thread, after the tasks before it.

- **The bytes** are copied once, from the platform's buffer into memory that
  the JS `ArrayBuffer` of the chunk then owns.
- **No backpressure:** the platform reads as fast as the network gives, and
  the chunks wait in the queue of tasks while JS is busy. A segment bounds
  them: a few MB.
- **Cancel:** after the engine cancels a request (an abort, a cancel of the
  body, or the close), no event of it reaches JS; a late one is dropped.
- **Android and iOS:** the client is `HttpBridge`, over Ktor, in common
  Kotlin code: a coroutine per request, which reads the body in chunks of up
  to 64 KiB. On Android, Ktor's OkHttp engine; one Ktor client per process.
  It follows redirects, except one from `https` to `http` (as Media3's
  `DefaultHttpDataSource` by default): `fetch` then gives the redirect's own
  response. When a redirect leads to another host, the client removes the
  `Cookie` header, as a browser does not send a cookie to a host that it is
  not for. A subdomain is another host too, because the header does not say if
  the cookie is for the whole domain. Only an app's `httpRequestSetup` can set
  that header. The client has no cookies of its own, no HTTP cache and no call
  timeout (the core has its own timeouts, and aborts). A read that waits 30 s
  for bytes (also for the response's headers) fails: far above the core's
  default timeouts (3 s with no bytes, 10 s to the first byte), it ends a read
  that stalled after the core gave up, because a cancel does not stop a
  blocked read, and such a read would hold its thread and socket for good. A
  core timeout that is set above 30 s is cut to 30 s. It connects within 10 s,
  and starts up to 6 requests at once to one host (OkHttp's per-host limit
  counts a request until its headers arrive, not while its body downloads). A
  response of any status is a response. The engine for Kotlin delivers the
  events only while its native engine exists, under the lock that the free
  takes.
- **On iOS and macOS** the client is Ktor's `Darwin` engine over an
  `NSURLSession` of its own, which keeps nothing on the disk and has no
  cookies and no cache. What differs: the 30 s with no bytes also limit the
  connection, which has no limit of its own there (the core stops a request
  that has no byte after 10 s); a cancel stops a read at once; up to 6
  connections are open to one host, each until its body ends; a response comes
  with the first byte of its body, and not with its headers; Apple adds
  `Accept-Language`, with the languages of the user; and a compressed body
  arrives decoded and with no length, also when the request did not ask for
  it. A request with `Range` asks for no compression (`WholeRanges`): Apple's
  client would take a cut piece of a gzip stream for the whole body.
- **A response that Ktor refuses** fails the request on iOS and macOS: one
  with a wrong header, such as a name with a space, and one that is not HTTP,
  after a redirect to `data:` or `file:`. Ktor throws there in a call from
  Apple's code, which would end the app, so our delegate of the session checks
  each response first (`ResponseCheck` in `SharedHttpClient.apple.kt`). On
  Android a wrong header passes.
- **Cleartext HTTP** follows the app's network security config: from
  `targetSdk` 28 on, Android refuses it unless the app allows it, and the
  request fails as a network error. The library's manifest asks only for
  `INTERNET`; only its device-test APK allows cleartext, for its local
  server.

For `WebSocket`, the engine calls the platform's client (`p2pml_ws_client` in
`native/src/websocket.h`) on the engine thread, to open a socket (URL and
subprotocols), send a message, start the closing handshake, and stop a
socket. The platform gives the socket's events from any thread: an open (the
server's subprotocol and extensions), any messages, then a close (code,
reason, whether it was clean, whether the connection failed). An open or a
message that JS cannot take fails the socket (JS gets `error`, then `close`
with 1006), so that JS never goes on as if it got every message. A `close()`
while connecting, such a failure, and the close of the engine stop a socket:
no event of the platform reaches JS after that, but the platform can still
send a close frame of any code.

- **Text with invalid UTF-8** from the server: on Android, OkHttp decodes it
  with U+FFFD. A browser fails the connection: JS gets `error`, then `close`
  with 1006, and the server gets 1007.
- **Text** crosses JNI as UTF-8 bytes, in both directions: JNI's strings
  are modified UTF-8, which differs above U+FFFF (a peer id in a tracker
  message can hold any code point).
- **Android and iOS:** the client is `WsBridge`, over Ktor's `WebSockets`
  plugin on the same client as `fetch`: a coroutine per socket. OkHttp's
  read timeout does not count the time between frames, so a tracker that is
  silent for minutes does not fail the socket; a frame that stalls for 30 s
  does. A stop cancels the socket's coroutine:
  Ktor then sends a close frame (code 1011, or 1000, as its cancel goes),
  also after a handshake that was still running, and on Android OkHttp waits
  up to 60 s for the server's answer.
- **On iOS and macOS** the socket is an `NSURLSessionWebSocketTask`. The time
  with no bytes does not count once it is open. A `close()` gives JS its
  `close` event at once, with JS's own code, and does not wait for the
  server's answer.

Both clients run over OkHttp 5 on Android, which needs API 37: apps that use
the library compile against Android API 37 or later (`minCompileSdk`).

## The WebRTC library

WebRTC's data channels come from libdatachannel (C++, with a C API,
`rtc.h`), built from source with the rest of the native code and linked into
`libp2pml.so`. It needs libjuice (ICE), usrsctp (SCTP), plog (its log) and
Mbed TLS (DTLS). Its own log is off.

- **The sources** are downloaded as the other external sources (see "Where
  the code is"): libdatachannel at a release tag, its dependencies at the
  commits that the tag pins as submodules, and Mbed TLS as its 3.6 LTS
  release, which libdatachannel needs (Mbed TLS 3).
- **Our patch of usrsctp** (`native/cmake/usrsctp-timer.patch`): as released, its
  timer thread wakes every 10 ms for as long as the process runs, also with no
  peer, which costs battery. With the patch, it sleeps until the next timer is
  due, and a new timer that is due earlier wakes it. A timer still fires at most
  10 ms late. The time comes from a clock that stops while the device sleeps, as the
  thread's sleep does. The test is
  `native/test/sctp_timer_test.c` (ctest `sctp_timer`).
- **Data channels only:** `NO_MEDIA` and `NO_WEBSOCKET` (`WebSocket` is
  the platform's, see "The platform's network clients"), and libjuice has
  no TURN server code. Mbed TLS gets one option beyond its defaults,
  `MBEDTLS_SSL_DTLS_SRTP` (`native/src/mbedtls_user_config.h`), without
  which libdatachannel does not compile, also with no media.
- **The test**, `native/test/rtc_test.c` (ctest `rtc`): two peer
  connections in one process connect (on the host, also with no network:
  only the host build lets libjuice gather loopback candidates), each with the
  other's whole description once its ICE gathering ends (as the core sends
  its SDP through a tracker), and send text, binary, empty and 64 KiB − 1
  messages both ways. With `-DP2PML_RTC_TEST=ON`, the Android build makes
  the same test, to run on a device with `adb`: for each ABI, it is also the
  check that the libraries compile for Android.
- **The binding** (`native/src/rtc.c`) calls `rtc.h` from the engine's C,
  with libdatachannel's own negotiation off (the polyfill takes the steps).
  A peer connection is an item of the engine's channel, as a socket of
  WebSocket; its data channels are libdatachannel's numbers. An open data
  channel, its open or a message that JS cannot take fails the peer
  connection: libdatachannel deletes it, and JS gets a `"failed"` ICE
  connection and the channels' `close`.
- **Threads:** libdatachannel calls back from its own threads, and a callback
  can still run while or just after its peer connection is deleted. Each
  peer connection's user pointer is its own id, not memory; one table for the
  process maps that id to its engine. A callback posts only while it holds
  the table's lock and finds its id there, and the stop of a peer connection
  (its close, a failure, or the engine's close) takes it out of the table
  before it deletes the data channels and the peer connection. So no
  callback reaches an engine after the close. `rtcCleanup` is never called:
  it would delete the objects of every engine; libdatachannel's threads stay
  for the life of the process.
- **The cost:** libdatachannel adds 2.03 MB to the arm64 `libp2pml.so`
  (3.63 MB in all, stripped). Mbed TLS is built without its debug log
  (`MBEDTLS_DEBUG_C`): with it, each DTLS record goes through the debug
  functions, although libdatachannel sets no debug callback.

## The player bridge

The library's public `Core` (see [api.md](api.md)) has the JS core's calls;
the bridge is how they reach the core in the engine. It is not a browser API:
`native/src/polyfills/player.js` is the glue around the core, installed as
the polyfills are, and `native/src/player.c` gives it its natives. A player
integration does what a web player's adapter does (the web repository's
`specs/player-adapters.md`): it gives the core every manifest, loads the
segments through it, loads every other request itself, and reports the
playback state.

- **The events,** from Kotlin to JS: `CoreSession` (Kotlin, any thread)
  posts each one as a task, and on the engine thread `playerEvent` (JNI)
  gives it to the glue's listener as `(id, name, ...texts)`, as a channel
  does (`p2pml_listener_call`). An event can also have bytes, after its
  texts: they reach JS as a `Uint8Array`, copied once from the Kotlin
  `ByteArray`. A range is `"start-end"`, inclusive, or none.
  - `start(config)` imports the core and makes it, once, with the JSON
    object `config` as its settings and the HLS and DASH parsers. QuickJS loads the
    module in the Promise jobs of this event's task, which run before the
    next task: the next event finds the core. A function of the platform's
    in the settings (`swarmId`, `streamIdBuilder`, `segmentFilter`,
    `httpRequestSetup` or `validateP2PSegment`, for both stream types or in
    `mainStream` or `secondaryStream`) is `{"function": n}` there: the
    glue gives the core one JS function for each `n` (see the functions
    below).
  - `manifest(id, url, requestedUrl, data)` is `processManifest`, with the
    URL after redirects and the one asked for, as the HLS.js adapter gives
    them: a query, answered at once with the core's result and the
    placement of `liveDelayFor`, `playerBufferFor` and `maxLiveLatencyFor`
    (specs/api.md), or `null`. The core ignores a manifest that it cannot
    parse (only its debug log shows it), which costs P2P only; an exception
    from `processManifest` is reported, and the answer is `null`.
  - `segmentIndex(id, url, range, data)` is `processSegmentIndex`, with the
    bytes of a DASH `SegmentBase` index (the `sidx` box, or data that starts
    at a box and holds it, such as the init segment and the index of one
    request): a query, with the same answer as `manifest`.
    `isIndex(id, url, range)` is `isSegmentIndex`: a query.
  - `loadable(id, url, range)`, `config(id)`, `streams(id)`,
    `stream(id, runtimeId)` and `hasSegment(id, url, range)` are
    `isSegmentLoadable`, `getConfig`, `getStreams`, `getStream` and
    `hasSegment`: queries, answered at once. A stream is the JS core's
    snapshot, as the details of `onStreamAdded` give it. In the answer of
    `config`, a function of the platform's is `{"function": n}` again, so
    that `getConfig()` gives the platform's function object back.
  - `dynamicConfig(config)` is `applyDynamicConfig`, with the JSON object
    `config`, whose functions are markers as in `start`;
    `manifestResponseUrl(url)` is `setManifestResponseUrl`.
  - `answer(id, json)` answers the platform's async call `id` (see the
    async functions below).
  - `load(id, url, range)` is `loadSegment`: as in JS, a URL that the core
    does not know fails.
  - `abort(url, range)` is `abortSegmentLoading`; `destroy()` is `destroy`,
    which, as in JS, readies the core for the next source.
  - `playback(bufferAhead, rate)` is `updatePlayback`, with the two numbers
    as text.
  - `listen(event)` and `unlisten(event)`: from then on, the core's event
    `event` (an `onXxx` name of its `CoreEventMap`) goes, or no longer goes,
    to Kotlin. `Core` sends them at its first listener of an event and after
    its last, so that JS forwards only the events that an app listens to;
    the chunk events come for each chunk. The glue attaches the listeners
    that were asked for before the core was made when it makes the core.
- **The answers,** from JS to Kotlin, one for each query and each load,
  through the natives and the client of `p2pml_engine_run` (`PlayerSink` in
  Kotlin):
  - `playerValue(id, json)`: a query's value; with no core, `false` for
    `loadable`, `hasSegment` and `isIndex`, and `null` for the others;
  - `playerData(id, bytes, bandwidth, main)`: the whole segment, copied once
    from its `ArrayBuffer` into a Kotlin `ByteArray` (`loadSegment` gives the
    segment at its end, not in parts), the bandwidth the core measured, and
    whether the segment's `streamType` is `"main"`;
  - `playerFail(id, type, message)`: the core's error type (`"failed"`,
    `"aborted"`) and its message. `destroy` fails the open loads as
    `"aborted"` before it calls the core's `destroy()`, which can throw. The
    core keeps one load for each stream type (main, secondary): a new load
    of the same type aborts the open one. So the integration loads one
    segment at a time for each type, as HLS.js does.
- **The core's events,** from JS to Kotlin, with no call:
  `playerCoreEvent(name, json)` gives the core's event with its details as
  JSON (`PlayerSink.coreEvent` in Kotlin). The two chunk events, whose JS details are arguments, give an
  object with the arguments' names. An error or a warning is
  `{name, type, message, timestamp, cause}`: JSON would drop its `message`,
  which is not enumerable. An exception while the glue serializes an event
  is reported, never thrown into the core. `Core` gives the details to its
  listeners on a background thread (specs/api.md, "Events").
- **The platform's functions,** from JS to Kotlin, with an answer: the JS
  function of `n` calls the native `playerCall(n, json)` with its argument
  as JSON, and the engine calls the client's `call` (`PlayerSink.call` in
  Kotlin) on the engine thread, which waits for it. The client gives its
  answer during the call: `{"value": v}`, where `null` is JS's
  `undefined`, or `{"error": message}`, which the JS function throws as an
  `Error`; a call with no answer throws too. `Core` numbers each function
  object once for each kind, so that one object is one JS function: the
  JS core keeps a `swarmId` function's answer by function. On the engine
  thread, a call that waits for an answer of the bridge throws
  `IllegalStateException` in Kotlin: it would wait for itself.
- **The platform's async functions** (`httpRequestSetup`,
  `validateP2PSegment`, which the glue knows by their keys): the JS function
  of `n` returns a Promise. It keeps the Promise by a call id, and calls the
  native `playerCallAsync(n, id, json, bytes)`, with the segment's
  `ArrayBuffer` for the validator, copied once into a Kotlin `ByteArray`.
  The engine calls the client's `call_async` (`PlayerSink.callAsync`) on the
  engine thread, with no wait. Kotlin runs the function on a
  background thread and answers later with the event `answer(id, json)`, as `call`'s
  answer, which resolves or rejects the Promise. An answer after the close
  is dropped; a Promise left open ends with the engine. The glue turns the
  setup's `{url, headers}` into a fetch `Request`, with the abort signal and
  the core's `Range`.
- **When JS does not take an event** (an exception, out of memory), the
  listener's error is reported, and the call fails at once: a query gives no
  value, a load fails.
- **The close:** an engine that closes answers nothing more. `JsEngine`
  fails every open call when its thread ends, and a call that comes after
  the close fails at once: no caller waits for an engine that has gone.
- **A wait** suspends the caller's coroutine and holds no thread. A cancel of
  that coroutine ends the wait; for a load that has no answer yet, it also
  posts `abort`, after the `load`. The caller never goes on on the engine
  thread, also when its context has no dispatcher.
- **The background threads,** for the app's functions, its listeners, the HTTP client
  and the local server, are the library's own (`ioDispatcher`), so an app that blocks
  its own ones does not stop the library. On Android, they are limited views of
  `Dispatchers.IO`. On Apple platforms, each thread of `Dispatchers.IO` wakes 10 to 20
  times a second also when it is idle, and an app can use up those of
  `Dispatchers.Default`. So a task runs on a serial queue of the library there, which
  always gets a thread.

## The memory for segments

The core keeps the segments that it loaded in the engine's memory, up to
`segmentMemoryStorageLimit`. On VOD, it keeps what the player played until the
limit, and with a peer it also loads far ahead, up to 90% to 95% of the limit. So a
long VOD uses all of it. On live, it keeps the segments near the playhead only.

The library sets the limit when the app sets none (`MemoryLimit.kt`): a tenth
of the device's memory, 1024 MiB at most. On a Google TV with 2.4 GB of
memory, a limit of 1024 MiB takes all the swap space, and the system ends the
other apps; 256 MiB leaves 0.7 GB free. A lower limit keeps fewer segments of
a VOD for the peers.

The core has a limit of its own, from the user agent: 1024 MiB for ours on
Android and iOS, 4096 MiB on tvOS and macOS. It applies only when the device does not
tell its memory.

## Modules

JS can import one module, `p2p-media-loader-core`: the web core's bundle with
its HLS and DASH parsers (`dist/p2p-media-loader-core.es.js`), as the npm
package publishes it. Its DASH parser needs `DOMParser` (see "Globals"). QuickJS resolves a name as its default does (a name that
starts with `.` is relative to the file of the importer); any name that does
not resolve to `p2p-media-loader-core` fails with a `ReferenceError`.

- **The version** is the one that `native/package-lock.json` pins, with the
  tarball's sha512: `native/package.json` gives a range (`^`), and the build
  installs with `npm ci`, which takes only the pinned version. It is the
  release `5.1.1`, of the peer protocol `v3`. The web peers it meets must run a
  core with the same stream identity.
- **The build:** npm installs the package (`./gradlew :native:npmCi`, which
  the native build tasks depend on), and `native/CMakeLists.txt` builds the
  bundle into `libp2pml.so` (`embed_js`). It is the bundle as published, not
  minified, so that stack traces in the log are readable; the minified one is
  half the size, if the size matters more. The bundle is 486 KB (383 KB for
  the HLS-only one), and xmldom's files 162 KB more.
- **The load:** the first import compiles and runs the bundle; QuickJS keeps
  the module, so a later import gives the same namespace. The engine does not
  load it at start: an engine that never imports it costs nothing, and the
  globals of the engine exist before the core reads them. The core reads
  WebRTC once, at load; without `RTCPeerConnection` it runs without P2P.
- **The logs:** the bundle exports `debug`; `debug.enable("p2pml-core:*")`
  turns on the core's debug lines, which `console.debug` writes. `console`
  does not substitute a `%` code such as `%s`, `%d` or `%O`, so the player
  bridge (below) makes `debug` do it: when it starts the core, it sets
  `debug.formatters` for `%O`, `%o`, `%s` and `%d` to `String(value)`, so
  each value is in its place in the line. Before the bridge starts a core,
  the code stays in the line, and its value follows at the end of the line.

## Closing

Any thread closes the engine, also a task of the engine. Closing does not
wait, so the app's main thread never waits for JS:

1. The engine takes no more tasks.
2. JS that still runs, such as an endless loop, stops with an error that JS
   cannot catch. A script that Kotlin evaluates during the close, or after
   it, throws `JsEngineClosedException`, also when it completed or failed.
   The current task finishes. After it, no JS runs, Promise jobs included.

   QuickJS checks for the close only from time to time, so JS that runs, or
   starts while another thread closes the engine, can run for a short time
   after `close` returns. So a function that the engine gives to JS checks
   the close itself before it uses a resource that the close releases.

3. The open requests, sockets and peer connections are stopped (no event of
   them reaches the engine after this), and the runtime is freed, with the
   timers that did not run.
4. The tasks still queued are dropped; each frees what it holds, which is
   never a JS value. Then the thread ends.

Closing again does nothing.

## Errors

- A JS exception from a script that Kotlin evaluates throws `JsException`,
  with the exception converted to a string as its message, and its `stack`.
- An exception that JS does not catch, from a timer's callback, an event
  listener or a Promise job (a FinalizationRegistry callback), goes to the
  log as an error: `Uncaught `, then the exception as `console` writes it.
  The loop continues.
- A Promise that is rejected with no handler goes to the log as an error:
  `Uncaught (in promise) `, then the reason. It is written after the Promise
  jobs of its task or timer have run, and only if no handler was added by
  then, as a browser does; it is written once.
- Nothing is reported once the engine is closed: the error is then likely
  the close's.
- An exception from a Kotlin task is a defect of the library. The engine logs
  it as an error and runs the next task, as a browser does with an exception
  from an event handler. A `JsEngineClosedException` is not logged: the
  close caused it. So a task lets it through, not wrapped in another
  exception. An `Error`, such as `OutOfMemoryError`, ends the engine thread,
  as in any thread of the app. So does an exception from the log, which
  closes the engine. No exception of Kotlin passes through C, where it would
  skip what C has to free: the binding keeps it, closes the engine, and throws
  it when C has returned.

## Strings between JS and Kotlin

QuickJS gives strings to Kotlin, results and log lines, as CESU-8, which is
the JVM's modified UTF-8: a character outside the Basic Multilingual Plane is
a surrogate pair, each half in three bytes. So JNI reads it as it is, and
Android's CheckJNI does not stop the app; Kotlin/Native reads only UTF-8, so
its binding decodes CESU-8 itself. One difference remains: U+0000 ends the
string in Kotlin.

Kotlin gives code to QuickJS as UTF-8 bytes, followed by the NUL that QuickJS
needs.
