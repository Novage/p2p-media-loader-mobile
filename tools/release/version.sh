#!/bin/bash
# Prints the version of the library. With `minor`, only its first two numbers: the name of its folder
# in the documentation.
set -euo pipefail

version="$(sed -n 's/^VERSION_NAME=//p' "$(dirname "$0")/../../gradle.properties")"
if [ "${1:-}" = minor ]; then version="$(cut -d . -f 1,2 <<< "$version")"; fi
echo "$version"
