# Proposal: the web core in an embedded JS engine

Not a spec. This proposal describes how the library could run the P2P core,
and the measurements that decide whether it is built this way. See
"`specs/proposals/` is the one exception" in [`AGENTS.md`](../../AGENTS.md).

## The gap

The library needs a P2P core that meets web peers in the same swarm: the same
swarm IDs, the same segment identity, the same peer messages, and the same
scheduling and prefetch rules, so that a mobile peer helps a swarm as much as
a browser does. The web core is about 16,500 lines of TypeScript, tested
against real streams. A core written again in Kotlin must match it in every
detail, and stay matched with every web release.

## The design

The library runs the web core, unchanged, in a JS engine embedded in the app:

| Platform | Engine  |
| -------- | ------- |
| Android  | QuickJS |
| iOS      | QuickJS |

One engine on both platforms shares the binding and the native shims. The
engine's thread, loop and closing are in the spec [engine.md](../engine.md). The
system's JavaScriptCore on iOS would save the engine's code size there, and
possibly memory; it is the proposal
[javascriptcore-on-ios.md](javascriptcore-on-ios.md).

The engine runs the bundle the web core ships, the core and its HLS parser in
one file with no imports (`dist/p2p-media-loader-core-hls.es.js`). The library
does not bundle the core itself, so a phone runs the same published build of
the core as the web. The bundle is an ES module, which QuickJS loads as it is.
The package's `lib/` entry is for bundlers, not for engines.

### What the engine must give the core

The engine has only ECMAScript. A run of the core in Node recorded each host
global the bundle's code reads (the core and the packages bundled with it),
during a run with a peer, so the list below covers the tracker, the peer
connection, and downloads and uploads between peers. `window` and the WebRTC
classes must exist before the bundle loads: the core reads WebRTC once, at
load.

| Group             | Globals the core reads                                         | Given by                                              |
| ----------------- | -------------------------------------------------------------- | ----------------------------------------------------- |
| WebRTC            | `RTCPeerConnection`, `RTCSessionDescription`                   | libdatachannel                                        |
| Network           | `fetch`, `Request`, `Headers`, `WebSocket`                     | Ktor client                                           |
| Time              | `setTimeout`, `clearTimeout`, `performance.now`                | One event loop thread, the platform's monotonic clock |
| Logs              | `console`                                                      | The platform log                                      |
| Plain JS          | `AbortController`, `URL`, `TextEncoder`, `TextDecoder`, `btoa` | JS polyfills                                          |
| The global object | `window`                                                       | `window = globalThis`                                 |
| The user agent    | `navigator.userAgent`                                          | A value the library chooses                           |
| Probes only       | `document`, `localStorage`, `process`                          | Absent: the bundled logger checks for them            |

A record of globals cannot see everything a shim must give:

- **The members of instances.** The core reads a `Response` body in parts
  where it has `body.getReader()`, and as a whole at the end of the download
  where it does not. A streamed body is wanted, so that a download's progress
  reaches the core. The `WebSocket`, `RTCPeerConnection`, `RTCDataChannel`
  and `AbortSignal` instances need the members and events the core uses, and
  an aborted `AbortSignal` must cancel the native request.
- **Paths the run did not take.** `DOMException` is thrown when a request is
  aborted, and `atob` decodes a `data:` URI in the HLS parser. Both belong in
  the polyfills. Step 2.3a found one more: when `new WebSocket` throws (no
  `WebSocket`, or an invalid tracker URL), the core makes an `ErrorEvent`,
  which Node has; it is a polyfill too.

The network was decided in step 2.3a: `fetch` over Ktor, in common Kotlin
code, so that iOS uses the same code with Ktor's Darwin engine; on Android,
Ktor's OkHttp engine, which has HTTP/2 and the WebSocket of step 2.3b. The
`User-Agent` header is `navigator.userAgent`. OkHttp 5 needs apps to compile
against Android API 37. With R8, Ktor and its dependencies add 0.42 MB to the
sample app (5.56 MB to 5.98 MB). On the OnePlus 7, a 20 MB body went through
`fetch` at 34 to 40 MiB/s in the device test's debug build (three runs),
about 50 times the bitrate of 1080p.

