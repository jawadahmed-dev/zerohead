#!/usr/bin/env bash
# Writes the release on GitHub: the notes, how to install, and tables of the published files with their
# checksums. Only `.github/workflows/release.yml` runs it.
#
#   scripts/release-github.sh <version> <notes file>
#
# A file is listed when its checksum is given (what scripts/release-upload.sh said was published):
# SHA256_LINUX, SHA256_MACOS and SHA256_WINDOWS for the server's archives, SHA256_DESKTOP_WINDOWS,
# SHA256_DESKTOP_MACOS, SHA256_DESKTOP_DEB, SHA256_DESKTOP_RPM and SHA256_DESKTOP_APPIMAGE for the desktop
# app. One with none is left out, unless the release lists it already. Run again when another is
# published, it writes the release again with that one added. A release that lists every file given
# is left as it is, so words edited by hand on GitHub stay. Needs `gh`, GH_TOKEN and
# GITHUB_REPOSITORY.
set -euo pipefail

version="${1:?usage: scripts/release-github.sh <version> <notes file>}"
notes="${2:?usage: scripts/release-github.sh <version> <notes file>}"
tag="v$version"
base="https://zerohead.app/download/releases/$version"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

exists=0
: >"$work/body"
if gh release view "$tag" --repo "$GITHUB_REPOSITORY" --json body --jq .body >"$work/body" 2>/dev/null; then exists=1; fi

archives=() desktop=() given=0 missing=0 new=0
row() { # row <file> <sha256, or empty when not published>; sets line, empty when it is in no release
  line="$(grep -F "| [$1]($base/$1) |" "$work/body" | head -n 1 | tr -d '\r' || true)"
  [ -n "$2" ] || return 0
  given=1
  [ -n "$line" ] || new=1
  line="| [$1]($base/$1) | \`$2\` |"
}
add_archive() { row "$@"; if [ -n "$line" ]; then archives+=("$line"); else missing=1; fi; }
add_desktop() { row "$@"; [ -z "$line" ] || desktop+=("$line"); }
add_archive "zerohead-$version-linux-x86_64.tar.gz" "${SHA256_LINUX:-}"
add_archive "zerohead-$version-macos-aarch64.tar.gz" "${SHA256_MACOS:-}"
add_archive "zerohead-$version-windows-x86_64.zip" "${SHA256_WINDOWS:-}"
add_desktop "zerohead-desktop-$version-windows-x86_64-setup.exe" "${SHA256_DESKTOP_WINDOWS:-}"
add_desktop "zerohead-desktop-$version-macos-aarch64.dmg" "${SHA256_DESKTOP_MACOS:-}"
add_desktop "zerohead-desktop-$version-linux-x86_64.deb" "${SHA256_DESKTOP_DEB:-}"
add_desktop "zerohead-desktop-$version-linux-x86_64.rpm" "${SHA256_DESKTOP_RPM:-}"
add_desktop "zerohead-desktop-$version-linux-x86_64.AppImage" "${SHA256_DESKTOP_APPIMAGE:-}"
[ "$given" -eq 1 ] || { echo "::error::nothing of $version was published" >&2; exit 1; }
if [ "$exists" -eq 1 ] && [ "$new" -eq 0 ]; then
  echo "The release $tag lists every published file already."
  exit 0
fi

{
  cat "$notes"
  printf '\n'
  if [ ${#desktop[@]} -gt 0 ]; then
    printf 'The desktop app, for Windows, macOS (Apple Silicon) and Linux:\n\n| Download | SHA-256 |\n|---|---|\n'
    printf '%s\n' "${desktop[@]}"
    printf '\n'
  fi
  printf 'Install or update on Linux or macOS (Apple Silicon):\n\n```sh\ncurl -fsSL https://zerohead.app/install.sh | sh\n```\n\n'
  printf 'Install or update on Windows, in PowerShell:\n\n```powershell\nirm https://zerohead.app/install.ps1 | iex\n```\n\n'
  [ "$missing" -eq 0 ] || printf 'Each platform is listed here once it is published.\n\n'
  if [ ${#archives[@]} -gt 0 ]; then
    printf '| Archive | SHA-256 |\n|---|---|\n'
    printf '%s\n' "${archives[@]}"
  fi
} >"$work/notes.md"

if [ "$exists" -eq 1 ]; then
  gh release edit "$tag" --repo "$GITHUB_REPOSITORY" --notes-file "$work/notes.md"
  echo "Added what was missing to the release $tag."
else
  gh release create "$tag" --repo "$GITHUB_REPOSITORY" --verify-tag \
    --title "zerohead $version" --notes-file "$work/notes.md"
fi
