# No P2P, and other problems

## Nothing comes from peers

Do these checks in this order.

1. **Is there another viewer?** One device alone gets everything over HTTP. Play the same
   URL on a second device, or in the
   [web demo](https://novage.com.ua/p2p-media-loader/demo.html).
2. **Do both play the same quality?** Each quality has viewers of its own. For a test, let
   both players use one quality only.
3. **Do both have the same swarm?** Compare `stream.streamSwarmId` of the event
   `OnStreamAdded` on both devices. It has the version of the protocol (`v3`), the name of the content and
   the name of the stream. When the names of the content differ, set `swarmId`:
   [Who shares with whom](settings.md#who-shares-with-whom).
4. **Does the tracker answer?** Listen to `OnTrackerError` (in Swift, the names of the events have
   no `On`: `.trackerError`). Both devices need one tracker in
   common.
5. **Do peers connect?** Listen to `OnPeerConnect` and `OnPeerConnectError`. Some networks
   do not let two devices connect, such as mobile networks and offices. Try both devices on
   the same Wi-Fi. For difficult networks, add a TURN server to `rtcConfig`. It
   must work over UDP: the library leaves out `turns:` and `transport=tcp`. Your list replaces
   the default STUN servers. An Android
   emulator is behind a network of its own: use a real device.
6. **Is the segment known?** Many events `OnSegmentRegistryMiss` mean that the player
   requests other URLs than the manifest has. The [known issues](../KNOWN-ISSUES.md) name the
   usual reasons. With the local server, a key gives this event too: ignore these.
7. **Does the player buffer enough?** With a short buffer, each segment is urgent and comes
   over HTTP. In an adapter of your own, check that `bufferAhead` is correct. In a live
   stream, a very short delay leaves no time for peers.

With Media3, check also that `bindPlayer` was called when your app builds the player.

With the local server, check that `localUrl` (`localURL` in Swift) starts with `http://127.0.0.1` or
`http://p2p:`. When it is your own URL, the library cannot run its server on this device, for example
because of a proxy in the network settings.

## The picture stands still at the start or after a seek (AVPlayer)

A seek went past the end of `seekableTimeRanges`:
[Live streams](avplayer.md#live-streams).

## The stream does not play through the local server

| What you see                                                                               | What to do                                                                                                                                                     |
| ------------------------------------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Android: `CLEARTEXT_NOT_PERMITTED`, or "Cleartext HTTP traffic to 127.0.0.1 not permitted" | Allow it: [Other players](other-players.md#1-allow-http-to-127001-on-android)                                                                                  |
| iOS: an error of App Transport Security                                                    | Add the keys: [AVPlayer](avplayer.md#infoplist)                                                                                                                |
| The player times out on a segment                                                          | Set a read timeout of 30 s or more                                                                                                                             |
| A login by cookie fails                                                                    | The server keeps no cookies. Give the cookie with `httpRequestSetup`                                                                                           |
| Only the key or the subtitles fail                                                         | Their URLs start with `//`: write `https://` in the playlist. Or their URL is absolute and needs a token: [Tokens and headers](settings.md#tokens-and-headers) |

## `openStream` throws

This is for Android: call it on the main thread, or on another thread with a `Looper`. In Swift,
it does not throw.

## The log

On Android, the library writes warnings with the tag `P2PML`:

```bash
adb logcat -s P2PML
```

On Apple platforms, the library writes to the log of the system: see it in the console of
Xcode or in the Console app.

## Report a problem

Look at the [known issues](../KNOWN-ISSUES.md) first. Then open an
[issue](https://github.com/Novage/p2p-media-loader-native/issues) with the platform, the
player, the version of the library, the log, and a public URL of the stream if you have one.
Remove tokens from URLs before you post them.