Step 2.3b added `WebSocket`, over Ktor's `WebSockets` plugin on the same
client, so the network row is complete. Step 2.4b added `RTCPeerConnection`
over libdatachannel, called from the engine's C, so the core turns P2P on: two
peers in one engine move 4 MiB through it. libdatachannel adds 2.03 MB to the
arm64 `libp2pml.so` (3.63 MB in all, without Mbed TLS's debug log). In step
2.4b, with that log, it added 5.84 MB to the sample app with R8, for its three
ABIs.

Not needed: `queueMicrotask`, because the core has its own function of that
name, and `RTCIceCandidate`, because the core sends the whole SDP through the
tracker and does not trickle candidates.

Without `localStorage` and `process`, nothing turns on the core's debug logs.
The bundle exports `debug`, so the library turns them on with
`debug.enable()`.

Two points needed a decision in the Android step:

- **The user agent sets the core's memory limit.** The core's segment storage
  holds up to 1024 MiB when `navigator.userAgent` names an iPhone, an iPad or
  an Android WebView, 2048 MiB on other Android, and 4096 MiB otherwise. The
  core's `segmentMemoryStorageLimit` setting overrides that rule, so the
  library can set the limit for a phone itself, whatever the user agent says.
  The user agent also decides whether the logger adds browser colour codes
  (`%c`) to its lines.

  Decided in step 2.2c: the user agent is the library's own,
  `P2PMediaLoaderNative/<version> (Android <release>)`, with no colour codes
  (see [engine.md](../engine.md), "Globals"). The library does not set the
  limit: the core's rule gives 1024 MiB for this user agent, and the app can
  set another value through the library's config. The limit is a cap, not
  what the core uses: on live, the segments kept behind and ahead of the
  playhead take tens of MB; on VOD with no peer, the core holds about what
  the player requests. On VOD with a peer, the core prefetches over HTTP up
  to 3000 s ahead and over P2P up to 6000 s ahead, until 90% to 95% of the
  limit is used, so its segments can take 0.9 to 1 GiB of native memory. The
  memory check below includes a VOD with a peer.

  Since the tests on a TV, the library sets the limit, from the memory of the
  device ([engine.md](../engine.md), "The memory for segments").

- **`bufferedAmount` counts differently.** libdatachannel counts only the
  bytes that SCTP has not accepted yet; a browser counts every byte from
  `send()` on. So the core's pacing of uploads starts later than in a browser.
  The binding gives the value as libdatachannel reports it. Chrome with the
  Node peer shared as well as two Chrome peers (see the results of step 1);
  two Node peers, with libdatachannel at both ends, were not compared over a
  matched window.

The Kotlin part is the same in this design and in a Kotlin core: the public
API, the request router, the local HTTP server, the player integrations, and
the policies for background, temperature and upload. Only the core host and
the API implementations above would change.

### Alternatives

- **A WebView that runs the core.** A WebView needs a visible view hierarchy
  on iOS to keep running, can be suspended in the background while audio
  plays, and has no API to keep its WebRTC connections alive. Each of these
  stops P2P while the player continues.
- **A core written in Kotlin with libdatachannel.** It removes the JS engine
  and its CPU cost, but it must match the web core in every rule above, and
  any difference splits the swarm without an error.

### Choices before the Android step

Two building blocks were chosen before the Android step: the binding between
Kotlin and QuickJS, for both platforms, and the WebRTC library. The facts come from each project's
repository, releases and sources on 2026-11-15, and from two spikes on a Mac.

**The QuickJS binding: our own, a thin C layer over Bellard's QuickJS, pinned
to its 2026-06-04 release, with JNI on Android and Kotlin/Native cinterop on
iOS.** The core is a long-lived library driven by native events: network
callbacks, data channel messages and timers arrive on other threads and must
call into JS on the engine's one thread, often with segment bytes.

| Candidate                                                                                                                           | Facts for the decision                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| ----------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| [quickjs-kt](https://github.com/dokar3/quickjs-kt)                                                                                  | Active (v1.0.18, 2026-11-07), Apache-2.0, with Bellard's QuickJS. Kotlin cannot keep a JS function from it (a function property converts to the string `"[Function]"`, a function value to an empty object), and its async host functions work only inside one pending `evaluate()`, so every event would need a polling pump. Bytes are always copied, a JS view's `byteOffset` and `byteLength` are ignored, and a `ByteArray` passed to JS is not released (from its JNI sources). Its experimental `withNativeContext` gives the app's own C code the raw engine, but then the host would be our own C code anyway. |
| [Zipline](https://github.com/cashapp/zipline)                                                                                       | No host functions for plain JS (only its JSON-bridged Kotlin interfaces), no ES modules, no run of Promise jobs, and QuickJS from 2021.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| Others ([quickjs-wrapper](https://github.com/HarlonWang/quickjs-wrapper), [quickjs-kmp](https://github.com/HarlonWang/quickjs-kmp)) | quickjs-wrapper is Android and JVM only, with an engine from 2024; quickjs-kmp is from 2026-09 (release 0.1.4). Both copy bytes.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                        |
| **Our own over a QuickJS C API**                                                                                                    | The C API has what the host needs: ES modules (`JS_EVAL_TYPE_MODULE`), Promise capabilities and a job loop the host runs (`JS_ExecutePendingJob`), JS functions kept as values, and typed arrays that wrap native memory with no copy (`JS_NewArrayBuffer`, `JS_NewUint8Array`, `JS_GetTypedArrayBuffer`). With no copy only on a native path, such as libdatachannel to QuickJS in C: bytes from Kotlin cross JNI with a copy, unless they come in a direct `ByteBuffer`. The cost: the binding owns reference counts and threading, where a mistake crashes the app; it needs tests under AddressSanitizer.           |

Two QuickJS projects have that API:

| Engine                                                            | Facts for the decision                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| ----------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **[Bellard's QuickJS](https://bellard.org/quickjs/)**, 2026-06-04 | About 25% faster than quickjs-ng at the text and regular expression work the core does (measured below). Tagged releases are rarer (2025-04-26, 2025-09-13, 2026-06-04), but the repository is active (at least 50 commits since 2026-08). MIT. About 0.75 MB on Android arm64 (a local stripped build of the 2026-06-04 release). It has no `btoa`, `atob` or `navigator`, which the library gives as for any engine; the core does not need `queueMicrotask`. |
| [quickjs-ng](https://github.com/quickjs-ng/quickjs) 0.18          | A release about every two months, test262 on each change, several maintainers. MIT. About 0.8 MB on Android arm64. More browser globals built in. Its no-copy constructors differ: `JS_NewArrayBuffer` and `JS_NewUint8Array` take a maximum length and a realloc callback (size 0 frees), where Bellard's take a free callback; it adds `JS_GetUint8Array`.                                                                                                    |

The rest of the API the binding uses is the same in both (module evaluation,
the job loop, Promise capabilities, `JS_NewCFunctionData`,
`JS_GetTypedArrayBuffer`). The binding builds its no-copy arrays in one
adapter function, so quickjs-ng stays a fallback at little cost. Both embed
the same libregexp, libunicode and dtoa. libregexp follows ES2023, which
covers the core: its regular expressions use only the `g` and `i` flags.

A JVM build of the JNI library runs the host's unit tests on a Mac.

**The WebRTC library: libdatachannel, built from source with the NDK,
data channels only, with Mbed TLS.**

| Candidate                                                                 | arm64 `.so`                                                                                | Notes                                                                                                                                                                                                                                                                                                                                |
| ------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| **libdatachannel, own build** (`NO_MEDIA`, `NO_WEBSOCKET`, `USE_MBEDTLS`) | 3.8 MB stripped, as stored in the app (1.4 MB as a download), from a default Release build | Built with NDK 28 in about 20 s on a Mac, as the build script timed it; aligned to 16 KB pages, as Google Play requires for apps that target API 35; needs only Android system libraries. Its C API (`rtc.h`) is the same for a later cinterop binding on iOS. Android is a named target, but its CI does not test Android. MPL-2.0. |
| libdatachannel-java-android (`tel.schich`)                                | 8.7 MB stripped                                                                            | Includes media and OpenSSL, libdatachannel 0.24.1, and is aligned to 4 KB pages, which Google Play will not accept for updates from February 2027.                                                                                                                                                                                   |
| libwebrtc, `io.github.webrtc-sdk:android-prefixed-stripped`               | 7.7 MB                                                                                     | Chrome's own SCTP stack, but twice the size, and no `bufferedAmountLowThreshold` (only a change callback).                                                                                                                                                                                                                           |

Mbed TLS must be built with `MBEDTLS_SSL_DTLS_SRTP` for libdatachannel to
compile, even without media. What the binding must add to match a browser: a
`closing` state (libdatachannel has none) and the calls from library threads
posted to the engine thread. `bufferedAmount` leaves out up to the SCTP send
buffer (1 MiB by default, settable with `rtcSetSctpSettings`).

**Licences.** The obligations pass to every app that ships the library:
libdatachannel and libjuice are MPL-2.0, a copyleft for each file, so an app
must say where the source of those files is, our changes included; usrsctp is
BSD-3-Clause and Mbed TLS Apache-2.0 (or GPL-2.0-or-later; the library takes
Apache-2.0), and both need their notices; QuickJS is MIT; this repository
is Apache-2.0.

**Risks.** libdatachannel has one main maintainer, and its usrsctp comes from
that maintainer's fork. The build pins Mbed TLS 3.6, a long-term support line;
the move to Mbed TLS 4 must be checked, though libdatachannel already has code
for both. Shipping Mbed TLS for DTLS means an app answers the stores'
encryption export questions: the App Store asks about encryption not provided
by iOS, and US export rules (EAR 740.17) cover standard cryptography in mass
market software.

### The speed of QuickJS, measured

On the Mac, against V8 with its compilers and its regular expression compiler
off (`--no-opt --no-maglev --no-sparkplug --regexp-interpret-all`), and
against JavaScriptCore without its JIT (`jsc --useJIT=false`), in several runs
each. Bellard's QuickJS is its 2026-06-04 release tarball:

| Benchmark                        | Bellard's QuickJS | quickjs-ng 0.18 | V8, interpreted | JavaScriptCore, no JIT |
| -------------------------------- | ----------------- | --------------- | --------------- | ---------------------- |
| Arithmetic loop                  | 543–585 ms        | 598–621 ms      | 365–369 ms      | 967–1107 ms            |
| Playlist-like text parsing       | 182–206 ms        | 250–262 ms      | 117–121 ms      | 110–125 ms             |
| HLS attribute regular expression | 371–373 ms        | 475–487 ms      | 434–453 ms      | 288–297 ms             |
| Cut and join segment bytes       | 8–9 ms            | 9–11 ms         | 11–26 ms        | 11–17 ms               |

So Bellard's QuickJS is about 1.5 to 1.7 times slower than V8's interpreter
for the core's logic and a little faster for regular expressions; quickjs-ng
is 1.6 to 2.2 times slower and about the same. Byte copies are short native
calls in all of them, and their runs are too short for a stable factor. V8
with only its compilers off still compiles regular expressions, about 5 times
faster than this, so a CPU run without `--regexp-interpret-all` understates
the cost in an engine without a JIT. The core's bundle (alpha.7) loaded in
both QuickJS engines in 10 to 40 ms, processed the BBB playlists in 1 ms, and
gave the same infohashes as in Node and in browsers. In the library's engine
(step 2.2c), the first import of the bundle takes 16 to 33 ms in an `-O2`
build on the Mac, and 35 to 120 ms on the OnePlus 7 in the device test's
debug build, which has no optimization (three runs). The bundle adds 0.37 MB
to `libp2pml.so` (1.56 MB in all, arm64, stripped) and 1.8 s to a new CMake
configure.

## Measurements that decide

The design is adopted when all of these pass. The CPU and memory limits are
the starting values; they are set again if a measurement shows they are wrong.

| Check        | Pass                                                                                                           |
| ------------ | -------------------------------------------------------------------------------------------------------------- |
| Interop      | A mobile peer and browser peers exchange segments in one swarm, in both directions                             |
| P2P ratio    | Near the ratio of two browser peers on the same stream                                                         |
| CPU, no peer | The library adds less than about 10% of one core at 1080p on a mid-range phone, compared with the player alone |
| CPU, peers   | Sharing costs no more than a browser's sharing for the same P2P traffic on the same phone                      |
| Memory       | Stable over a 15-minute run, on live and on VOD with a peer                                                    |
| Background   | Audio continues with the screen locked, and P2P follows the background policy                                  |
| Thermal      | No change of the thermal state that the library causes in 15 minutes                                           |

Step 2.8 set the CPU, memory and thermal checks again (2026-12-15), from its
measurements: the first CPU limit, about 10% with or without peers, was a
first estimate, and a browser pays for sharing too; the runs last 15 minutes,
in place of 1 hour and 30 minutes. The cost of sharing is the CPU with a peer
minus the CPU with no peer, in each app.

The checks run in this order, because each one costs more than the one before
it:

1. **The core in Node, with libdatachannel through `node-datachannel`.** Node
   has the other browser APIs, so this tests interop alone. A run with V8's
   compilers and regular expression compiler off gives a first estimate of the
   cost in an engine without a JIT, as QuickJS is. Done; the results are below.
2. **Android:** QuickJS, the native APIs above, and Media3. All checks.
3. **iOS:** QuickJS, the native APIs above, and AVPlayer. All checks.

In the project's steps, Node is step 1 and Android is step 2, whose parts are
numbered 2.0 to 2.9. The local HTTP server on Android is a step of its own
between Android and iOS, because AVPlayer needs it.

If interop fails in Node, both designs have a problem, and it is solved before
anything else. If the CPU or thermal checks fail on Android or iOS, the Kotlin
core is the alternative to measure.

### Results of step 1

The tool is `tools/node-peer` (see its README): a headless HLS player that
plays a live stream through the core the way HLS.js with the P2P Media Loader
adapter does. The runs used the web core at commit `7b9c418a`, the BBB live
stream at 1080p, and test swarms that no other peer joined. All peers ran on
one Mac.

- **Interop: passed.** Chrome (the web demo with HLS.js) and the Node peer
  exchanged segments in both directions. The bytes each side counted match
  exactly: what one peer downloaded from the other is what the other
  uploaded. The peers connected about 1 s after the Node peer started.
- **P2P ratio: passed.** Over 10 minutes, two Chrome peers took 1.00 copies
  of each segment from the origin. Chrome with the Node peer took 1.001
  copies over a window of 534 s, which started a minute after the Node peer
  joined, as the baseline's window started after both peers played. No peer
  had a stall. Two Node peers took about 1.06 copies over their whole runs,
  the join included; that is not a matched window, so it is not compared
  with the numbers above.
- **CPU: an early estimate, not a result.** Two Node peers played 10 minutes
  in one swarm, three times. In the first pair both peers used V8's JIT; in
  the second, one peer ran with V8's compilers off; in the third, one peer
  ran with its regular expression compiler off as well
  (`--regexp-interpret-all`), as in an engine without a JIT. The main threads
  were busy 1.1% to 1.7% of the time in all six runs: 1.2%, 1.3%, 1.1% and
  1.3% with the JIT, 1.6% with the compilers off, and 1.7% with regular
  expressions interpreted too. So the core's JS work is small, and
  interpreting it adds little. The processes, with all their threads, used
  3.0% to 3.4% of one core. These are upper bounds for the core: in Node they
  include HTTP, TLS and the test player. As a rough guess, not a
  measurement: if a mid-range phone core is 2 to 3 times slower than the
  Mac's, and Bellard's QuickJS 1.5 to 1.7 times slower than V8's
  interpreter (see "The speed of QuickJS, measured"), 1.7% becomes about 5%
  to 9% of one core for the JS work alone; with quickjs-ng, up to 11%. The
  10% pass limit is for the whole library, native threads included, so this
  is not a pass. The check is made on a phone in step 2.

What step 1 does not show, and the Android and iOS steps must: peers on different
networks and behind NATs, more than two peers, the handling of a closed
connection by the real binding (node-datachannel has its own JS layer), long
runs, the cost of moving segment bytes between native code and the engine,
and a phone's CPU, memory, temperature and background behaviour.

Nothing in step 1 argues for the Kotlin core. The Android and iOS steps
decide on the remaining checks.

### Results of step 2 so far

**Interop of the phone with the Node peer (step 2.4c): passed.** The phone
was the OnePlus 7, with the library's core on QuickJS, the WebRTC binding of
libdatachannel, and Ktor's `fetch` and `WebSocket`. The Node peer ran on the
Mac. Both played the BBB live stream at 1080p in one test swarm, through the
core's default trackers. The phone and the Mac were on one Wi-Fi network.
The phone ran `NodePeerDeviceTest` for 4 minutes: a JS driver that follows
the Node peer's player (see `tools/node-peer/README.md`, "A phone in the
swarm"). The Node peer joined a few seconds later, for 3 minutes. Both
announced the same infohash, and they exchanged segments in both directions.
The phone downloaded 51.27 MiB from the Node peer and uploaded 20.58 MiB to
it. The Node peer counted the same amounts the other way, to 0.01 MiB, the
precision of its summary. No segment failed, and the Node peer had no
stall.

**The mixed swarm (step 2.7): passed.** The phone was the OnePlus 7
(Android 12), with the sample app: Media3's player through `Media3P2PEngine`,
a debug build. The browser peers were the web demo with HLS.js in the
Chromium of the Claude desktop app, on the Mac. Both sides ran the web core
5.0.0-alpha.9. The phone and the Mac were on one Wi-Fi network. Each run used
the BBB live stream, pinned to 1080p on every peer, a new test swarm, and the
core's default trackers. Each window is 480 s and starts a minute or more
after the last peer joined, as in step 1. The sample logs its totals every
10 s (README.md, "The sample in a test swarm"); the demo shows its own.

| Run (480 s)        | Peer      | HTTP (MiB) | P2P down (MiB) | Up (MiB) | Copies from the origin |
| ------------------ | --------- | ---------- | -------------- | -------- | ---------------------- |
| 2 browsers         | browser 1 | 92.41      | 80.67          | 92.42    | 1.000                  |
|                    | browser 2 | 80.67      | 92.42          | 80.67    |                        |
| Browser + phone    | phone     | 90.65      | 88.49          | 90.65    | 1.002                  |
|                    | browser   | 88.49      | 89.98          | 88.49    |                        |
| 2 browsers + phone | phone     | 59.37      | 119.38         | 118.75   | 1.000                  |
|                    | browser 1 | 64.13      | 114.39         | 96.48    |                        |
|                    | browser 2 | 55.03      | 123.51         | 141.84   |                        |

- **Interop: passed.** The phone downloaded from browser peers and uploaded
  to them in both runs. It held its first peer within 11 s of its start, and
  in the third run both peers within 11 s. Chromium gives its local
  addresses as mDNS names; this did not stop a connection on one network.
- **P2P ratio: passed.** The copies of each segment from the origin are
  (the sum of all peers' HTTP bytes) / (the mean of the peers' HTTP and P2P
  bytes). With the phone they are 1.002 and 1.000, against 1.000 for two
  browsers. In the third run, the three peers took about a third of the
  stream each over HTTP.
- No peer stalled in any run, and the phone logged no playback error.
- The bytes match across the peers: the sum of the P2P downloads equals the
  sum of the uploads, within 0.67 MiB, because the two sides sample 4 to 5 s
  apart.
- The sample counts only what its core loaded. No media went past the core
  in a window: the phone's HTTP and P2P bytes together equal each browser's,
  within 0.67 MiB.

**CPU, memory and temperature (step 2.8): measured on the OnePlus 7.** The
phone is from 2019. Its Snapdragon 855 was a top chip then, and it is about as
fast as the chips of many mid-range phones of today; a run on such a phone
would check that (`tools/phone-measure/README.md`). The sample was a
release build (R8, profileable, not debuggable), playing BBB at 1080p, with
the screen on and the phone on USB. Each run lasted 15 minutes, as the pass
table now asks. The phone rested between runs until its skin temperature was
back near 29 °C. CPU is the time of all the app's threads in percent of one
core, over a window that leaves out the first 2 minutes and any restart of
the sample.

| Run                                  | Window | CPU    | Of which WebRTC | PSS (MiB)   | Thermal status |
| ------------------------------------ | ------ | ------ | --------------- | ----------- | -------------- |
| 1. Live, Media3 alone                | 782 s  | 54.8 % | –               | 71–72, flat | 0              |
| 2. Live, the library, no peer        | 492 s  | 62.4 % | 0 %             | 118–140     | 0              |
| 3. Live, the library, 1 browser      | 481 s  | 68.5 % | 9.3 %           | 119–142     | 0              |
| 4. VOD, the library, 1 browser: load | 240 s  | 78.6 % | 12.0 %          | 149 → 338   | 0              |
| the same, playback                   | 390 s  | 58.0 % | 0.1 %           | 337–345     | 0              |
| the same, after the end              | 260 s  | 1.9 %  | 0.1 %           | 334–336     | 0              |

- **CPU: passes.** Against Media3 alone over its whole run (54.8 %), the
  library adds 7.6 % of one core with no peer, within the limit of about
  10 %; without the sample's own listeners it is about 3 % (step 2.8a,
  below). With one peer, live, it adds 13.7 %, so sharing costs it 6.1 %, less
  than Chrome's 9.8 % for the same traffic (below). The first limit, about
  10 % also with peers, did not allow this. Of the 13.7 %, WebRTC takes
  9.3 % (libdatachannel's `RTC worker` threads 7.8 %, `juice poll` 1.5 %),
  the JS engine 1.8 %. In that window the phone
  loaded 96 MB over HTTP, 94 MB from the peer, and uploaded 96 MB. WebRTC is
  the largest cost, as after step 2.4c, and the Kotlin core of
  "Alternatives" keeps it.
- **Where the cost with no peer goes.** HTTPS costs about the same in both
  runs: Media3's own loader thread used 3.9 % in run 1, and OkHttp's thread
  3.1 % in run 2. The rest of the 7.6 % is the path of the bytes after HTTPS:
  Ktor's coroutines that hand the response from OkHttp to the JS `fetch`
  (`DefaultDispatcher` threads, 3.4 %), the JS engine (2.1 %), and the core's
  events to Kotlin (`p2pml-events`, 1.2 %). Media3's loader thread, which now
  reads from the library's data source, used 0.4 %. Step 2.8a found that the
  events are all the sample's own, which listens to every chunk to log its
  totals, and measured the rest again (below).
- **Chrome as a reference.** Chrome 157 on the same phone played the web demo
  (HLS.js, BBB live at 1080p, the same core, 5.0.0-alpha.9) for 15 minutes in
  a new swarm with no peer, then with the browser peer, on 2.4 GHz Wi-Fi.
  With all its processes, Chrome used 71.2 % of one core with no peer and
  81.0 % with the peer: sharing cost it 9.8 %, for 0.37 MiB/s of P2P traffic
  (0.13 in, 0.23 out). Sharing cost the library 6.1 % (run 3 against run 2),
  for the same 0.37 MiB/s (0.18 in, 0.19 out), on 5 GHz. With the peer, the
  whole sample used 68.5 %, and Chrome 81.0 %. One run of each, on two
  Wi-Fi bands.
- **Memory: passes.** On live, the PSS stays between 118 and 142 MiB, against
  72 MiB for Media3 alone. On VOD with a peer, the core loaded the whole
  stream (245 MB, 630 s of video) in its first 4 minutes and kept it in
  native memory: the PSS rose to 338 MiB and then stayed within 334–345 MiB
  for 11 minutes, through and after the end of playback.
- **Thermal: passes.** The thermal status stayed 0 in every run, and the
  skin temperature changed by 2 °C or less in each.
- **A peer needs a short delay into the phone.** On a 2.4 GHz 802.11n link,
  pings from the Mac to the phone took 131 ms on average and up to 561 ms,
  and the phone's peer timed out and closed every 10 to 60 s, in the debug
  build too. On 5 GHz (802.11ac), the live peer held for the whole run. On
  VOD, the phone's own fast HTTP download filled the link: pings took up to
  699 ms, and the peer closed twice in the first minutes (KNOWN-ISSUES.md).

What this does not show yet: a current mid-range phone, peers behind NATs
or on other networks, long runs, and battery drain. The background check is
step 2.8b, below.

**Where the CPU goes with no peer (step 2.8a).** The same phone and release
sample, BBB live at 1080p, no peer, on 5 GHz Wi-Fi, in three runs of one
evening, so that they compare: Media3 alone (P3), the library with no
listener of the core's events (P2, `--ez totals false`), and the library with
the sample's listeners (P1). The CPU leaves out the first minute and the
profiled minute. simpleperf recorded 60 s of P2 and P3 with call graphs; R8's
mapping restored the names, but some classes that R8 merged keep wrong names,
so the profile below counts packages, not single methods. The sample's code
could not be compiled ahead of time on this phone (`cmd package compile -m
speed` failed), so it ran as installed, in ART's JIT and interpreter.

| Run                                          | Window | CPU    | The library adds |
| -------------------------------------------- | ------ | ------ | ---------------- |
| P3. Media3 alone                             | 141 s  | 54.5 % | –                |
| P2. The library, no listener                 | 341 s  | 57.4 % | 2.9 %            |
| P1. The library, with the sample's listeners | 240 s  | 58.9 % | 4.4 %            |

- **The library's own cost with no peer is about 3 % of one core.** Step 2.8's
  7.6 % counted the sample's listeners (about 1.5 % here): the core sends
  Kotlin only the events that a listener takes, and `Media3P2PEngine` listens
  to none. Step 2.8's runs were also on another network. Two windows of one
  run differ by 1 to 2 %, so only runs of one day and network compare.
- **The cost is per chunk.** Ktor's OkHttp engine reads the body one Okio
  segment at a time, and hands each read to the channel at once
  (`source.read`, then `flushWriteBuffer`). So a chunk is 7.3 KiB on
  average: about 313 chunks for a segment of 2.3 MB, 51 a second. Each chunk
  is a hand-off to `HttpBridge.deliverBody` on another thread, a JNI call, a
  task for the engine, a read in JS, and, with a listener, a core event.
- **By thread (P2).** `DefaultDispatcher` 1.7 %, running 165 times a second
  for 106 µs each; OkHttp's thread 1.4 %, 52 times a second; the engine
  0.9 %, 29 times a second, so several chunks in one run. Media3 alone has
  one loader thread: 2.3 %, 22 times a second for about 1 ms each, in large
  reads.
- **The profile.** Of `DefaultDispatcher`'s samples, with what they call:
  kotlinx.coroutines 50 %, the kernel 21 %, waking other threads
  (`LockSupport` park and unpark) 18 %, reads of OkHttp's buffer 21 %, Ktor
  11 %, the JNI call to the engine 6 %, and the library's own code 4 %; about
  22 % ran in ART's interpreter. OkHttp's thread spends 54 % in TLS, and
  Media3's loader 42 %: HTTPS costs about the same in both paths.
- **Copies cost little.** At 0.4 to 0.5 MB/s, one copy of the stream costs
  about 0.04 % of one core. The copy from OkHttp's buffers into Ktor's channel
  cannot be removed, and it is in Ktor's engine, not in the library.

What could lower it, rated from these numbers (none is applied; together they
save at most about 2 % of one core, from a cost far below the limit, so no
design change is planned):

| Change                                                               | Saves at most                                                 | Cost                        |
| -------------------------------------------------------------------- | ------------------------------------------------------------- | --------------------------- |
| `deliverBody` collects up to 64 KiB before each `data`               | part of the engine's 0.9 % (fewer JNI calls, tasks, JS reads) | small, in the same design   |
| OkHttp directly in `fetch` on Android, with no `ByteReadChannel`     | most of `DefaultDispatcher`'s 1.7 %                           | a second HTTP path, for iOS |
| A baseline profile in the library, so that ART compiles its hot code | part of the interpreted 22 % of `DefaultDispatcher`           | small; kept up to date      |

**With a peer (step 2.8a, a second evening).** Three runs of 10 minutes on
the same phone, one after another, on a home Wi-Fi network at 2.4 GHz
(−74 dBm), with the Mac on the same network: Media3 alone (Q1), the library
with no peer (Q2), and the library with one browser peer, the web demo in
Chromium on the Mac (Q3). Q2 and Q3 had no listener of the core's events.
Both peers played BBB live pinned to 1080p, in a new swarm; each window is
480 s, from minute 2.

The totals of the whole process cannot show the library's cost here: Media3's
decoding and playback threads, which do the same work in all three runs, used
50.6 %, 45.5 % and 44.0 % of one core, a spread larger than the library's
cost. So the cost below is the sum of the library's own threads, plus Media3's
loader thread, minus that loader in Q1, where it does the HTTPS work that the
library takes over.

| % of one core                                         | Q1   | Q2   | Q3   |
| ----------------------------------------------------- | ---- | ---- | ---- |
| The library's HTTP path (`DefaultDispatcher`, OkHttp) | –    | 6.4  | 2.9  |
| The JS engine                                         | –    | 1.3  | 1.4  |
| WebRTC (`RTC worker`, `juice poll`, SCTP)             | –    | 0.4  | 9.8  |
| Media3's loader (HTTPS)                               | 3.3  | 0.4  | 0.3  |
| **The library's own cost**                            | –    | 5.2  | 11.1 |
| The whole process, for reference                      | 60.7 | 60.5 | 64.6 |

- **With one peer, the library costs about 11 % of one core,** for a full
  share: in the window the phone got 92.2 MiB from the browser, gave it
  83.8 MiB, and loaded about 84 MiB over HTTP, about 0.37 MiB/s of P2P
  traffic. WebRTC takes 9.8 % of it.
- **Sharing costs about 6 %** (14.4 % of the library's threads and loader in
  Q3, against 8.5 % in Q2), as in step 2.8 (6.1 %), and less than Chrome's
  9.8 % for the same traffic: the limit for peers passes. With a peer, the
  HTTP path costs less, because half the data comes from the peer.
- **With no peer, the library costs about 5 % here,** against about 3 % on
  5 GHz the evening before: its HTTP path cost twice as much (6.4 % against
  3.1 %). The Wi-Fi link changes the cost of the HTTP path, most likely
  through the size of the pieces in which the bytes arrive.
- Memory (PSS): 76–77 MiB for Media3 alone, 115–138 MiB with no peer,
  128–147 MiB with the peer. The thermal status stayed 0, and the skin warmed
  by 0.6 °C or less in each run. No peer stalled, and the phone had no
  playback error.
- One run of each, on one network.

**Background (step 2.8b): passed.** The policy is in
[scope.md](../scope.md), "In the background": while the player plays, P2P
works as in the foreground; while it is paused, the library does nothing of
its own. The sample app now plays in a `MediaSessionService`, with Media3's
`WAKE_MODE_NETWORK`, as [api.md](../api.md) asks of an app. The same OnePlus 7
(Android 12) played BBB live at 1080p with the release sample, in a new swarm
with one browser peer, the web demo in Chromium on the Mac. The sample's
10-second log showed whether the player played, its stalls, its peers and its
P2P bytes; a gap in the log would show a frozen app.

| Case                                                     | Network, power       | Result                                                                                                                       |
| -------------------------------------------------------- | -------------------- | ---------------------------------------------------------------------------------------------------------------------------- |
| 1a. Playing, the screen locked by hand                   | 5 GHz, on battery    | 10 minutes (19.5 in all) with no gap and no stall; the peer held; 93 MB down and 143 MB up over P2P                          |
| 1b. Playing in the background, locked by the timeout     | 5 GHz, on battery    | 7.5 minutes with no gap and no stall, then the phone's clock app took the audio for 4 minutes; the player played on after it |
| 2a. Paused, locked by hand, then played after 14 minutes | 2.4 GHz, charging    | See below                                                                                                                    |
| 2b. Paused, locked by the timeout, the same              | 2.4 GHz, charging    | The same as 2a, minute for minute                                                                                            |
| 3a. Playing, in forced deep Doze for 5 minutes           | 2.4 GHz, Doze forced | No gap, no stall; the peer held; P2P in both directions                                                                      |
| 3b. Paused, in forced deep Doze for 5 minutes            | 2.4 GHz, Doze forced | No gap: the core kept its traffic, since the foreground service is exempt from Doze's network limits                         |

- **A paused app stays a full peer.** For the 10 minutes after the pause,
  the core kept its swarm and its traffic, as the web core's design says:
  120 MB over HTTP, 106 MB from the peer and 120 MB up to it (2a). A paused
  peer keeps its share of the swarm's HTTP loads, and prefetch goes on while
  paused. In a first paused run, the same as 2a but on battery, that cost 9 %
  of the battery in 10 minutes. The policy keeps this (decided 2026-12-16),
  so a paused app costs what a paused browser tab costs.
- **Android ends a long pause.** After 10 minutes of pause, the system UI's
  media timeout stopped the session; the engine left the swarm, as at any
  stop; with no traffic, the vendor's freezer (OplusHans) froze the app, and
  a minute later Android stopped the idle service. While the core had
  traffic, the freezer kept away from the app ("cannot transition ...
  importance=traffic"). A play after that is a new start: the player started
  4 s after the screen came on, and the core had its peer within 10 s.
- **Doze does not stop a playing app.** The foreground service keeps its
  network in Doze, and Media3's wake lock keeps the CPU on.
- **CPU with the screen off:** 58 % of one core (locked, in front) and 48 %
  (in the background), with WebRTC at 6 %, the JS engine at 1.7 % and the
  library's Kotlin at 1.2–1.7 %. Media3 still decodes the video with the
  screen off.
- **Battery:** 95 % to 36 % in 61 minutes of 1080p with a full share, on
  this phone's battery from 2019, with no baseline run.
- One run of each case, one phone. Android versions and vendors differ in
  their media timeouts and freezers; a newer phone is not checked.

**DASH (step 2.9): passed, with two defects of the web core.** The engine
loads the web core's combined bundle (HLS and DASH), with xmldom from the
core's lockfile for `DOMParser`, and `Media3P2PEngine` makes a DASH source
for a DASH item ([api.md](../api.md), "Media3"). The same OnePlus 7
(Android 12) ran the checks from 2026-12-18 to 2026-12-20, with the release
sample, each run in a new test swarm.

- **Device tests:** the full `:media3:connectedAndroidTest`, 56 tests. Two
  failures were defects of new tests, not of the library; both were fixed
  and passed again. Each new rule was broken once in the source, and its
  test failed.
- **Playback, with no peer:**

| Stream (livesim2 streams: a 60 s window, 2 s segments) | Time  | Height | Segments through the core        | Behind live | Stalls, errors |
| ------------------------------------------------------ | ----- | ------ | -------------------------------- | ----------- | -------------- |
| bbb_30fps (SegmentTemplate VOD)                        | 60 s  | 1080   | 50                               | -           | 0, none        |
| angel-one (SegmentBase VOD)                            | 60 s  | 576    | 15, the whole 60 s clip, in 17 s | -           | 0, none        |
| livesim2 testpic_2s (live, `$Number$`)                 | 90 s  | 360    | 140                              | 59.3 s      | 0, none        |
| livesim2 segtimeline_1 (live, SegmentTimeline)         | 180 s | 360    | 230                              | 61.2 s      | 0, none        |
| livesim2 periods_60 (live, a new period each minute)   | 180 s | 360    | 184                              | 7.7 s       | 0, none        |

- **Live placement:** the time behind live is read from the clock in the
  test picture. On one period, it is the core's target, one segment inside
  the window (58 s), plus the snap to the start of a segment; a
  SegmentTimeline window ends at the last segment that the MPD lists, which
  can be one MPD refresh (2 s) behind. The web demo's dash.js was 61 s
  behind on testpic_2s.
- **The defect: a multi-period live stream plays too near the live edge.**
  The core measures the window of a Representation that spans periods from
  the latest period's start, so its target falls to about 4 s at each new
  period and grows to 58 s until the next one; the engine places the player
  by it. The engine passes the target on correctly. The fix is in the web
  core
  ([Novage/p2p-media-loader#592](https://github.com/Novage/p2p-media-loader/pull/592)),
  and KNOWN-ISSUES.md has the entry until a core release with it is
  embedded.
- **The mixed swarm with one rendition:** the sample and the web demo's
  dash.js in Chromium on the Mac played livesim2 testpic_2s (one video and
  one audio rendition). After about 2.5 minutes, the phone had 2.44 MB over
  HTTP, 2.12 MB from the browser and 1.51 MB up to it, with no stall and no
  playback error. The browser counted the same bytes the other way.
- **The mixed swarm with many renditions:** the same two peers played
  bbb_30fps from its start, pinned to 720p on both (the sample's `highest`
  and `maxHeight` extras, the demo's quality menu). In a window of 480 s,
  the phone had 2 peers all the time and no stall; it loaded 42.8 MB over
  HTTP, 72.3 MB from the browser and 157.4 MB up to it, and the browser
  counted the same bytes the other way. Over the whole run the copies of
  each segment from the origin were 1.04 (306.5 MB over HTTP, about 295 MB
  for each peer), against 1.000 for HLS live in step 2.7. The copies of the
  window alone are not a measure here: the phone's core read about 160 MB
  ahead in its first minute, so the two peers needed different parts in
  the window. The browser had no stall, but its page played at about 60 %
  of real time, as a page out of view does, so the browser's playback is
  not a result.
- **Three peers, CPU and memory:** the sample and two dash.js pages (one in
  an iframe of the other, so that both stay in view) played bbb_30fps from
  its start, pinned to 720p, for 573 s. No peer stalled, and both pages
  played in real time. The phone loaded 208 MB over HTTP and 107 MB from
  the pages, and uploaded 187 MB. From 60 s to 300 s, the whole app used
  66.4 % of one core (Media3 36.4 %, WebRTC 10.7 %, the engine 6.2 %, the
  library's Kotlin 5.8 %), against 52.3 % for Media3 alone (`p2p=false`) in
  the same window: the library adds 14.1 % with two peers, as it adds
  13.7 % for HLS live with one peer. The window holds the phone's fast load
  ahead and its uploads to both pages. The core keeps the loaded VOD for
  sharing, so the memory (PSS) rose from 197 to 426 MiB, against a flat
  90 MiB for Media3 alone, as for HLS VOD above. The thermal status stayed 0.
- **Copies at a VOD start:** in that run, the origin served 434 MB, 1.39
  copies of the stream. The same run with the HLS VOD of BBB, the sample
  and two HLS.js pages at 720p, gave 1.47 copies in 5 minutes. When all
  peers start a VOD at the same time, each loads some of the first segments
  from the origin, and the phone reads the whole VOD ahead within one to
  six minutes. So this is the same for HLS and DASH, and not a defect of
  the DASH path. The 1.000 of step 2.7 was live, measured from a minute
  after the last peer joined.
- **The cost of a live MPD (the second defect):** the core processes the
  whole MPD again on the engine thread at each refresh (every 2 s here) and
  makes a URL for each segment of the window; QuickJS has no JIT. With no
  peer and the sample's listeners off, over 240 s:

| Live MPD (livesim2, 2 s segments)         | MPD size | Segments of a stream | Engine thread | PSS (MiB) |
| ----------------------------------------- | -------- | -------------------- | ------------- | --------- |
| testpic_2s (a 60 s window)                | 2 KB     | 30                   | 3.0 %         | 82        |
| tsbd_3600 (`$Number$`, a 1 h window)      | 2 KB     | 1800                 | 13.2 %        | 91        |
| segtimeline_1/tsbd_3600 (SegmentTimeline) | 30 KB    | 1801                 | 9.7 %         | 94        |
| periods_60/tsbd_3600 (61 periods, 1 h)    | 82 KB    | 1800                 | 93-94 %       | up to 177 |

xmldom is not the cost: in Node, it parses each MPD in 3 ms or less,
while the core's processing of the 61 periods takes 181 ms. Playback did
not stall even at 94 %, because Media3 loads on its own threads, but the
core then has no time left for its other work. The web core's
[Novage/p2p-media-loader#593](https://github.com/Novage/p2p-media-loader/pull/593)
stops listing a period that has ended past its end: with local bundles
of the core from the same base, the 61 periods cost 92.4 % before it and
21.8 % after it, with no stall. A later patch that copies fewer
attributes gave no change that two 5-minute runs can show (21.8 % with
and without it). The rest, about 10 % for a 1 h window, needs the core to
process only what changed since the last MPD; KNOWN-ISSUES.md has the
entry.

- **Runs that do not count:** a first run at 2160p (about 15 Mbit/s) on a
  weak Wi-Fi link (-77 dBm, 65 Mbit/s) lost the phone's peer and stalled,
  as in "A slow Wi-Fi link into the phone closes its peers" in
  KNOWN-ISSUES.md, with the browser's page out of view; a second run at
  720p stopped when the Mac's internet connection failed.
- One run of each check, one phone. Three fixes have no test: the skip of
  a local (`file://`) index, the order of the hand-over (MPDs before
  indexes), and the check that keeps an index only while its MPD names it.
  Not checked: DRM, low-latency DASH and multi-period VOD.

**CPU and memory, an early measurement (after step 2.4c).** The same phone
and test, at 1080p, with no player, in runs of 5 to 10 minutes. The CPU is
the time of all the process's threads, read from `/proc`, in percent of one
core, from the start position to the summary. simpleperf profiled 60 s of
two runs.

| Run (5 minutes)                                      | Traffic                                 | CPU    |
| ---------------------------------------------------- | --------------------------------------- | ------ |
| Plain OkHttp loads the same segments, with no engine | HTTP 134 MB                             | 7.6 %  |
| The library, no peer                                 | HTTP 138 MB                             | 11.6 % |
| The library, with the Node peer                      | HTTP 92 MB, P2P 39 MB down and 64 MB up | 14.3 % |
| The same, without Mbed TLS's debug log               | HTTP 86 MB, P2P 49 MB down and 58 MB up | 12.1 % |

- With no peer, the library adds about 4% of one core to the same downloads:
  the engine thread 1.4%, the WebRTC timer 0.5% with no peer connection,
  and about 2% in the layer of Ktor, coroutines and JNI around OkHttp.
- The engine thread used 1.4% in every run, 80% of it in QuickJS: the JS
  work is small.
- WebRTC used 6% to 7.5% with the peer. Half of libdatachannel's worker
  time is in system calls: one `sendto` for each UDP packet, and waits
  between its threads. DTLS uses ChaCha20-Poly1305, which takes about 7% of
  those threads. Mbed TLS's debug functions took about 1% of them, although
  no debug callback is set, so the library now builds Mbed TLS without
  `MBEDTLS_DEBUG_C`. The two runs with the peer differ by more than that
  change: one run of each is not enough to compare them.
- The test APK is debuggable, so ART interpreted most of the Kotlin code:
  in the profile, 61% of the time of the coroutine threads is in ART's
  interpreter. The Kotlin part, and the OkHttp baseline, are lower in a
  release app; step 2.8 measures them there.
- Memory (PSS) peaked near 100 MiB with the library, against 53 MiB for
  plain OkHttp: mostly the segments the core keeps, in native memory.
- The phone is from 2019, about as fast as many mid-range phones of today,
  and a share of one core does not say which cores ran the threads.

An estimate, not a measurement, for the Kotlin core of "Alternatives", with
the same libdatachannel and OkHttp: it removes the engine thread's 1.4%,
and adds the cost of the same core logic in compiled Kotlin, a few tenths of
a percent. The WebRTC and HTTP costs stay; the layer around OkHttp is a
choice in both designs. So a Kotlin core would use about 1% of one core less
on this phone: about 10.5% in place of 11.6% with no peer, and about 13% in
place of 14.3% with the peer. On a phone 2 to 3 times slower, the difference
is about 2% to 3.5%. The largest cost is WebRTC's, which both designs share.
