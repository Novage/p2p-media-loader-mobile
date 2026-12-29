# Proposal: a disk storage for segments

Not a spec. This proposal describes a design the library does not have, and
what would justify building it. See "`specs/proposals/` is the one exception"
in [`AGENTS.md`](../../AGENTS.md).

## The gap

The core keeps its segments in memory, up to a limit that comes from the memory
of the device ([engine.md](../engine.md), "The memory for segments"). A long VOD
uses all of it, and a device with little memory keeps few segments for its peers.

On the web, an app can give the core its own segment storage with
`customSegmentStorageFactory`. The Kotlin API does not have this setting
([KNOWN-ISSUES.md](../../KNOWN-ISSUES.md), "The API is not complete").

A live stream needs a disk storage little, because the core keeps only a short part
behind the player.

**Build it when** an integrator has viewers who watch long VOD streams, and the
limit of the memory costs a measurable part of their P2P.

## The design

A storage that is ready to use, in the library, with a folder and a size limit as
its settings. It works with every integration, and the core does not change:

- The list of the segments stays in JS, because the core needs an answer at
  once from `hasSegment`, `getStoredSegmentIds` and `getUsage`.
- Only the bytes go to Kotlin, to write, read and delete a file. The core
  already waits for the methods that write and read a segment.
- The files are in the app's private folder, because the segments of a stream
  with no encryption are readable. The library deletes them when the stream
  closes, and at the next start after a crash.

## To decide

- Whether an app can also write a storage of its own in Kotlin. The core's
  thread would wait for each method that must answer at once.
- Whether the segments stay for the next play of the same stream. The core
  must then find them again, and they need an age limit.

## The measurement that decides

On a phone and on a TV, with a VOD and a peer: the battery use, the writes to the
flash storage, and whether the disk is fast enough for the player and the peers at
the same time, against the storage in memory.
