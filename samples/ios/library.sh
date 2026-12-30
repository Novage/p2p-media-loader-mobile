#!/bin/bash
# A build phase of the Xcode project, for the framework of the library: with `build`, Gradle makes it
# for the device that Xcode builds for; with `embed`, it puts it in the app.
set -euo pipefail

# Xcode does not have the environment of a terminal: CONTRIBUTING.md, "Build".
if ! command -v npm > /dev/null; then
  PATH="$("$SHELL" -lic 'printf "\n%s" "$PATH"' 2> /dev/null | tail -1)"
  export PATH
fi
studio="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
if [ -z "${JAVA_HOME:-}" ] && [ -d "$studio" ]; then export JAVA_HOME="$studio"; fi

cd "$SRCROOT/../.."
if [ "$1" = build ]; then
  # Such as IosArm64.
  target="$(tr '[:lower:]' '[:upper:]' <<< "${KOTLIN_TARGET:0:1}")${KOTLIN_TARGET:1}"
  ./gradlew --quiet ":proxy:linkReleaseFramework$target"
else
  # The library has only a release framework, also for a debug build of the app.
  CONFIGURATION=Release ./gradlew --quiet :proxy:embedAndSignAppleFrameworkForXcode
fi
