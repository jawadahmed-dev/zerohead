#!/usr/bin/env bash
# Signs the Android app and lays it out as a release folder, with its checksum and signed statement.
# Only `.github/workflows/release-android.yml` runs it, in the one job that holds the keys.
#
#   scripts/release-android.sh <unsigned apk> <release folder>
#
# Needs VERSION, CERTIFICATE (the SHA-256 of the certificate the app must have), ANDROID_KEYSTORE (base64),
# ANDROID_KEYSTORE_PASSWORD, RELEASE_SIGNING_KEY and ANDROID_HOME.
set -euo pipefail
apk="${1:?usage: scripts/release-android.sh <unsigned apk> <release folder>}"
dist="${2:?usage: scripts/release-android.sh <unsigned apk> <release folder>}"
here="$(dirname "$0")"
umask 077
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
tools="$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"

[ "$("$tools/aapt2" dump badging "$apk" | sed -n "s/^package: name='\([^']*\)'.* versionName='\([^']*\)'.*/\1 \2/p")" = "app.zerohead.mobile $VERSION" ] ||
  { echo "::error::$apk is not app.zerohead.mobile $VERSION; nothing was signed" >&2; exit 1; }

file="$("$here/release-files.sh" android "$VERSION")"
out="$dist/releases/$VERSION"
mkdir -p "$out" "$dist/latest"
base64 -d <<<"$ANDROID_KEYSTORE" >"$work/keystore"
"$tools/zipalign" -P 16 4 "$apk" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$work/keystore" --ks-key-alias zerohead --ks-pass env:ANDROID_KEYSTORE_PASSWORD \
  --v4-signing-enabled false --out "$out/$file" "$work/aligned.apk"
"$tools/apksigner" verify --print-certs "$out/$file" | grep -q "certificate SHA-256 digest: $CERTIFICATE\$" ||
  { rm -f "$out/$file"; echo "::error::the app is not signed with its own key; nothing is published" >&2; exit 1; }

sum="$(sha256sum "$out/$file" | cut -d' ' -f1)"
printf '%s  %s\n' "$sum" "$file" >"$out/$file.sha256"
printf 'version=%s\nfile=%s\nsha256=%s\n' "$VERSION" "$file" "$sum" >"$dist/latest/android"
"$here/release-sign.sh" "$dist" android
