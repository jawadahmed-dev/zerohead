#!/bin/sh
# Prints the names of the files one platform of a release has, one on a line, in the order its latest/
# file names them. release-sign.sh and release-upload.sh ask it, so both know the same names.
#
#   scripts/release-files.sh <platform> <version>
#
# linux-x86_64, macos-aarch64 and windows-x86_64 are the server's archives. With desktop- before them
# they are the desktop app's files, whose version is that of the server inside (plan/55 §13).
set -eu
platform="${1:?usage: scripts/release-files.sh <platform> <version>}"
version="${2:?usage: scripts/release-files.sh <platform> <version>}"
desktop="zerohead-desktop-$version"
case "$platform" in
  linux-x86_64 | macos-aarch64) echo "zerohead-$version-$platform.tar.gz" ;;
  windows-x86_64) echo "zerohead-$version-$platform.zip" ;;
  desktop-windows-x86_64) echo "$desktop-windows-x86_64-setup.exe" ;;
  # The disk image is for people, the archive for the app's updater.
  desktop-macos-aarch64) printf '%s\n' "$desktop-macos-aarch64.dmg" "$desktop-macos-aarch64.app.tar.gz" ;;
  desktop-linux-x86_64) printf '%s\n' "$desktop-linux-x86_64.deb" "$desktop-linux-x86_64.rpm" "$desktop-linux-x86_64.AppImage" ;;
  # The phone app has a version of its own (.github/workflows/release-android.yml).
  android) echo "zerohead-android-$version.apk" ;;
  *) echo "zerohead has no release for '$platform'" >&2; exit 1 ;;
esac
