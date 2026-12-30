# Playback in the background and on a TV

P2P follows the player. While the player plays, the library downloads and uploads, also
with the screen locked or with another app in front. Your app only has to keep the
playback alive, as it does without the library.

**A paused player is still a peer.** It keeps its connections, and it downloads and
uploads. To stop this, stop the player or close the stream. To stop the upload only, set
`isP2PUploadDisabled`: [Settings](settings.md#change-a-setting-during-the-playback).

## Android

- Keep the player and the engine in a
  [`MediaSessionService`](https://developer.android.com/media/media3/session/background-playback),
  and not in an activity.
- Keep the CPU and the Wi-Fi awake while the player plays. The library needs them as the
  player does:

```kotlin
val builder = ExoPlayer.Builder(context).setWakeMode(C.WAKE_MODE_NETWORK)
val player = engine.buildPlayer(context, builder)
```

`setWakeMode` needs the permission `android.permission.WAKE_LOCK`.
The [demo app](../samples/android) does all of this.

## iOS

iOS stops an app in the background, and the local server with it. For playback that goes
on, your app needs three things:

1. `UIBackgroundModes` with `audio` in `Info.plist`.
2. An audio session for playback:

   ```swift
   try AVAudioSession.sharedInstance().setCategory(.playback)
   try AVAudioSession.sharedInstance().setActive(true)
   ```

3. For video, a player that goes on when the screen locks:

   ```swift
   player.audiovisualBackgroundPlaybackPolicy = .continuesIfPossible
   ```

Without background playback, pause the player before your app leaves the screen, or open
the stream again when it comes back. When iOS closed the local server in the background,
the library opens it again when the app comes back, and the player can go on.

## AirPlay

AirPlay from an iPhone or a Mac has P2P, and your app does nothing for it. The device loads
the video and sends it to the TV. AVPlayer can choose a higher quality for the TV, and then
only viewers with this quality share with it.

## Chromecast

A Chromecast loads the stream itself and cannot reach the server in your app. Give it the
public URL of the stream, and not the local URL. It plays without P2P.
