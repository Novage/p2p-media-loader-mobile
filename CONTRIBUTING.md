# Contributing

How to build the library, run its demos and change it. The rules for a change are in
[AGENTS.md](AGENTS.md), which is for people and for AI coding agents. The design is in the
[specs](specs/README.md). To use the library in an app, read [README.md](README.md).

## Build

You need:

- **The Android SDK,** with the NDK and CMake versions that
  `gradle/libs.versions.toml` names. Android Studio's SDK Manager installs them,
  under "SDK Tools", with "Show Package Details". Set the SDK's path in
  `ANDROID_HOME` or in `local.properties` (`sdk.dir=…`), or open the project in
  Android Studio, which writes `local.properties`.
- **JDK 17 or later.** `./gradlew` uses the one that `JAVA_HOME` or `PATH` names. To
  use Android Studio's own, on a Mac:
  `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`.
- **A C and C++20 compiler for the computer,** for the C tests. On a Mac, Xcode's
  Command Line Tools have it; on Linux, gcc and g++ 13 or later. The build also needs
  the program `patch`, which macOS and most Linux systems have.
- **Node 24 or later, with npm.** It installs the web core that the library embeds
  (`native/package.json`). Gradle runs `npm` from the `PATH` of its daemon, so an IDE
  that starts Gradle must see the same `PATH` as the shell. After a change to `PATH`,
  such as a new Node, run `./gradlew --stop`. Apps that use the library do not need
  Node.

**Android Studio's sync** runs CMake without Gradle's tasks. On a new clone, run
`./gradlew :native:npmCi :native:fetchNativeDeps` once before the first sync. The
second task downloads the sources of QuickJS, Ada and the WebRTC library: about 60 MB,
and about 125 MB once extracted into `native/.deps`, which `clean` keeps. CMake makes
that download: it takes a proxy only from the `https_proxy` variable, not from Gradle's
settings.

**For Apple platforms,** you need a Mac with Apple silicon and Xcode, with an iOS
simulator. The build then also makes the library for iOS, tvOS and macOS, and tests it
on macOS and in the iOS simulator. It leaves out tvOS when Xcode has no SDK for it. The
first such build downloads the Kotlin/Native compiler, about 1.6 GB on the disk, in
`~/.konan`. The build tests the layer in Swift too, with Swift 6.2 or later (Xcode 26 and
its Command Line Tools).

**Without Xcode,** the Command Line Tools are enough for macOS alone, with a stand-in
for `xcodebuild` that gives Kotlin a version number:
`export PATH="$PWD/tools/no-xcode:$PATH"`. JetBrains does not support this, so an update
of Kotlin can break it. On other computers, and without the stand-in, the build is for
Android only, and CI makes the rest on a Mac for a pull request.

| Gradle module     | What it is                                                                                         |
| ----------------- | -------------------------------------------------------------------------------------------------- |
| `core`            | The public `Core`, and the Kotlin side of the engine that runs the web core (Kotlin Multiplatform) |
| `media3`          | `Media3P2PEngine`: Media3 plays HLS and DASH through the core (specs/api.md, "Media3")             |
| `native`          | QuickJS, the JS engine in C, and the web core's bundle                                             |
| `proxy`           | The local server, for a player that plays a URL (specs/local-server.md)                            |
| `samples/android` | A demo app for phones and Google TV: Media3 with P2P, through `media3` or `proxy`                  |

Not Gradle modules:

- `swift`: the library's API in Swift, over the framework of `proxy`, with its tests
  (specs/api.md, "In Swift"). `Package.swift` makes it a package.
- `samples/macos` and `samples/ios`: demo apps in Swift ("The macOS demo" and "The iOS demo"
  below). `samples/apple` is the code that both have.
- `tools/node-peer`: runs the web core as a peer in Node. See its
  [README](tools/node-peer/README.md).
- `tools/consumer-app` and `tools/consumer-app-ios`: small apps that get the library as an app
  does, from Maven files and as a Swift package ("The Maven files" and "The library for Swift"
  below).
- `tools/release`: the scripts of a release ("A release" below).
- `tools/phone-measure`: measures the library's CPU, memory and thermal cost on a phone. See
  its [README](tools/phone-measure/README.md).

```bash
./gradlew spotlessApply
```

```bash
./gradlew build
```

