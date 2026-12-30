#!/bin/bash
# Builds an iPhone app that uses the package in build/swift-package: CONTRIBUTING.md, "The library
# for Swift". With `simulator`, it builds the app for a simulator.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
build="$here/../../build/consumer-app-ios"
platform=iOS sdk=iphoneos
if [ "${1:-}" = simulator ]; then platform="iOS Simulator" sdk=iphonesimulator; fi

xcodebuild -project "$here/ConsumerApp.xcodeproj" -scheme ConsumerApp \
  -destination "generic/platform=$platform" -derivedDataPath "$build" -quiet build \
  CODE_SIGNING_ALLOWED=NO
app="$build/Build/Products/Release-$sdk/ConsumerApp.app"
# What a developer gets with no work: the framework, and the licences in it.
test -s "$app/Frameworks/P2PMediaLoaderKotlin.framework/P2PMediaLoaderKotlin"
test -s "$app/Frameworks/P2PMediaLoaderKotlin.framework/licenses.txt"
echo "$app"
