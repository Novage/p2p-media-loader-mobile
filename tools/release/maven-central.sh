#!/bin/bash
# Publishes the library to Maven Central, and waits until it is published. It can run again after a
# failure: it uploads nothing when the version is there already or on its way.
# It takes the token and the signing key from the environment, as Gradle does. The CENTRAL_ variables
# are for a test with a false server.
set -euo pipefail

cd "$(dirname "$0")/../.."
version="$(tools/release/version.sh)"
# The name that the Gradle plugin gives the upload.
name="ua.com.novage-$version"
api="${CENTRAL_API:-https://central.sonatype.com/api/v1/publisher}"

# The state of the version there: published, moving, or none. A failed upload counts as none.
state() {
  local token states
  token="$(printf '%s:%s' "$ORG_GRADLE_PROJECT_mavenCentralUsername" \
    "$ORG_GRADLE_PROJECT_mavenCentralPassword" | base64 | tr -d '\n')"
  # The filter also finds longer names: 1.0.0 is a part of 1.0.0-beta.1.
  states="$(curl -fsS --retry 5 --retry-all-errors --max-time 60 -K - \
    "$api/deployments?namespace=ua.com.novage&deploymentName=$name&size=100" \
    <<< "header = \"Authorization: Bearer $token\"" |
    jq -r --arg name "$name" \
      '.deployments[] | select(.deploymentName == $name) | .deploymentState')" ||
    return 1 # Not "none", which would upload it a second time.
  case "$states" in
    *PUBLISHED*) echo published ;;
    *PENDING* | *VALIDAT* | *PUBLISHING*) echo moving ;;
    *) echo none ;;
  esac
}

now="$(state)"
echo "$name on Maven Central: $now"
# Names the commit of the version. Without it, a new run after a correction would find the version of the
# old commit there, and make the tag from the new one.
ref="refs/releases/$version"
if [ "$now" = none ]; then
  git push --quiet --force origin "HEAD:$ref"
  # Without the configuration cache, which would keep the key on the disk.
  ./gradlew publishAndReleaseToMavenCentral -PandroidOnly --no-configuration-cache --console=plain
  # A new upload is not in the list at once.
  for _ in {1..20}; do
    now="$(state)"
    if [ "$now" != none ]; then break; fi
    sleep "${CENTRAL_INTERVAL:-15}"
  done
else
  commit="$(git ls-remote origin "$ref" | cut -f 1)"
  if [ "$commit" != "$(git rev-parse HEAD)" ]; then
    echo "It is from another commit, ${commit:-not known}: use a new version" >&2
    exit 1
  fi
fi

# Most often some minutes.
end=$((SECONDS + ${CENTRAL_TIMEOUT:-3600}))
while [ "$now" = moving ]; do
  if [ $SECONDS -ge $end ]; then
    echo "Still not published. Look at https://central.sonatype.com/publishing/deployments" >&2
    exit 1
  fi
  sleep "${CENTRAL_INTERVAL:-15}"
  now="$(state)"
done
if [ "$now" != published ]; then
  echo "Maven Central refused it: https://central.sonatype.com/publishing/deployments" >&2
  exit 1
fi
echo "Published"
