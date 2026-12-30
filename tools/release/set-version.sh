#!/bin/bash
# Changes the version of the library in gradle.properties and in the documents:
#   set-version.sh 1.2.0
# It knows the places that checkDocumentVersions compares (build.gradle.kts).
set -euo pipefail

cd "$(dirname "$0")/../.."
export NEW="$1"
if ! [[ "$NEW" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[a-z]+\.[0-9]+)?$ ]]; then
  echo "Not a version such as 1.2.0 or 1.2.0-beta.1: $NEW" >&2
  exit 1
fi

perl -i -pe 's/^VERSION_NAME=.*/VERSION_NAME=$ENV{NEW}/' gradle.properties
MINOR="$(tools/release/version.sh minor)" perl -0777 -i -pe '
  s{(ua\.com\.novage:p2p-media-loader-[a-z0-9-]+:)[^"]+}{$1$ENV{NEW}}g;
  s{(p2p-media-loader-native/(?:blob|tree)/v)[^/#)]+}{$1$ENV{NEW}}g;
  s{(Version"[^`]*`)[^`]+}{$1$ENV{NEW}}g;
  s{(p2p-media-loader-native/docs/v)[^/#)]+}{$1$ENV{MINOR}}g;
' README.md guides/*.md config/dokka/index.md \
  swift/Sources/P2PMediaLoader/P2PMediaLoader.docc/P2PMediaLoader.md
