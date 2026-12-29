# The local server

The local HTTP server gives P2P to a player that plays a URL and has no place
for the library's own data source. [scope.md](scope.md) says which players use
it.

**P2P through the local server is for HLS only.** AVPlayer plays HLS only, and
Media3 plays DASH with P2P through its own integration. A DASH stream plays
through the server with no P2P: the server passes each response on as it is, and
the core gets nothing. The proposal
[local-server-dash.md](proposals/local-server-dash.md) has the design for DASH.

## One more integration

The local server is a player integration, as those for HLS.js, dash.js and
Shaka in the web library, and as the Media3 one here ([api.md](api.md)). It
has the same duties, uses the same `Core` calls, and needs nothing more from
the core.

What differs is where it stands. The other integrations are inside the
player. The server sees only the player's HTTP requests:

| Duty                                     | Inside the player      | Local server                                     |
| ---------------------------------------- | ---------------------- | ------------------------------------------------ |
| Give the core every manifest             | From the player's load | From the player's request, which it also answers |
| Load segments through the core           | Yes                    | Yes                                              |
| Report the playback state                | Reads the player       | Cannot see it: asks the app                      |
| Place a live player and limit its buffer | Sets the player        | Cannot: gives the app the values                 |
| Tell the player the core's bandwidth     | Gives it the number    | Cannot: sends each segment at that speed         |
| Know that the stream changed or stopped  | Sees the player        | Cannot see it: the app says so                   |

So the app does a part of the work that the Media3 engine does itself
("The API").

## One port for each origin

The server has one port for each origin (scheme, host and port), and the path
and the query of a local URL are those of the real URL. So a relative or a
root-relative URL in a manifest is correct as it is: the player resolves it to
the local port, and the port tells the server the origin. Only a URL that
names an origin leads the player past the server.

With one port for all origins, the origin would have to be in the path. A
root-relative URL would then lose it, so the server would have to find and
rewrite every such URL, also in tags that it does not know, or playback would
fail.

Two spellings of one origin are one origin: `https://CDN.example:443` and
`https://cdn.example` have the same port. The server takes the scheme and the
host in lower case and leaves out the scheme's default port, as the core does
when it resolves a URL. So the real URL that the server makes from a local one is
the URL that the core knows.

## Who can use the ports

Every app on the phone can connect to a port of `127.0.0.1`, and in some browsers
a web page can too. The server adds what the app gives in `httpRequestSetup` to
its requests, such as the user's token. So with no check, another app could load
the content of this user, or any other URL of the origin that takes the token,
and never need to know the token.

So the server answers only the app's own player, and refuses every other
connection or request. How it knows the player is one function of the platform;
the rest of the server is common code.

**The process of the connection, on each platform.** The server looks if the other
end of the connection is a socket of its own process. Then it answers. On Android, it
closes every other connection. On Apple platforms, another connection must show a
secret (below).

- The check is in C: it looks for a socket of the process that goes from the
  client's port to the server's. Java has no public call for it. It runs once for
  each connection.
- On Android, it reads the list of the open files of the process. iOS has no such
  list, so on Apple platforms it tries each number that a file can have. In an app
  on an iPhone, there are 4864, and all of them take about 2 ms on a Mac.
- The client's address must be `127.0.0.1`. Another app can connect from
  `127.0.0.2` with a port number that the player has too, and the port alone would
  then name the player's socket.
- It needs nothing from the player or the app. On Android, the local URL has no secret.
- On Android, the player must run in the process of the engine, as Media3 and other
  players in an app do.

**On Android, a web page of the app is in the same process.** A `WebView` does its
network work there, so the check accepts its connections. Three rules keep a page
from reading an answer:

- The server removes the `Access-Control-*` headers of the origin's answers. A
  browser gives a page the answer of another site only with these headers. A
  native player does not use them.
- The server refuses a request whose `Host` is not the address of the port. A
  page's own host name can be made to lead to `127.0.0.1`, and the answer is then
  of the page's own site.
- Each answer has `Content-Security-Policy: sandbox`. An HTML page of the origin,
  such as a user's upload, could else read every answer of the same port.

The server does not look at `Origin`: an app can set it in its player, for a CDN
that asks for it.

Two other ways do not work there:

- **A secret in the user part of the URL,** as on Apple platforms (below). Media3
  does not read it, and Android's HTTP client does not send it after a 401.
- **A secret host name** (`http://<secret>.localhost:41234/`). Android knows only
  the name `localhost` itself, and asks a DNS server for a name under it: some
  servers answer `127.0.0.1`, and others that there is no such name.

A secret in the path does not work on any platform, because a root-relative URL
loses it, and neither does one in the query, which every relative URL loses.

On Android, the log has a warning for the first connection that each port refuses.

