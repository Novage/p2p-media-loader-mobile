#!/bin/sh
# Compiles the layer in Swift as a module, then the test program with it, and runs it.
# `:proxy:swiftTest` calls it. Only with swiftc, so that it also works without Xcode.
set -eu
framework="$1" output="$2" macos="$3"
here="$(cd "$(dirname "$0")" && pwd)"
header="$framework/P2PMediaLoaderKotlin.framework/Headers/P2PMediaLoaderKotlin.h"

# The types of other libraries come with a declaration that has no @InternalP2pmlApi.
if grep -m 1 -E 'Ktor|Kotlinx' "$header"; then exit 1; fi

mkdir -p "$output"
swift() {
  swiftc -swift-version 6 -warnings-as-errors -parse-as-library \
    -target "arm64-apple-macos$macos" -F "$framework" "$@"
}
swift -enable-testing -module-name P2PMediaLoader -emit-library -static \
  -emit-module -emit-module-path "$output/P2PMediaLoader.swiftmodule" \
  -emit-symbol-graph -emit-symbol-graph-dir "$output" \
  -o "$output/libP2PMediaLoader.a" "$here"/Sources/P2PMediaLoader/*.swift
# The mode of a new app in Xcode. The app ends when a closure of the main actor runs on another
# thread.
swift -default-isolation MainActor -I "$output" -L "$output" -lP2PMediaLoader \
  -framework P2PMediaLoaderKotlin -Xlinker -rpath -Xlinker "$framework" \
  -o "$output/LayerTest" "$here"/Tests/*.swift
"$output/LayerTest" "$header" "$output/P2PMediaLoader.symbols.json"
