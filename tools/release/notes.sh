#!/bin/bash
# Prints the section of CHANGELOG.md for the version of the library. Fails without one.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
version="$("$here/version.sh")"
notes="$(awk -v title="## $version" '/^## /{on = $0 == title; next} on' "$here/../../CHANGELOG.md")"
if [ -z "$notes" ]; then
  echo "CHANGELOG.md has no section \"## $version\"" >&2
  exit 1
fi
echo "$notes"