**On Apple platforms, also a secret in the user part of the URL**
(`http://p2p:<secret>@127.0.0.1:41234/`). On an iPhone, a process of the system opens
AVPlayer's connections, so the check of the process alone would refuse the app's own
player. Other players, such as VLC, connect from the process of the app, and some send
the secret only for the first playlist. So a connection must pass one of the two
checks, not both.

- The server answers 401 to a request without the secret, on a connection of another
  process. AVPlayer then sends it in the `Authorization` header, with this request and
  all later ones: playlists, segments and keys, on each connection.
- Each port has its own secret, a random UUID, in each of its URLs: also those that
  the server writes in a playlist or gives in a redirect. iOS can close the ports of a
  suspended app, and another app can then take the number of one. The player sends it
  the secret, which gives that app no other port, and no port of the next stream. It
  opens the same port when the server gets it back, because the player's URL stays the
  same.
- A port keeps at most 16 connections that did not show the secret: a new one closes the
  oldest one. So another app that holds connections open does not stop the player, and
  does not use up the app's file descriptors. An app that opens new ones without a
  pause can still close a connection of the player before it shows the secret.
- A connection gets at most 8 times a 401, and then closes. A client that does not read
  the answers would else hold the server's end open.
- The server removes `Authorization` from the player's requests, so that the origin
  does not get the secret. An app that needs this header for its origin gives it in
  `httpRequestSetup`, and not in the options of its `AVURLAsset`.
- Who has the local URL can use the server. The app does not log it or give it away.
- On macOS, AVPlayer connects from the process of the app, so it never needs the secret
  there. A test of the library turns the check of the process off, and plays with the
  secret, as an iPhone does.

The rules for web pages are the same there, although a `WKWebView` does its network work
in another process, and must show the secret. **An app that lets a page send requests
through its own HTTP client,** as some hybrid frameworks do, gives the page the way to
the ports, on each platform: these requests come from the process of the app, and CORS
does not apply to them. Such an app must not let the page reach `127.0.0.1`.

On each platform, a request has at most 64 KB and 100 lines without its body; the server
closes the connection of a longer one.

**Without a check, the server does not run.** A platform can have none, such as
32-bit x86, where the library's native code is missing. `ProxyStream.localUrl` is
then the real URL of the manifest, and the player plays without P2P, as with every
engine there ([api.md](api.md), "Without the native code").

This does not protect against a changed app or a phone whose user has root
access: they can read the token itself.

## Which requests are for a playlist

The server knows from the URL that a request is for a playlist of the stream,
before the response comes. There are two kinds:

1. **The first playlist.** Its URL is the `manifestUrl` that the app gives to
   `openStream`.
2. **The playlists that the master names:** those of the variants, and of the
   audio and video renditions. The server reads their lines for the rewrite
   ("What the server rewrites"), and keeps their URLs, relative ones too, until
   the stream closes.

Only these go to the core. The server rewrites URLs only in these, and in a
steering manifest ("Content steering"). The response must also start with
`#EXTM3U`, as the core needs it. When it does not, as an MPD or an error page,
the server passes it on as it is.

Every other request is for a segment that the core knows, or goes to the origin.
So the core does not get:

- **the playlists of an ad (an interstitial).** An ad can have a master of its
  own, whose streams would get the same IDs as those of the stream (`main0`). The
  web library's HLS.js adapter keeps them from the core for the same reason;
- **subtitle and I-frame playlists,** which the core has no use for;
- **a playlist that a steering server names with a whole URL** and the master does
  not ("Content steering").

They play with no P2P. If the server looked only at the content, it could not
tell the playlist of an ad from one of the stream, and it would have to check
every response.

**How URLs are compared.** The URL is the one that the player asked for first,
before a redirect. The server brings both URLs to one form, because a player can
write a character in another way than the master, such as a space as `%20`. It
ignores the query parameters that a player adds: those that start with `_HLS_`,
which low-latency HLS changes at each refresh, and `CMCD`. It gives the core both
URLs without them, because the core knows a playlist by the URL in the master. The
order of the parameters does not matter: ExoPlayer sorts them, and encodes them
again, when it adds one ("Content steering"). A playlist that the server does not
find in this way plays with no P2P.

## What the server rewrites

The server changes as little of a manifest as it can. It rewrites a URL only
when the URL is absolute (`https://cdn.example/a.ts`, or `//cdn.example/a.ts`)
and at least one of these is true:

1. It leads to bytes that the core can give to the player: a segment.
2. It leads to a manifest that has such URLs: a media playlist. A player that
   loads a manifest from the origin also resolves the manifest's relative URLs to
   the origin, and all its segments go past the server.

A rewrite replaces the origin with the local port of that origin, and keeps
the path and the query. Every other byte of the manifest stays as the origin
sent it. The core gets the original manifest with its real URL, so the swarm ID
and the segment identity are those of every other peer.

The server reads a playlist line by line, only to find these URLs. Everything
else in it, such as the segments' numbers and times, only the core reads.

