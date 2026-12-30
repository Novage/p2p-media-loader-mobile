#!/bin/bash
# Changes the version of the library in gradle.properties and in the documents:
#   set-version.sh 1.2.0
# checkDocumentVersions finds a place that it does not know.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
new="$1"
if ! [[ "$new" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[a-z]+\.[0-9]+)?$ ]]; then
  echo "Not a version such as 1.2.0 or 1.2.0-beta.1: $new" >&2
  exit 1
fi
old="$("$here/version.sh")" old_minor="$("$here/version.sh" minor)"

cd "$here/../.."
sed -i.old "s/^VERSION_NAME=.*/VERSION_NAME=$new/" gradle.properties
rm gradle.properties.old
export old new old_minor new_minor="$("$here/version.sh" minor)"
perl -i -pe '
  s/(?<![\d.])\Q$ENV{old}\E(?![\d-]|\.\d)/$ENV{new}/g;
  s{docs/v\Q$ENV{old_minor}\E(?!\d)}{docs/v$ENV{new_minor}}g;
' README.md guides/*.md config/dokka/index.md \
  swift/Sources/P2PMediaLoader/P2PMediaLoader.docc/P2PMediaLoader.md
