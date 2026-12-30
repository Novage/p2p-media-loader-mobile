#!/bin/bash
# Builds the macOS demo and starts it: CONTRIBUTING.md, "The macOS demo".
# Each start is one more peer. The options go to the app: ../apple/Options.swift.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
root="$here/../.."
build="$here/build"
app="$build/P2P Demo.app"
framework="$root/proxy/build/bin/macosArm64/releaseFramework/P2PMediaLoaderKotlin.framework"

# Without Xcode, and with no JDK of its own: CONTRIBUTING.md, "Build".
xcodebuild -version > /dev/null 2>&1 || PATH="$root/tools/no-xcode:$PATH"
studio="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
if [ -z "${JAVA_HOME:-}" ] && [ -d "$studio" ]; then export JAVA_HOME="$studio"; fi

(cd "$root" && ./gradlew --quiet :proxy:linkReleaseFrameworkMacosArm64)

# A new folder: a peer that runs keeps its own files.
rm -rf "$app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Frameworks" "$build/logs"
cp "$here/Info.plist" "$app/Contents/"
cp -R "$framework" "$app/Contents/Frameworks/"
compile() {
  swiftc -O -wmo -swift-version 6 -warnings-as-errors -parse-as-library \
    -target arm64-apple-macos12.0 -F "$app/Contents/Frameworks" "$@"
}
# The layer in Swift, which an app gets as a package. Then the app with it.
compile -module-name P2PMediaLoader -emit-library -static -o "$build/libP2PMediaLoader.a" \
  -emit-module -emit-module-path "$build/P2PMediaLoader.swiftmodule" \
  "$root"/swift/Sources/P2PMediaLoader/*.swift
compile -I "$build" -L "$build" -lP2PMediaLoader -framework P2PMediaLoaderKotlin \
  -Xlinker -rpath -Xlinker @executable_path/../Frameworks \
  -o "$app/Contents/MacOS/P2PDemo" "$here"/Sources/*.swift "$here"/../apple/*.swift
# For this Mac only: "-" is no developer's identity. The framework first: the app's signature
# includes it.
codesign --force --sign - "$app/Contents/Frameworks/P2PMediaLoaderKotlin.framework" "$app"

if [ "${1:-}" = "--build-only" ]; then exit; fi
log="$build/logs/$(date +%Y%m%d-%H%M%S)-$$.log"
# After a crash, macOS would ask first if it may open the windows again.
open -n "$app" --args -ApplePersistenceIgnoreState YES -log "$log" "$@"
echo "Log: $log"