| Manifest           | Rewritten                                                | What it leads to                            |
| ------------------ | -------------------------------------------------------- | ------------------------------------------- |
| HLS master         | The URI line after `EXT-X-STREAM-INF`                    | The playlist of a variant                   |
| HLS master         | `URI` of `EXT-X-MEDIA` with `TYPE=AUDIO` or `TYPE=VIDEO` | The playlist of an audio or video rendition |
| HLS master         | `SERVER-URI` of `EXT-X-CONTENT-STEERING`                 | The steering server ("Content steering")    |
| HLS master         | With this tag, also the other `URI`s of playlists        | A subtitle or I-frame playlist              |
| HLS media playlist | The URI line of a segment                                | A segment                                   |

The list is what the core shares, and the manifests that lead to it. An audio
or video rendition that no variant uses is rewritten too: the core ignores it,
and a check for it would add code with no gain.

### Variables

A playlist can define a variable and use it in a URL, such as `{$base}/a.ts`.
The server puts the values in the URL first, and then looks if it is absolute.
If it rewrites the URL, it writes the whole URL, with the values in it, at that
place. If not, the URL stays as it is, with its variables.

The server never changes an `EXT-X-DEFINE` tag. A variable can be only a part of
a URL, such as the host, and URLs that the server does not rewrite can use it
too.

The server reads the variables with `NAME` and `VALUE` in the same playlist,
where a value can use the variables before it.

It reads those with `QUERYPARAM`, whose value is in the query of the playlist's
own URL, only to find the variants. It never writes such a value: the player
puts it in, and players do not all read a query in the same way (`+` is a space
in ExoPlayer, and a `+` in AVPlayer). The core does not read `QUERYPARAM`, but
it ignores the query of a URL when it looks for a variant. So a variant such as
`sd.m3u8?token={$token}` has P2P, when no other variant has the same path. One
with such a variable in its path or host has none, and neither has a segment
whose URL has one, also in its query.

The server does not read a variable from the master (`IMPORT`), and the core does
not either. A URL with such a variable in its host stays as it is: only the player
knows its origin.

### Content steering

A stream can have the same video on more than one CDN, each one a pathway. A
steering server tells the player which pathway to use, also during the playback.

**Between the pathways that the master lists,** the server has nothing to do. The
variants of each pathway are rewritten as all others, so a change keeps P2P.

**A steering server can also make a new pathway from another one,** on a host that no
manifest has (`PATHWAY-CLONES`). The player takes the URLs of the other pathway, and
puts the new host in them. These URLs are local: they keep the scheme `http` and the
local port, where the new host has no server. So the server changes the steering
manifest:

1. The URL of the steering server in the master is rewritten, and its requests come to
   the server. The server knows them by this URL, and by a `RELOAD-URI` of a steering
   manifest, which it rewrites too.
2. In each new pathway, the server takes out `HOST` and `PARAMS`, and keeps them. It
   gives one parameter in their place, `p2pml-pathway`, with the ID of the pathway. The
   player then asks the port of the other pathway, with this parameter.
3. The server answers such a request with a redirect to the port of the new host, with
   the parameters of the pathway. It does this before it asks any origin, because the
   steering server can move the viewers from an origin that fails.

The rest is as for every redirect of a playlist ("Redirects"): the core gets the
playlist with the URL of the master as its first URL. So the viewers on the new host
stay in the swarm of the pathway that it was made from.

- **Only a pathway that the steering server of this stream made** leads to a redirect.
  If the request itself could name the host, a web page in the app could lead the
  server to a host of its own, with the headers that the app gives for the origin.
- **A pathway of a new pathway** has the host and the parameters of that one, where it
  has none itself: the parameter in the URL names only the last one.
- **The new host has the scheme and the port of the old one,** as AVPlayer keeps them.
  ExoPlayer alone keeps only the scheme. The two differ only when the old host has a
  port that is not the default one.
- **The subtitle and I-frame playlists of such a master are local too.** The player also
  takes them from the new pathway. In a real URL it would put the server's parameter,
  and it would stay on the old host. The core does not get these playlists.
- **A relative `RELOAD-URI` after a redirect** of the steering server is for the URL
  before the redirect, in AVPlayer and in ExoPlayer. The server knows the one for the
  URL after it too.
- **A pathway with whole URLs** (`PER-VARIANT-URIS`, `PER-RENDITION-URIS`) stays as it
  is, and so does one that is made from it. The player goes to these URLs directly, with
  no P2P. With the server's parameter in them, a CDN can refuse a signed URL.
- **What the server cannot read** goes to the player as it is.

`httpRequestSetup` gets the requests for the steering server too.

### The response

A manifest that the server gives to the player has other headers than the
origin's:

- **`Content-Length`** is the new length.
- **`Content-Encoding`** is absent: the server reads the manifest as text, so it
  gives it uncompressed.
- **`Cache-Control: no-store`**, and no `ETag` and no `Last-Modified`. The
  manifest has local ports, which a later stream does not have, so the player
  must not use it again from a cache.

### What it does not rewrite

