#!/bin/bash
# Publishes the Swift package: makes the tag, and the release on GitHub with the files.
#   github.sh <zip file of the framework> <more files for the release>...
# It can run again after a failure, and continues where it stopped.
set -euo pipefail

cd "$(dirname "$0")/../.."
version="$(tools/release/version.sh)"
tag="v$version"
zip="$1"
address="https://github.com/$GITHUB_REPOSITORY/releases/download/$tag/$(basename "$zip")"

# The commit of the tag is not on a branch: there, Package.swift keeps the path for work on the library.
tools/release/swift-package.sh "$zip" "$address"
git add Package.swift
tree="$(git write-tree)"
existing="$(git ls-remote origin "refs/tags/$tag")"
if [ -n "$existing" ]; then
  git fetch --quiet --depth 1 origin "refs/tags/$tag:refs/tags/$tag"
  if [ "$(git rev-parse "$tag^{tree}")" != "$tree" ]; then
    echo "The tag $tag exists, with other content. A tag never changes: use a new version." >&2
    exit 1
  fi
else
  commit="$(git commit-tree "$tree" -p HEAD -m "Release $version")"
  git push --quiet origin "$commit:refs/tags/$tag"
fi

# A hyphen makes it a beta. A patch of an old version is not the latest.
prerelease=true latest=false
if [[ "$version" != *-* ]]; then
  prerelease=false
  highest="$({
    echo "$tag"
    gh release list --exclude-drafts --exclude-pre-releases --limit 1000 --json tagName -q '.[].tagName'
  } | sort -V | tail -1)"
  if [ "$highest" = "$tag" ]; then latest=true; fi
fi

# Public only when all the files are there.
draft="$(gh release list --limit 1000 --json tagName,isDraft \
  -q ".[] | select(.tagName == \"$tag\") | .isDraft")"
if [ -z "$draft" ]; then
  tools/release/notes.sh |
    gh release create "$tag" --verify-tag --draft --title "$version" --notes-file -
fi
if [ -z "$draft" ]; then
  echo "Trial B: the attempt that makes the draft fails on purpose" >&2
  exit 1
fi
if [ "$draft" != false ]; then
  gh release upload "$tag" --clobber "$@"
  gh release edit "$tag" --draft=false --prerelease="$prerelease" --latest="$latest"
fi

# As an app gets it.
published="$(curl -fsSL --retry 5 --retry-all-errors "$address" | shasum -a 256 | cut -d ' ' -f 1)"
if ! grep -q "checksum: \"$published\"" Package.swift; then
  echo "$address is not the file of Package.swift" >&2
  exit 1
fi
