# Changelog

What changed in each version. A version with no hyphen is final; `1.0.0-beta.1` is a beta of
`1.0.0`.

## 0.0.0-trial.1

A trial of the release. Do not use it.

## 1.0.0-beta.1

The first version of the new library, for Android, Google TV, iOS, macOS and tvOS. It runs the core of
P2P Media Loader 5, so an app shares segments with the web pages that play the same stream.

- **Android:** Media3 plays HLS and DASH with P2P. Add
  `ua.com.novage:p2p-media-loader-media3` from Maven Central.
- **iOS, macOS and tvOS:** AVPlayer plays HLS with P2P. Add this repository as a Swift package.
- **Other players** play HLS with P2P from a local URL.

It replaces the old Android library, which has another API and other peers:
[how to move an app](https://github.com/Novage/p2p-media-loader-native/blob/v1.0.0-beta.1/guides/migration.md).