Everything else stays as it is, known or not: subtitle playlists and I-frame
playlists (but see "Content steering"), ads, `EXT-X-MAP`, `EXT-X-PART`, `EXT-X-PRELOAD-HINT`, and keys.

The core knows an initialization segment and does not share it, so it does not
need the player's request for it.

A URL that is not rewritten still plays. An absolute one goes to its origin. A
relative one, such as that of an initialization segment, comes to the server, which passes the request to the origin as it is. So a
URL that the server fails to rewrite costs P2P, and not the playback.

**The exception is a URL that starts with `//`** and that the server does not
rewrite, such as `//cdn.example/init.mp4`. It has no scheme, so the player takes
`http` from the local URL, and the request can fail when the origin has only
`https`. The server does not correct these URLs: it would have to find them in
every tag, also in those that it does not know. A manifest for the local server
does not use them for what the server does not rewrite: initialization segments,
keys and subtitles.

## Rules from the other integrations

The server follows the same rules as the Media3 engine ([api.md](api.md),
"Media3"):

- **A segment that the core cannot load comes from the origin.** When the core
  fails or aborts a load, the server loads the segment from the origin and
  answers the same request with it. The core gives a segment whole, so the
  player has no part of it before that. A failure costs P2P for this request,
  and never the playback.

## Redirects

The server does not follow a redirect of the origin. It gives the redirect to
the player, with the local URL of the new place, and opens the port of the new
origin first when it has none.

The player needs this for a manifest: it resolves the manifest's relative URLs
against the last URL that it asked for. If the server followed the redirect,
the player would keep the old URL, and the relative URLs would lead to wrong
places. So a stream that starts with a redirect to a CDN gets P2P as any other.

- **Every request, not manifests only.** A redirect does not say what it leads
  to. If the server followed the redirect of a manifest that it did not know as
  one, playback would fail. A redirect that goes to the player always works.
- **The core gets both URLs of a manifest:** the one that the player asked for
  first, and the one after the redirects, as from every integration
  ([api.md](api.md), "Media3"). The swarm ID comes from the first, so the
  viewers of a stream meet, whatever CDN each of them is sent to. The server
  keeps the first URL ("The first URL of a redirect").
- **The server resolves `Location` itself,** against the real URL that it asked
  for, and gives the player a whole local URL. `Location` can be relative, and
  `httpRequestSetup` can send a request to another host than the one of the
  player's URL. The player would then resolve it to the wrong origin.
- **The player must not keep a redirect** for a later stream, whose ports are
  others. So it is always a temporary one (302), whatever the origin's status
  is, with `Cache-Control: no-store` and without the origin's other headers.

- **From `https` to `http`,** the player gets the origin's own `Location`, and no
  local URL. The server does not request it, so that the app's headers, such as a
  token, do not go out in clear text. The player follows it when the app allows
  cleartext for that host, and what is behind it has no P2P. The core refuses such a redirect too.

A segment that the core loads has no redirect for the player: the core's own
request follows it.

### The first URL of a redirect

The player asks for the new URL in a request of its own, which does not say
where it comes from. So when a playlist redirects, the server keeps a note: the
first URL, and the latest URL that it leads to. A request for that latest URL is
then a request for the playlist, and the core gets it with the first URL. A
redirect of anything else needs no note.

- **One note for each first URL.** A live playlist can redirect at each refresh,
  each time to a URL with a new token. The new URL replaces the one in the note,
  so there are never more notes than playlists.
- **One note for each latest URL.** Two playlists can lead to the same URL, such as
  in a break. The note of the one that redirected last stays.
- **A chain has one note.** When A leads to B, and B to C, the note is from A to
  C: the server finds that B came from A.
- **Both URLs are compared as every playlist's** ("Which requests are for a
  playlist"). The requests keep all their parameters.
- **The notes end** when the stream closes.

When a player asks for one playlist twice at the same time and gets two
different URLs, the second replaces the first in the note. The server then does
not know the request for the first of them, and passes its response on as it is:
the playback goes on, and the core does not get this response.

## Bandwidth

A player chooses the quality from the bandwidth that it measures. A segment from
the core's store or from a peer on the same network can come at once, and the
player would then choose a quality that is too high. The other integrations give
the player the core's own number, which the core measures from its downloads,
HTTP and P2P. A player that plays a URL has no place for this number.

So the server sends each segment from the core at the speed that the core
measured, and the player's own measurement gives the core's number:

1. The time for the segment is `bytes * 8 / bandwidth`, as the web library's
   adapters calculate it for their players.
2. The server subtracts the time that the player has waited for the core.
3. It sends the bytes evenly over the rest of the time, or at once when no time
   is left.

A segment of 2.5 MB takes 1 s at 20 Mbit/s. When the core gives it after 0.2 s,
the server sends it in 0.8 s.

