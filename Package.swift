// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "P2PMediaLoader",
    // As `ios-min`, `tvos-min` and `macos-min` in gradle/libs.versions.toml.
    platforms: [.iOS(.v15), .tvOS(.v15), .macOS(.v12)],
    products: [.library(name: "P2PMediaLoader", targets: ["P2PMediaLoader"])],
    targets: [
        .target(
            name: "P2PMediaLoader",
            dependencies: ["P2PMediaLoaderKotlin"],
            path: "swift/Sources/P2PMediaLoader"),
        // ./gradlew :proxy:assembleP2PMediaLoaderKotlinReleaseXCFramework makes it.
        .binaryTarget(
            name: "P2PMediaLoaderKotlin",
            url: "https://github.com/Novage/p2p-media-loader-native/releases/download/v1.0.0-beta.1/P2PMediaLoaderKotlin.xcframework.zip",
            checksum: "fe34d1358f6cb1fdf09ac790499b22b5ba90515fa78f74e4e8b8c757339e6ba8"),
    ]
)
