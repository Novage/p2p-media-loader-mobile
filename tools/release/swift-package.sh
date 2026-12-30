#!/bin/bash
# Sets where Package.swift gets the framework from.
#   swift-package.sh <zip file> <address>: from this address, with the checksum of the zip file. The
#     commit of a release has this.
#   swift-package.sh <zip file>: makes build/swift-package, a copy of the package as a release has it,
#     but with the zip file in it. tools/consumer-app-ios uses it before a release.
set -euo pipefail

cd "$(dirname "$0")/../.."
zip="$1"

if [ $# = 2 ]; then
  package=.
  checksum="$(shasum -a 256 "$zip" | cut -d ' ' -f 1)"
  source="url: \"$2\",
            checksum: \"$checksum\""
else
  package=build/swift-package
  rm -rf "$package"
  mkdir -p "$package/swift"
  cp -R swift/Sources "$package/swift/"
  cp Package.swift "$package/"
  cp "$zip" "$package/P2PMediaLoaderKotlin.xcframework.zip"
  source='path: "P2PMediaLoaderKotlin.xcframework.zip"'
fi

# Whatever it was: a branch made from the tag of a release has an address.
target=".binaryTarget(
            name: \"P2PMediaLoaderKotlin\",
            $source)"
TARGET="$target" perl -0 -i -pe \
  's/\.binaryTarget\((?:[^()"]|"[^"]*")*\)/$ENV{TARGET}/ or die "Package.swift has no binaryTarget\n"' \
  "$package/Package.swift"