```bash
./gradlew :samples:android:installDebug
```

`spotlessApply` formats the Kotlin and Gradle files with ktfmt and the C files
with clang-format, and fixes trailing whitespace and final newlines in the
other build files. `build`
compiles the modules, runs the library's tests and the C tests, and fails on a
warning from the compilers, Android lint, detekt (with type resolution),
clang-tidy or the format checks. The last command installs the sample on a
connected device or a running emulator.

When `checkKotlinAbi` fails, the public API of `core` or `proxy` changed. If you want the change, this
writes the files in `core/api` and `proxy/api` again, for the same commit:

```bash
./gradlew updateKotlinAbi
```

Run it on a Mac with Xcode. On other computers it writes only the files for Android (`api/android`),
and the check on a Mac then fails.

### The sample in a test swarm

The sample shows the video, where the bytes come from, the peers, the buffer, the
delay, the stalls, the memory of its native code and the last events. "Settings"
changes the stream, the swarm ID, the quality and P2P, and plays again. The same
app runs on a Google TV, where the remote does all of this.

It also takes optional intent extras, for a test that a script starts:

- `swarm`: a swarm ID for a test swarm that no stranger joins.
- `stream`: an HLS or DASH stream URL in place of BBB live.
- `highest`: keeps the player on the rendition with the highest bitrate that its
  decoders support.
- `maxHeight`, an integer (`--ei`): no rendition above this height.
- `p2p`: when it is `false`, Media3 plays alone, the baseline of a measurement.
- `proxy`: when it is `true`, a plain ExoPlayer plays through the local server
  ([specs/local-server.md](specs/local-server.md)).
- `memoryLimit`, an integer: the limit of the core's memory for segments, in MiB.
  Without it, the library's default (`specs/engine.md`, "The memory for segments").
- `totals`: when it is `false`, the sample does not listen to the core (below).
- `panel`: when it is `false`, the sample shows only the video, so that a
  measurement does not count the numbers on the screen.

A rendition is a swarm, so the other peers of a test must play the same one. A
blank extra is the same as no extra. The extras apply when the sample's playback
service starts: `-S` stops a sample that runs, so that a new start gets them. For
example, with a new ID:

```bash
adb shell am start -S -n com.novage.p2pml.sample/.MainActivity --es swarm <id> --ez highest true
```

`adb shell` gives the command to the device's shell, so quote a URL that has
`&` or `?` twice: `--es stream "'<url>'"`.

The sample plays in a playback service (a media session, with its
notification), so playback goes on with the screen locked or with another app
in front, and the activity only shows the player. A swipe of the sample out
of the recent apps stops it. On a TV, which shows no notification, the sample
pauses when another app comes in front, but stays a peer until Android ends
the service ([specs/scope.md](specs/scope.md), "In the background"). The log (tag `P2pmlSample`) has the events and, every
10 s, the totals since the start of the stream: the bytes that the core
loaded over HTTP and P2P, bytes uploaded, the HTTP chunks and segments that
the core loaded (`chunks`, `segments`), and the stalls. At the time of the
line, it also logs the connections that the core holds in all its swarms,
whether the player plays (`playing`), and the height of the last video frame.
A gap of more than 10 s between two lines is a time when Android froze the
app or let its CPU sleep. The core sends events only to listeners, and they
cost CPU: with `--ez totals false`, the sample does not listen, and the
core's counts stay 0. Use it to measure the library's own cost.

- A segment that Media3 loads past the core, such as before the core has the
  item, is not in the totals.
- A playback error is not a stall: it has a line of its own,
  `playback error`. A seek is a stall, so do not seek during a window. With
  `proxy`, the sample seeks once at the start, to the live place.
- Buffering while another app's audio holds the player, such as a call or an
  alarm, is not a stall: the viewer sees no stall then.
- The difference of two lines gives the totals of a time window. The totals
  start again when the service or the stream starts again, so a window must not
  include a new start.

### The macOS demo

`samples/macos` plays HLS in AVPlayer through the local server, in a window that
shows where the bytes come from, the peers, the buffer, the delay and the stalls.
It is for tests with web pages, phones and other Macs. It needs a Mac with Apple
silicon and the Command Line Tools. This builds it and starts it:

```bash
samples/macos/run.sh
```

Each start is one more window, and one more peer. These options set how
it starts:

- `-stream <url>`: an HLS stream in place of BBB live. macOS lets the app load only
  `https` from the internet, and also `http` from this Mac and the local network.
- `-swarm <id>`: a swarm ID. Without it, the URL names the swarm, as on a web page
  with no swarm ID.
- `-p2p NO`: AVPlayer plays the stream without the library.
- `-maxHeight 720`: no quality above this height.
- `-muted YES`: no sound.

A quality is a swarm of its own, so two peers share only the same one. AVPlayer
takes a quality that fits the size of its window: make the window larger, or limit
the quality of the other peers.

Each run writes a log in `samples/macos/build/logs`: each segment with its source,
the events, and every 10 s the numbers of the window.

macOS can ask if the app may find devices on the local network. Allow it: a peer on
the same network needs it.

### The iOS demo

`samples/ios` is the same demo for iPhones and iPads. It needs Xcode. This builds it and
starts it in the simulator that runs:

```bash
samples/ios/run.sh
```

It takes the options of the macOS demo, and writes the same log in
`samples/ios/build/logs`. `SIMULATOR=<name or ID>` in front of it names one of several
simulators that run.

For an iPhone, write your team in `samples/ios/Local.xcconfig`, which git ignores:

```
DEVELOPMENT_TEAM = <team ID>
```

Then open `samples/ios/P2PDemo.xcodeproj` in Xcode and run it. Do not choose the team under
"Signing & Capabilities": Xcode would write it in the project file, which git has. Xcode
builds the library with Gradle: it takes the JDK of Android Studio when `JAVA_HOME` is not
set, and `npm` from the `PATH` of your shell. It does not take `ANDROID_HOME`: set `sdk.dir`
in `local.properties`.

To test P2P between this Mac and an iPhone, start the peer on the Mac when the tunnel of
`devicectl` is gone: `ifconfig | grep 'inet6 fd'` then shows nothing, some 15 s after the app
started. Peers that connect earlier can use the tunnel, and P2P stops when it closes. With
`devicectl device process launch --console`, the tunnel stays open: P2P works, but does not
use the Wi-Fi.

### The library for Swift

An app gets a Swift package: the code in `swift/Sources` and one XCFramework for iOS, tvOS,
their simulators and macOS. This makes the framework, in `proxy/build/XCFrameworks/release`,
where `Package.swift` expects it:

```bash
./gradlew :proxy:assembleP2PMediaLoaderKotlinReleaseXCFramework
```

Then an app on this Mac can use the package: in Xcode, add the folder of this repository with
File > Add Package Dependencies > Add Local. For a change in `swift/`, you do not need it:
`./gradlew :proxy:swiftTest` compiles the code for macOS and tests it, and the demos compile it
too.

`tools/consumer-app-ios` is an iPhone app that plays the example of the README. It uses the package
as a release has it, with the framework as a zip file:

```bash
tools/release/swift-package.sh
```

```bash
tools/consumer-app-ios/build.sh
```

CI does the same for a pull request and for a release. It keeps the zip file with the run on GitHub: for
7 days, or for 30 days after a release.

### The Maven files

An Android app gets the library from Maven Central. This makes the same files in `build/maven`:

```bash
./gradlew publishAllPublicationsToBuildRepository -PandroidOnly
```

`-PandroidOnly` leaves out the Apple targets, which Maven Central does not get. On Linux it is not
necessary. `tools/consumer-app` is a build of its own that takes the library from there. It has the
lowest Kotlin that an app can use (specs/api.md), and shrinks the library with R8. With `ANDROID_HOME`
set:

```bash
./gradlew -p tools/consumer-app assembleRelease
```

CI builds it for each push. It fails when a change, such as a new version of a dependency, needs a
newer Kotlin in the app. The app plays the example of the README. Its second activity plays through
the local server:

```bash
adb shell am start -n com.novage.p2pml.consumer/.ProxyActivity
```

### The API reference

Two sites, from the comments in the code. The one for Android, in Kotlin, in
`build/dokka/html`:

```bash
./gradlew dokkaGenerateHtml
```

The one for iOS, tvOS and macOS, in Swift, in `proxy/build/swiftReference`. It needs Xcode:

```bash
./gradlew :proxy:swiftReference
```

To read it, start a web server there and open `/documentation/p2pmedialoader/`:

