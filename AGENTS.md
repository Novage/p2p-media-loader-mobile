# Working in this repository

Instructions for AI coding agents (Claude Code, Codex, Cursor, Copilot, and
others) and a summary for humans. `CLAUDE.md` and any other tool-specific file
point here; this file is the source of truth.

P2P Media Loader Native brings the P2P delivery of
[P2P Media Loader](https://github.com/Novage/p2p-media-loader) to native
players on Android, iOS, tvOS and macOS. Mobile peers and web peers share one swarm, so the
peer protocol and segment identity are those of the web project, not a copy of
them. Start at [`specs/README.md`](specs/README.md).

## Writing

Write specs, comments, commit messages and pull request descriptions in clear,
simple English, close to ASD-STE100 (Simplified Technical English): short
sentences, one instruction per sentence, the active voice, and one word for one
meaning. This does not apply to code or to quoted text.

## Specs are part of the code

`specs/` documents the system as designed: the shape the code is meant to have
and the reasons for it. It is design documentation, not a roadmap. It
describes the end state, never development phases or how the code got to
where it is. Compare a decision with an alternative when this explains _why_,
but write the alternative as a hypothetical, never as something this
repository did before.

**Read before changing.** Before a change that crosses a module boundary,
touches the peer protocol, changes how requests reach the core, or adds a
player integration, read the related spec in `specs/`.

**Update in the same change.** A change that alters designed behaviour updates
the spec that describes it, in the same commit or pull request. A spec that
describes behaviour the code no longer has is worse than no spec, because
people trust it.

**Write the spec first when the design is new.** If a change adds a concept
that `specs/` does not cover, add the spec with it.

**Never weaken a spec to match the code.** If the code and the spec disagree,
the code is wrong, or the design changed on purpose and the spec is rewritten
to state the new design.

**No phases, dates or status in specs.** Write what the system does, in the
present tense. Where the code does not yet match a spec, record the gap in
[`KNOWN-ISSUES.md`](KNOWN-ISSUES.md) or the issue tracker.

**`specs/proposals/` is the one exception.** A proposal describes a design the
system does not have, with the measurement that would justify building it. It
is not a spec: nothing in it may be cited as how the system behaves. When a
proposal is adopted, fold it into the spec it extends and delete it. When it
is rejected, delete it.

## The peer protocol belongs to the web project

Swarm IDs, segment identity and the messages between peers are defined in the
web repository: `specs/segment-identity.md`, its golden vectors, and
`PEER_PROTOCOL_VERSION`. This repository never derives identity in a different
way and never changes the wire format. A mobile peer that cannot meet a web
peer on the same stream is a defect, however well it plays.

The core version this repository uses is pinned. Updating it is a change of
its own, tested with web peers in the same swarm.

## Conventions

- **Do not commit or push unless asked.** Leave changes in the working tree
  for review.
- **Keep the git state.** Do not stash, reset or rebuild the index to get a
  baseline. For a baseline, use a worktree of the base commit in a scratch
  folder.
- **Temporary edits are always removed** before a change is reported done.
- **Verify before reporting done:**
  - `./gradlew spotlessApply`, then `./gradlew build`, with `JAVA_HOME` set
    as CONTRIBUTING.md says. The build fails on a warning from the Kotlin
    compiler, Android lint, detekt (with type resolution), the C compiler and
    clang-tidy, on a failed test (the JVM tests and the C tests with
    AddressSanitizer and UndefinedBehaviorSanitizer), and on a ktfmt,
    clang-format or whitespace finding; Gradle deprecations do not fail it
    yet (see KNOWN-ISSUES.md). Fix a finding; suppress one only where the
    code is deliberate, with the reason next to it.
  - CI (`.github/workflows/build.yml`) runs the same `./gradlew build` on
    Linux for each push and pull request to `main`, and then builds
    `tools/consumer-app`, an app that uses the library's Maven files. For a pull request, a release
    and a start by hand, it also runs the tests on macOS and in the iOS simulator on a Mac, and
    compiles the demos for both, the XCFramework and `tools/consumer-app-ios`. A push does not start
    this part: before a push, run these on a Mac here. It does not run the device test or the
    `tools/node-peer` checks.
  - On a Mac without Xcode, put `tools/no-xcode` in `PATH` (CONTRIBUTING.md,
    "Build"), so that the build also tests the library on macOS. Without it,
    the build is for Android only, and does not see common code that uses
    Android or Java. iOS is then compiled only by the CI of a pull request: say
    so in the report.
  - For a change to the public API of `:core` or `:proxy`: make it in the layer in
    Swift too (`swift/`; specs/api.md, "In Swift"), with its comment and its test, and
    run `./gradlew :proxy:swiftTest :proxy:swiftReference`,
    `samples/macos/run.sh --build-only` and `samples/ios/run.sh --build-only`.
  - For a change to the public API of any module: write its comment for an app developer, who
    does not know the web library or the specs. Run `./gradlew updateKotlinAbi` and read the
    change of the files in `core/api` and `proxy/api` (specs/api.md, "Changes of the API"): `check`
    fails without it. Run `./gradlew dokkaGenerateHtml`, which fails
    on a declaration with no comment and on a wrong link. Update `README.md` and the
    [guides](guides/), and compile the examples that you change.
  - For a change to `native/` or to the engine: also
    `./gradlew :core:connectedAndroidDeviceTest` on a connected device.
    For a change to `media3/` or to `Core`: also
    `./gradlew :media3:connectedAndroidTest` (its playback test needs the
    internet).
    For a change to `proxy/` or to `Core`: also
    `./gradlew :proxy:connectedAndroidDeviceTest` (its playback test needs the
    internet).
    For a change to the WebRTC binding, also the phone with the Node peer
    in one swarm (`tools/node-peer/README.md`, "A phone in the swarm").
  - For a change in `tools/node-peer`: `npm test` and `npm run type-check`
    there.
  - Prettier on the changed files, with the version `tools/node-peer` pins
    (after `npm ci` there):
    `tools/node-peer/node_modules/.bin/prettier --check --ignore-unknown <files>`.
    Not on the `.docc` files of `swift/`: it breaks the links of DocC.
- **Kotlin goes in `commonMain`.** The library is for Android and for
  Apple platforms. A platform source set holds only what needs the platform, such as JNI, the
  logs or the HTTP engine; a plan names each such file and its reason. What
  iOS, tvOS and macOS share is in `appleMain`, and `iosMain` holds only what the
  others do not have: a Mac is where this code is developed and tested first.
  Tests go in `commonTest` in the same way, with the HTTP and WebSocket server
  of `testing/`, which is not published. `:media3` is Android only, as Media3
  is.
- **Known issues go in [`KNOWN-ISSUES.md`](KNOWN-ISSUES.md)**: an issue found
  and not fixed gets an entry; a fix removes its entry.
- Match the surrounding code's style, comment density and naming. Comments
  explain _why_; they do not restate the code.
- **C in `native/`:** C11 with GNU extensions (gnu11, for POSIX and platform
  functions). No C++ in our code: Ada is C++20,
  compiled as released, and our C calls only its C API. Each function that
  takes or returns a `JSValue` says who frees it; QuickJS's leak check in the
  C tests catches a value not freed. Only the engine thread touches a runtime (see
  [`specs/engine.md`](specs/engine.md)). The repository holds no external code: the
  build downloads QuickJS, Ada and the WebRTC library, pinned by URL and sha256
  in `native/cmake/deps.cmake`. It patches only usrsctp's timer thread
  (`native/cmake/usrsctp-timer.patch`), and no other one without a decision.
- **JS in `native/`:** the polyfills (`native/src/polyfills/`) reach C only
  through the natives object they get, and the JS tests are in
  `native/test/js/`, run by the C tests. Prettier formats both.

## Skills are procedures

`specs/` says what the system does and why. A skill says how to do a task in
this repository: the steps, the tools and the traps. Each one is a folder in
[`.agents/skills/`](.agents/skills/) with a `SKILL.md` whose front matter names
the skill and says when it applies. `.claude/skills` is a symlink to that
folder, so Claude Code loads the same files; an agent that loads no skills
reads the `SKILL.md` of a task before it starts that task. On Windows the
symlink needs `core.symlinks=true`.

| Skill                                                              | Use it when                                                                                                          |
| ------------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------- |
| [update-dependencies](.agents/skills/update-dependencies/SKILL.md) | Updating any dependency: Gradle, the catalog, the NDK, CI, QuickJS, Ada, the WebRTC library, the web core, node-peer |

## Things that are deliberate, not oversights

- **The names of the API are the web library's,** also where the style of Swift or Kotlin
  differs, such as `swarmId` in Swift. See [`specs/api.md`](specs/api.md).
- **The local server rewrites as little of a manifest as it can:** only the
  absolute URLs that the core needs. A URL that it does not rewrite, such as
  one for subtitles, goes to the origin: this costs P2P for that request, not
  the playback. See [`specs/local-server.md`](specs/local-server.md), "What
  the server rewrites".
- **A request the core does not recognise goes to the network.** This is
  normal operation, not an error path. A disagreement between the core's parse
  and the player's must cost P2P for that request, never the playback.
- **Player integrations do not describe streams to the core.** They pass
  manifest bytes, segment requests and the playback state, as in the web
  project's `specs/player-adapters.md`.