**The headers go first, before the core loads the segment.** ExoPlayer, and
AVPlayer on macOS, measure from the headers of a response to its end. If the
server waited for the core before it sent them, the player would not count that
time: a segment that took 1 s to download would seem to come at once, and the
player would choose the highest quality at every start. So the response has no
length: the server does not know it at that time.

- **One number for all segments.** The player measures the segments of all
  streams together, and the core measures each stream type in its own way. So
  the server uses the last bandwidth of the main stream for each segment, also
  for one of an audio rendition, as the Media3 engine does.
- **At once, when a delay can stop the playback:** when the player's buffer
  (`playbackState()`) is shorter than the time that the rest of the segment
  would take. The server looks at it for each piece that it sends, because the
  viewer can seek. Also when the core has no bandwidth yet.
- **What comes from the origin** goes to the player as it arrives.

**The server does not use the player's quality settings.** AVPlayer takes no
bandwidth from an app, only a limit (`preferredPeakBitRate`). An app uses this
limit itself, such as for a quality menu or to save mobile data. If the library
also set it, one would replace the other.

## DRM and keys

The server has no API for DRM. The player and the app do what they do without
P2P: the core handles ciphertext only, peers share the segments as the origin
gives them, and the player decrypts them.

| Request                             | Path                                                                        |
| ----------------------------------- | --------------------------------------------------------------------------- |
| A segment                           | Through the core, encrypted                                                 |
| A Widevine licence                  | From the player to the licence server, whose URL the app sets in the player |
| A FairPlay key (`skd://`)           | To the app's own code, which the player calls                               |
| An AES-128 key with an absolute URL | From the player to its origin: the server does not rewrite the URL          |
| An AES-128 key with a relative URL  | Through the server, which passes it to the origin                           |

`httpRequestSetup` applies only to a request that comes through the server. For
the others, the app sets a header, a token or a cookie in the player. A service
can protect an AES-128 key with a login cookie: for a key with a relative URL,
the app gives the cookie with `httpRequestSetup` ("Cookies").

Two rules for a key that comes through the server:

- **The server only passes it on.** It does not keep the key, write it to a log
  or give it to the core, and no peer gets it.
- **Another app must not get it:** the server answers only the app's own player
  ("Who can use the ports").

P2P does not fit content whose segment bytes differ for each viewer, such as
encryption for each session or a personal watermark: a peer has other bytes for
the same segment. An app plays such content without the engine.

## The API

`ProxyP2PEngine` (`:proxy`) is the engine for a player that plays a URL, as
`Media3P2PEngine` is for Media3 ([api.md](api.md)). The app makes the player
and owns it. The engine gives it a URL to play.

```kotlin
class MyPlayerAdapter(private val player: MyPlayer) : PlayerAdapter {
    override fun playbackState() =
        PlaybackState(bufferAhead = player.bufferedSeconds, rate = player.rate)

    // Optional: for a player that has these settings.
    override fun setLiveDelay(delay: LiveDelay) {
        player.setLiveOffset(delay.delay)
        player.setMaxBuffer(delay.playerBuffer)
    }
}

val engine = ProxyP2PEngine(ProxyP2PEngineConfig(CoreConfig()))

val stream = engine.openStream(manifestUrl, MyPlayerAdapter(player))
player.play(stream.localUrl)

// The player stopped, or the next stream comes. Stop the player first.
stream.close()
// The end of the engine.
engine.close()
```

`MyPlayer` is any player, with the names that it has for these things.

- **The same as in every engine:** `getConfig()`,
  `applyDynamicConfig(DynamicProxyP2PEngineConfig(core))`,
  `addEventListener`, `removeEventListener`, and `close()`, which ends the
  core and the server.
- **`openStream(manifestUrl, adapter)`** opens the local port and gives a
  `ProxyStream`. `manifestUrl` is the real URL of the HLS playlist, a master or
  a media one. `adapter` connects the engine to the app's player (below).
- **`ProxyStream.localUrl`** is the URL for the player. The app always takes
  it from the stream and never builds it: the port is another one each time.
- **`ProxyStream.close()`** says that the player no longer plays the stream.
  The core leaves the swarm, and the stream's ports close. The engine is then
  ready for the next stream. It has no `destroy()` of its own, because this is
  what `destroy()` does in the other engines.

**Where the server cannot run, the player plays without P2P.** `localUrl` is then
the real `manifestUrl`, and the app does nothing special. This is so with no
native code (32-bit x86), for a URL that is not `http` or `https`, when the ports
do not open, after `close()` of the engine, and on a network whose proxy settings
send the requests to `127.0.0.1` to the proxy too (a Wi-Fi with a proxy and an
empty bypass list). The engine does not call the adapter then.

`openStream` gives an object, not the URL alone, so that what belongs to a
stream has a place, and a later addition does not change the call.

### What the server expects of a player

The server works with a player that does these things:

- **It connects from the process of the app,** or it sends the user part of the URL with
  each request that gets a 401 (Apple platforms, "Who can use the ports").