```bash
python3 -m http.server --bind 127.0.0.1 -d proxy/build/swiftReference 8000
```

Both fail when a public declaration has no comment, and when a comment has a wrong link. For
Swift, `:proxy:swiftTest` finds the missing comment.

## A release

`VERSION_NAME` in `gradle.properties` is the version of the last release. Only the commit of a
release changes it, together with the version in `README.md`, in the guides and in the first pages of
the two API references. `./gradlew checkDocumentVersions`, a part of `build`, compares them, and looks
for the section of the version in `CHANGELOG.md`.

1. Set the version, such as `1.2.0` or `1.2.0-beta.1`. A hyphen makes it a beta.

   ```bash
   tools/release/set-version.sh 1.2.0
   ```

2. Write the section `## 1.2.0` in `CHANGELOG.md`. It becomes the text of the release on GitHub, so its
   links need the whole address. For a version that is no beta, let the README say "Up to Next Major
   Version" in place of "Exact Version".
3. Run the tests on devices ([AGENTS.md](AGENTS.md)), and push the commit.
4. On GitHub, open Actions > Release > "Run workflow", select the branch, and start it. **This is the
   last decision:** the run publishes the library when all tests pass.

The run builds and tests everything first. It then publishes to Maven Central, makes the tag `v1.2.0`
and the release with the framework for Swift, and puts the API reference on GitHub Pages. The files on
Maven Central can take 30 minutes until an app can load them.

**A version is for ever.** Nobody can change or delete it on Maven Central, and Swift's package manager
remembers the commit of a tag. Correct a mistake with a new version.

**"Build only"** in the same dialog publishes nothing. Use it to look at the files, which stay with the
run for 30 days. For the API reference, unpack `reference-Linux.tar.gz` and `reference-macOS.tar.gz` in
one folder, start a web server there, and open `/p2p-media-loader-native/docs/v1.2/`.

**When a job fails,** read its log, and select "Re-run failed jobs". Do not select "Re-run all jobs": it
builds the files again, and they no longer agree with a tag that is there already. Each job continues where it
stopped: a library that is on Maven Central already is not uploaded again. This also helps when GitHub
had no free Mac. When the code needs a change, the version decides:

- Nothing is published yet: correct the code, push it, and start a new run.
- The library is on Maven Central: use a new version. A new run with the old one stops, because each
  version belongs to one commit (`refs/releases/<version>` names it).

Do not push a change of `.github/workflows` to the branch before the run is complete: GitHub can then
refuse the tag.

**Maven Central has limits** for each calendar month, and counts the releases, the files and their size.
Its [Usage Center](https://central.sonatype.org/publish/publish-portal-usage-center/) shows them. One release has about 130
files and 6 MB.

### A patch of an old version

The branch of the next version can be far ahead. For `1.1.3` after `1.2.0`, make a branch from the tag.
Git gets the tag only with `--tags`, because its commit is on no branch:

```bash
git fetch --tags
```

```bash
git switch --create 1.1.x v1.1.2
```

On this branch, `Package.swift` has the address of the old framework. To use the folder as a local
package, copy the `binaryTarget` of `main`.

Correct the defect there, do the same steps, and select this branch when you start the run. `1.2.0`
stays the latest version on GitHub and the first one in the API reference. Add the section of
`CHANGELOG.md` and the correction to `main` too.

### The settings of a release

GitHub Pages (Settings > Pages) has "GitHub Actions" as its source. The environment `github-pages`
(Settings > Environments) allows every branch, because a patch of an old version comes from its own.

The workflow reads four secrets of the repository (Settings > Secrets and variables > Actions):

| Secret                   | What it is                                                                 |
| ------------------------ | -------------------------------------------------------------------------- |
| `MAVEN_CENTRAL_USERNAME` | The name in a user token of <https://central.sonatype.com/usertoken>       |
| `MAVEN_CENTRAL_PASSWORD` | The password in this token                                                 |
| `SIGNING_KEY`            | The private GPG key, as `gpg --armor --export-secret-keys <key ID>` prints |
| `SIGNING_KEY_PASSWORD`   | The password of this key                                                   |

Maven Central checks the signature with the public key, which must be on a key server:
`gpg --keyserver keyserver.ubuntu.com --send-keys <key ID>`. The account of the token must own the
namespace `ua.com.novage`.
