# P2P Media Loader Native

Viewers of a video stream share its segments with each other, so your servers and your CDN
send less data. This is the reference of the API. To install the library and to use it, read
the [main page](https://github.com/Novage/p2p-media-loader-native/tree/v1.0.0-beta.1#readme)
and the guides below.

| Your player                        | Module                    | Start with                          |
| ---------------------------------- | ------------------------- | ----------------------------------- |
| Media3 ExoPlayer, on Android       | `p2p-media-loader-media3` | `Media3P2PEngine`                   |
| AVPlayer, on iOS, macOS and tvOS   | `p2p-media-loader-proxy`  | `ProxyP2PEngine`, `AVPlayerAdapter` |
| Other players that play an HLS URL | `p2p-media-loader-proxy`  | `ProxyP2PEngine`, `PlayerAdapter`   |

The settings and the events are the same for each player. They are in
`p2p-media-loader-core`: start with `CoreConfig` and `CoreEvent`.

**For Swift:** this reference shows the API in Kotlin. In Swift, some names are different, such
as `CoreEventOnChunkDownloaded.shared` for `CoreEvent.OnChunkDownloaded`. The
[AVPlayer guide](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/avplayer.md)
has the examples in Swift. Xcode shows the declarations in Swift, with the same descriptions:
their texts and examples use the names of Kotlin.

Guides:

- [Media3](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/media3.md)
- [AVPlayer](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/avplayer.md)
- [Other players](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/other-players.md)
- [Settings and events](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/settings.md)
- [Playback in the background and on a TV](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/background.md)
- [No P2P, and other problems](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/troubleshooting.md)
- [From the old Android library](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/migration.md)