- **It follows a redirect** from one local port to another, and resolves the relative
  URLs of a playlist against the new URL. A redirect to a port that has a secret has it
  in its URL.
- **It asks for a playlist with the URL of the master.** It can add parameters that start
  with `_HLS_`, and write the characters and the order of the query in another way.
- **It waits for the first byte of a segment** while the core loads it, and plays a
  segment whose response has no length.

AVPlayer (macOS and iOS 27) does all of them:

- It measures the bandwidth from the headers of a response. With an origin of 10 Mbit/s
  it measured 7.6 Mbit/s, and with one of 2.4 Mbit/s it measured 2.4 and changed to the
  lower quality with no stall.
- It waits 90 s or more for the first byte of a segment without a new request, and loads
  one segment of each type at a time.
- It does not request the rest of a segment that breaks off (KNOWN-ISSUES.md).
- An offset to the live edge that is set during the playback moves it with no seek and
  no stall.
- With AirPlay video and the local URL, the iPhone or the Mac loads the segments and
  passes them to the TV, and P2P works in both directions. With the public URL, the TV
  loads the stream itself. The position starts near 0 again when AirPlay starts.

VLC 3.0 and ffmpeg 9.0 play through the server too, tested on macOS with a VOD stream that
has separate audio, and with playlists that redirect to another host. VLC also played a
live stream, and a seek.

- **VLC** sends the user part of the URL only for the first playlist. So it plays inside
  the app, as a library, and not as a program of its own.
- **ffmpeg** sends it with each request, so it plays in both ways.

### The player adapter

`PlayerAdapter` is what the engine needs from a player and cannot get from its
requests. An app writes it once for its player, and gives it to each stream. A
ready integration for a player that uses the local server, such as AVPlayer,
is an adapter too, and its app writes none.

```kotlin
public fun interface PlayerAdapter {
    public fun playbackState(): PlaybackState
    public fun setLiveDelay(delay: LiveDelay) {}
}
```

With no `setLiveDelay`, a lambda is enough:
`engine.openStream(url) { PlaybackState(...) }`.

- **The adapter is a required argument.** With no playback state, the core
  takes the buffer as empty, so every request is urgent, and the stream gets
  little or no P2P. The player would play correctly and nothing would fail, so
  the app would have no sign of it. An app that had to send the state could
  forget it. With a required adapter it cannot.
- **It runs on the thread that called `openStream`,** because most players
  allow calls from one thread only. The thread must have an event loop (a
  `Looper` on Android), as the main thread has: `openStream` throws
  `IllegalStateException` on a thread that has none.
- **It must be fast:** it reads or sets the player and returns.
- **When it throws,** the log has a warning, and the engine goes on: a fault in
  an adapter costs P2P, and not the app.

**`playbackState()`** gives the seconds buffered ahead of the playhead, and the
rate, 0 when the player does not play. The engine calls it once a second while
the stream is open.

**`setLiveDelay(delay)`** gives the player's place in a live stream. The core
knows how far behind the live edge a player must play, and how much it may
buffer, so that the segments between them are left to peers. The Media3 engine
sets both itself. Here the adapter does it, from the `LiveDelay`: `delay`,
`playerBuffer` and `maxLiveLatency`, all in seconds ([api.md](api.md),
"Media3", says what each one is for).

- **When it is called:** when the core has the values, and at each change. A
  stream that is not live never calls it.
- **It comes just before the first live main playlist:** the core has the values only
  when the player asks for the stream's playlist. The server sends this
  playlist when `setLiveDelay` has returned, or after 2 s when the app's thread is
  busy for so long. Later changes of the values hold no playlist. So a player that
  reads its settings when it gets the playlist starts at the right place, and
  another one moves there. Without this order, a main thread that is busy for a
  millisecond is enough: AVPlayer then knows the playlist, gets the place too late,
  and stands still for about half a minute. To have the values before the start,
  the engine would have to load the playlists before it gives the URL, which makes
  each start slower and doubles these requests.
- **It is optional.** A player with no such settings still plays, with less
  P2P on a live stream.

### The segments

The server asks the core for each GET request that is not for a playlist: for the
whole file, or for one range with both ends, which is a segment of a file with
many. `Range: bytes=0-`, which some players send for a whole file, is the whole
file too, and gets a 200. The response to another range is a 206, with `*` in its
`Content-Range` for the size of the file, which the core does not know. When the
core does not know the segment, the origin answers the request.

**A fault of the core costs P2P, and not the playback.** The headers are out
when the core fails to load a segment ("Bandwidth"), so the server requests it
from the origin and sends these bytes as the body. The player gets them
uncompressed, because the headers named no compression. When the origin does not
have it either, the body breaks off with no byte. The player requests the
segment again, as after a fault of the network, and that request goes to the
origin alone: the player gets its status, such as a 404, or its redirect.

