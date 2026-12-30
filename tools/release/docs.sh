#!/bin/bash
# Puts the API reference of this version on the branch gh-pages, which keeps the one of each minor
# version. GitHub Pages shows this branch.
#   docs.sh <folder of the site, with the reference in docs/vX.Y>
# It can run again after a failure.
set -euo pipefail

cd "$(dirname "$0")/../.."
folder="docs/v$(tools/release/version.sh minor)"
reference="$(cd "$1/$folder" && pwd)"
site="$PWD/build/gh-pages"

git worktree remove --force "$site" 2> /dev/null || true
existing="$(git ls-remote origin refs/heads/gh-pages)"
if [ -n "$existing" ]; then
  git fetch --quiet --depth 1 origin refs/heads/gh-pages
  git worktree add --quiet --detach "$site" FETCH_HEAD
else
  git worktree add --quiet --detach "$site"
  git -C "$site" switch --quiet --orphan gh-pages
fi

rm -rf "${site:?}/$folder"
mkdir -p "$site/$folder"
cp -R "$reference/." "$site/$folder/"
# The first page leads to the highest version, which a patch of an old one is not.
latest="$(cd "$site/docs" && printf '%s\n' v* | sort -V | tail -1)"
cat > "$site/index.html" <<HTML
<!doctype html>
<meta charset="utf-8" />
<title>P2P Media Loader Native</title>
<meta http-equiv="refresh" content="0; url=docs/$latest/" />
<a href="docs/$latest/">The API reference of $latest</a>
HTML

git -C "$site" add --all
if ! git -C "$site" diff --cached --quiet; then
  git -C "$site" commit --quiet --message "The API reference of $(tools/release/version.sh)"
  git push --quiet origin "$(git -C "$site" rev-parse HEAD):refs/heads/gh-pages"
fi
git worktree remove --force "$site"
