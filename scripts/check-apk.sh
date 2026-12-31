#!/usr/bin/env bash
set -euo pipefail
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)
version=$(sed -n 's/^zerohead\.version=//p' mobile/gradle.properties)
build=$(sed -n 's/^zerohead\.build=//p' mobile/gradle.properties)
actual=$("$tools/aapt2" dump badging "$1" | sed -n "s/^package: name='\([^']*\)' versionCode='\([^']*\)' versionName='\([^']*\)'.*/\1 \2 \3/p")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$build" =~ ^[0-9]+$ && "$actual" == "app.zerohead.mobile $build $version" ]] || {
  echo "::error::Expected app.zerohead.mobile $build $version in $1" >&2
  exit 1
}
