# P2P Media Loader Native

Viewers of a video stream share its segments with each other, so your servers and your CDN
send less data. This is the reference of the API for Android, in Kotlin. For iOS, tvOS and macOS,
see the
[reference in Swift](https://novage.github.io/p2p-media-loader-native/docs/v1.0/swift/documentation/p2pmedialoader/).
To install the library and to use it, read
the [main page](https://github.com/Novage/p2p-media-loader-native/tree/v1.0.0-beta.1#readme)
and the guides below.

| Your player                        | Module                    | Start with                        |
| ---------------------------------- | ------------------------- | --------------------------------- |
| Media3 ExoPlayer                   | `p2p-media-loader-media3` | `Media3P2PEngine`                 |
| Other players that play an HLS URL | `p2p-media-loader-proxy`  | `ProxyP2PEngine`, `PlayerAdapter` |

The settings and the events are the same for each player. They are in
`p2p-media-loader-core`: start with `CoreConfig` and `CoreEvent`.

The library makes the objects that an event or a function of the settings gives you. Read their
fields, but do not call their constructor or `copy()`, except in your tests: a new version can add a
field, which changes both.

Guides:

- [Media3](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/media3.md)
- [Other players](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/other-players.md)
- [Settings and events](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/settings.md)
- [Playback in the background and on a TV](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/background.md)
- [No P2P, and other problems](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/troubleshooting.md)
- [From the old Android library](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/migration.md)
