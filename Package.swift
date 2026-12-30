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
            path: "proxy/build/XCFrameworks/release/P2PMediaLoaderKotlin.xcframework"),
    ]
)