**The server asks for the rest of a segment itself.** When the origin's connection
breaks after some bytes, the player cannot do it: the response has no length, and
AVPlayer stops for good. So the server requests the rest as a range, once a second,
and continues the same body until it has the whole segment. The body breaks off
when no byte comes for 60 s, or at an answer that another request would not change,
such as a 404 or one from an origin with no ranges
([KNOWN-ISSUES.md](../KNOWN-ISSUES.md)).

### The swarm ID

**A local URL is never part of a swarm ID.** By default, the original URL
names the swarm: the real URL of the manifest that the app gives to
`openStream`, without its query. For
`https://cdn.example/live/master.m3u8?token=1`, played as
`http://127.0.0.1:41234/live/master.m3u8?token=1`, it is
`https://cdn.example/live/master.m3u8`.

A swarm ID with a local host or port would differ on each phone and at
each start, and no two viewers would meet. With the original URL, a phone and a
browser that play the same URL meet with no setting.

So the server changes each local URL back to the real one before it calls the
core, for manifests and segments, and the core never sees a local URL.
The app's functions in the settings, such as `swarmIdFunction` and
`segmentFilter`, get real URLs too. A redirect does not change the swarm ID
("Redirects").

An app sets an ID only when viewers of the same content have different URLs,
such as one for each region. The web page must set the same ID. An engine plays
one stream after another, so the app gives the ID of each one with
`swarmIdFunction` ([api.md](api.md), "Media3", "A swarm for each item"). A
`swarmId` string is one ID for all the streams of the engine: it is right only
for an engine that plays one stream.

### Requests to the origin

The server sends a request that the core does not load to the origin, with the
player's own headers. The app can change it with the core's
`httpRequestSetup` ([api.md](api.md), "Functions in the settings"): the server
calls the same function for its requests (manifests, initialization
segments, keys and every other one) as the core does for segments. An app
writes a token header or signs a URL in one place.

- **Which function:** the one that `CoreConfig` has for both stream types,
  because a request such as one for a manifest belongs to no type. The
  function of `mainStream` or `secondaryStream` is for the core's segments
  only. One in `applyDynamicConfig` replaces it.
- **What it gets:** the real URL of the request in `segmentUrl`, whatever the
  request is for.
- **What it gives:** its headers replace the player's of the same name. Its
  URL is for the request only: the core keeps the URL that the manifest has,
  so a signed URL does not change the segment identity.
- **A redirect or a steering server can lead to another host.** The server calls
  the function for the new URL too. A function that adds a token to every request
  gives it to that host, so the app checks the host of `segmentUrl` first.

**The player's headers.** The server leaves out only what does not fit the
origin: `Host`, `Cookie` (below), the headers of one connection, such as
`Connection`, and `Content-Type`, which a request with no body does not need. For
a playlist it also leaves out `Range`, `Accept-Encoding` and the headers that ask
if something changed, because it needs the whole text. When a player sends no
`Accept-Encoding`, the server asks for `identity`, so that the player gets the
bytes as it asked for them. On Apple platforms it does that for each request with a
`Range`: Apple's client decodes each response, also a cut piece of a compressed one.

The app's function can replace a header, but not the ones that a playlist request
leaves out, and it gets no range for such a request. For a segment that has a byte
range, a `Range` of its own stays, such as for a file that has many segments. When
the origin then breaks off the segment, the server does not get the rest.

**The answers.** The player gets the origin's status, headers and body as they
come, except for a manifest and a redirect (above), the headers of one
connection, `Set-Cookie`, `Alt-Svc` and `Content-Security-Policy`, and the headers
for web pages ("Who can use the ports").

**On iOS and macOS** Apple's client changes three things. A compressed body
reaches the player decoded, with no `Content-Encoding` and no length. An answer
with a header that is not correct, such as a name with a space, becomes a 502
([engine.md](engine.md)). And the whole body is in memory when the network is
faster than the player ([KNOWN-ISSUES.md](../KNOWN-ISSUES.md)).

**When there is no answer,** such as when the network fails or the app's function
throws, the player gets a 502, and the log says why. The player then does what it
does for every server error, such as a retry. When a body breaks off, the server
closes the connection, so that the player does not take the part for the whole.
A player that closes the connection ends the server's request too.

#### Cookies

The server keeps no cookies. An app whose origin needs one gives it as a
`Cookie` header with `httpRequestSetup`, for the core's segments and for the
server's requests.

The server removes `Set-Cookie` from the origin's responses, and `Cookie` from
the player's requests. The player sees one local host for every origin,
and a cookie does not belong to a port: the player would send the cookie of one
origin to all of them.

So a cookie that the origin sets during the playback has no effect. It is the
same in the web library by default: a browser does not keep or send the cookies
of another origin than the page's, unless the request asks for it.

The core follows the redirects of its own requests, and a redirect to another
host does not take the cookie with it ([engine.md](engine.md)). When that host
needs a cookie, the core's request fails, and the server then loads the segment
from the origin. The player gets the redirect and asks for the new URL, and
`httpRequestSetup` can give the cookie of the new host for that request.

