#!/bin/bash
# Sets where Package.swift gets the framework from.
#   swift-package.sh: makes build/swift-package, a copy of the package as a release has it, with the
#     framework as a zip file in it. tools/consumer-app-ios uses it before a release.
#   swift-package.sh <zip file> <address>: changes Package.swift itself. The framework then comes from
#     this address, with the checksum of the zip file. The commit of a release has this.
set -euo pipefail

cd "$(dirname "$0")/../.."

if [ $# = 2 ]; then
  package=.
  checksum="$(shasum -a 256 "$1" | cut -d ' ' -f 1)"
  source="url: \"$2\",
            checksum: \"$checksum\""
else
  package=build/swift-package
  zip=P2PMediaLoaderKotlin.xcframework.zip
  rm -rf "$package"
  mkdir -p "$package/swift"
  cp -R swift/Sources "$package/swift/"
  cp Package.swift "$package/"
  # With its links: the framework for macOS has some.
  (cd proxy/build/XCFrameworks/release && zip -qry - P2PMediaLoaderKotlin.xcframework) \
    > "$package/$zip"
  source="path: \"$zip\""
fi

# Whatever it was: a branch made from the tag of a release has an address.
target=".binaryTarget(
            name: \"P2PMediaLoaderKotlin\",
            $source)"
TARGET="$target" perl -0 -i -pe \
  's/\.binaryTarget\((?:[^()"]|"[^"]*")*\)/$ENV{TARGET}/ or die "Package.swift has no binaryTarget\n"' \
  "$package/Package.swift"
