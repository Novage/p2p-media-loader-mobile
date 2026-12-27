# Proposal: DASH through the local server

Not a spec. This proposal describes a design the library does not have, and
what would justify building it. See "`specs/proposals/` is the one exception"
in [`AGENTS.md`](../../AGENTS.md).

## The gap

The local server ([local-server.md](../local-server.md)) gives P2P to HLS
only. A DASH stream plays through it with no P2P: the server passes each
response on as it is.

Few players need more. AVPlayer does not play DASH, and Media3 plays it with
P2P through its own integration. What is left is the other URL players on
Android, such as VLC. An MPD is also the harder manifest to rewrite. It is XML,
the meaning of a URL depends on the elements around it, and common Kotlin has no
XML parser.

**Build it when** an integrator has DASH streams and a player on Android that
has no integration of its own.

## The design

The server does for an MPD what it does for a playlist: it gives the original to
the core, and rewrites the absolute URLs that lead to what the core shares. The
API does not change.

### A smaller first step: relative URLs only

An MPD with only relative URLs needs no rewrite. The player asks the server for
each segment, so it is enough to give the MPD to the core. The server then needs
three things: to know that a response is an MPD, the segment index, and the
removal of `PatchLocation` (all below). It needs no reader for the MPD.

An absolute URL leads the player to the origin: these segments play with no P2P.
So a stream with an absolute `BaseURL` gets nothing from this step.

### What the server rewrites

| Rewritten                                                                                 | What it leads to                                       |
| ----------------------------------------------------------------------------------------- | ------------------------------------------------------ |
| `BaseURL` of the MPD, a Period, and a video or audio AdaptationSet or its Representations | The base of segment URLs, or the file of `SegmentBase` |
| `media` of a `SegmentTemplate`, and of a `SegmentURL` in a `SegmentList`, at each level   | Segments                                               |
| `Location`                                                                                | The next MPD                                           |

"At each level" is a Period, and a video or audio AdaptationSet or its
Representations: what is on a Period applies to all its AdaptationSets, also to
those for text, as a `BaseURL` does.

It does not rewrite:

- URLs inside text, image and trick-mode AdaptationSets, initialization segments
  (`initialization` of a `SegmentTemplate`, `sourceURL` of `Initialization`),
  `UTCTiming`, and licence URLs. The core loads the time of `UTCTiming` itself.
- `sourceURL` of `RepresentationIndex`, and the `index` attributes of
  `SegmentTemplate` and `SegmentURL`. The core does not read them.

The rewrite needs a small reader that goes through the tags of the MPD, knows
the element that it is in, and keeps every other byte. A full XML parser would
write the text again in another form. A URL that the reader misses costs P2P,
and not the playback.

### `PatchLocation`

The server removes the `PatchLocation` elements from an MPD. A player that
follows one no longer loads the whole MPD at a refresh, only the changes. The
core cannot read these: it would keep the old segments, and P2P would end in a
live stream while the playback goes on. Without the element, the player loads the
whole MPD, as it does for a stream that has none. The web library's adapters
remove it for the same reason.

### The segment index (`sidx`)

A `SegmentBase` representation is one file, and the `sidx` box in it says where
each segment is. For the rewrite, the index is as a segment: it is in the same
file, so the rewrite of `BaseURL` covers it.

For a request, it is not. The core never loads an index. The integration does,
as in the web library: the server knows the player's request for it with
`isSegmentIndex`, loads it from the origin, and gives the same bytes to the
player and to `processSegmentIndex`. So the index is loaded once. Without it,
the core knows no segments of the stream, and the stream has no P2P.

A redirect of the index does not go to the player, unlike every other one: the
server knows the request, and nothing resolves against its URL. So the server
follows the redirect itself, and the core gets the index with the URL that the
MPD gives.