The library does not give the app the headers of a response, so the app cannot
read such a cookie from it. When the origin sets the cookie once, the app can get
it before the playback: it requests the manifest with its own HTTP client, reads
`Set-Cookie`, and gives the cookie with `httpRequestSetup`. When the cookie
expires during the playback, the app must request a new one before that.

A request that does not come through the server, such as one for an
initialization segment with an absolute URL, has the player's own cookies. The
app sets them in the player.

### One stream at a time

An engine has one open stream. `openStream` closes the stream that is open.
A player that prepares its next item ahead gets no local URL for it, because
the next stream would take the core from the one that plays: the app opens the
next stream when it starts to play it.

### What the app must allow and do

- **Cleartext to `127.0.0.1`.** A local URL is `http`. Android 9 and later
  blocks it for a player that follows the app's network security config, so
  the app allows cleartext for `127.0.0.1` there. The library does not change
  the app's config. The sample has one (`network_security_config.xml`).
- **One process on Android.** The player runs in the process of the engine: the
  server refuses a player in another process of the app.
- **Casting.** A receiver that loads the stream itself, such as a Chromecast,
  cannot reach the phone's local port. The app gives it the real URL
  ([scope.md](scope.md)). With AirPlay, an iPhone and a Mac play the local URL: they
  load the segments themselves and pass the video to the TV, with P2P. The app does
  nothing for it. AVPlayer can choose a higher quality for the TV. Then only peers
  that play this quality have its segments.

### On iOS

The API is the same in Swift ([api.md](api.md), "In Swift"), and the server is common
code.

```swift
let engine = try ProxyP2PEngine(config: ProxyP2PEngineConfig(core: CoreConfig()))
let stream = try engine.openStream(manifestUrl: url, adapter: AVPlayerAdapter(player: player))
player.replaceCurrentItem(with: AVPlayerItem(url: URL(string: stream.localUrl)!))
```

- **`AVPlayerAdapter` is part of the library,** for iOS, tvOS and macOS. It reads the
  loaded time ranges and the rate, and sets the live delay on the player's item:
  `configuredTimeOffsetFromLive` and `preferredForwardBufferDuration`. An app with
  AVPlayer writes no adapter.
  - **A value that the app set stays,** except an offset that is the same as the one
    that AVPlayer recommends: the two look the same.
  - **An item gets the values once.** AVPlayer jumps in the picture at each new
    offset. While a playlist grows, the core's delay grows with it, and the player
    would go back to the same place at each segment.
  - **An item gets no values while the player joins the stream:** when it knows the
    playlist and has no place yet. With an offset that is larger than its own, AVPlayer
    would go to its own place, near the live edge, and wait there with a full buffer
    until the edge is that far away. The adapter sets the values at its next report,
    and the player jumps to the place and loads there.
  - **A seek of the app stays inside the item's `seekableTimeRanges`,** also the one of a
    button that skips forward. AVPlayer ends this range at the offset, not at the live edge. After a seek past it,
    the player waits in the same way (KNOWN-ISSUES.md).
  - **An item that the player gets later** has the values when it is ready and
    live. An item that is not live never gets them.
  - `maxLiveLatency` is not used: AVPlayer has nothing for it. After a pause that is
    longer than the playlist, it goes on at the oldest segment.
- **An adapter of the app's own** is a class with both methods: Swift does not
  see the empty `setLiveDelay` of the Kotlin interface, and cannot give a
  closure for it.
- **A public function that throws says so with `@Throws`.** Swift then gets an
  error that it can catch. A Kotlin exception from a function without it ends
  the app.
- **The ports after the background.** iOS suspends an app in the background
  that plays no sound, and can close its listening sockets. The player still
  has the old local URLs. So when the app comes back
  (`UIApplicationWillEnterForegroundNotification`), the server asks each of its
  ports for an answer, and opens one that gives none again, with the same number.
  A port that answers stays as it is: the player can use it at that moment.
- **The screen locked, or another app in front.** The library changes no setting of
  the app or of its player. For playback that goes on, the app has the background mode
  `audio` in its `Info.plist` and the category `playback` in its `AVAudioSession`, and
  sets `audiovisualBackgroundPlaybackPolicy` of the player to `continuesIfPossible`.
  Without the policy, iOS pauses a video when the screen locks, and then suspends the
  app, and the server with it.
- **Cleartext.** App Transport Security is the iOS rule for `http`. An
  app whose settings block the player's requests to `127.0.0.1` allows them in
  its `Info.plist`. The library does not change it. When the origin is `http`, the
  app also allows its host: `NSAllowsArbitraryLoadsForMedia` is for AVPlayer only,
  and the library loads the stream with `NSURLSession`.
- **A proxy of the system's settings** that also takes `127.0.0.1` gives the real URL
  in `localUrl`, as on Android. With a script that chooses the proxy, the library
  does not know, and does the same.
