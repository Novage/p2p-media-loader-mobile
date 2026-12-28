# To do

Work that is not started, and what must be decided first. Finished work removes
its entry. A defect, or a gap between the code and a spec, goes in
[KNOWN-ISSUES.md](KNOWN-ISSUES.md).

## Before v1

### Media3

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
server and a live stream that has separate audio. On an iPhone with iOS 27 these are
tested: the redirects, a segment that the core loses in the middle, a VOD stream with
separate audio, the lower quality with an origin of 1.5 Mbit/s, and AirPlay video.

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
- **AirPlay video.** With the local URL, the Mac or the iPhone loads the segments and
  passes them to the TV, and P2P works in both directions. With the public URL of the
  origin, the TV loads the stream itself, and the Mac loads almost nothing. The
  position starts near 0 again when AirPlay starts.

**Not tested on any platform: content steering.** What AVPlayer does when a
steering server names a new host.

**Not tested on iOS and macOS: a player other than AVPlayer.** It must send the secret in
the user part of the local URL ("Who can use the ports" in the design).

### Documentation for the people who use the library

The repository has specs, which explain the design to the people who change the
library. It has no documentation for an app developer.

**To decide:** what to write, and whether to publish it on the web. A proposal:

- **Guides,** short and by task: add the library to an app, play with Media3,
  play with another player through the local server, play in the background,
  the settings, an app for Google TV or Apple TV (specs/scope.md, "Platforms"), what to
  check when there is no P2P.
- **An API reference,** made from the KDoc comments in the code with Dokka.
  The public API has these comments already.
- **Published on GitHub Pages,** one folder for each minor version, as the
  [web library's documentation](https://novage.github.io/p2p-media-loader/docs/v5.1/)
  is. An app on an older version then still finds its own documentation.
- **iOS:** the reference for Swift needs its own choice, because Dokka shows
  the Kotlin API, not the one that Swift sees.

The guides are written when the public API is final. The reference can be set up
earlier.

### Rename the repository to `p2p-media-loader-native`

The library is for phones, tablets, TVs and Macs, so "mobile" does not cover it. "Native" is
the pair of the web library. The rename comes with the release of v1 and before the Swift
package is published, because the package's address has the name of the repository.

- Rename it on GitHub, which redirects the old links.
- Change the name and the links in this repository and in the web library's.
- Change the user agent, `P2PMediaLoaderMobile` (specs/engine.md).
- Tell the users of the current version in the release notes.

The names in the code stay: `com.novage.p2pml` and `P2PMediaLoader`.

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
