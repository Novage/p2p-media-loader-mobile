#!/bin/bash
# Builds the iOS demo and starts it in the simulator: CONTRIBUTING.md, "The iOS demo".
# In Debug, as Xcode does it.
# The options go to the app: ../apple/Options.swift. SIMULATOR names another simulator than the one
# that runs.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
build="$here/build"

xcodebuild -project "$here/P2PDemo.xcodeproj" -scheme P2PDemo -configuration Debug \
  -destination 'generic/platform=iOS Simulator' -derivedDataPath "$build/xcode" -quiet build \
  CODE_SIGNING_ALLOWED=NO

if [ "${1:-}" = "--build-only" ]; then exit; fi
simulator="${SIMULATOR:-booted}"
mkdir -p "$build/logs"
log="$build/logs/$(date +%Y%m%d-%H%M%S)-$$.log"
xcrun simctl install "$simulator" "$build/xcode/Build/Products/Debug-iphonesimulator/P2PDemo.app"
# The app in a simulator can write to the files of this Mac.
xcrun simctl launch --terminate-running-process "$simulator" com.novage.p2pml.sample.ios \
  -log "$log" "$@"
echo "Log: $log"
