#!/usr/bin/env bash
# Builds the desktop app for macOS on Apple Silicon, on a Mac, into a folder you name: a disk image, and
# the same app as an archive for its updater. It uploads nothing.
#
#   scripts/release-macos.sh <server folder> && scripts/desktop-macos.sh <server folder> <out folder>
#
# scripts/desktop-common.sh says how the out folder is laid out. The signature is ad-hoc, for the app
# and for the server program inside it: it is not from an Apple Developer account, so macOS refuses the
# first opening until the person allows it (plan/54 §11). Needs macOS on Apple Silicon and Rust.
set -euo pipefail

server_dir="$(cd "${1:?usage: scripts/desktop-macos.sh <server folder> <out folder>}" && pwd)"
mkdir -p "${2:?usage: scripts/desktop-macos.sh <server folder> <out folder>}"
out="$(cd "$2" && pwd)"
# shellcheck source=scripts/desktop-common.sh
. "$(dirname "$0")/desktop-common.sh"
target=aarch64-apple-darwin
[ "$(uname -s) $(uname -m)" = "Darwin arm64" ] || { echo "build the macOS app on a Mac with Apple Silicon" >&2; exit 1; }

get_tauri_cli "$target"
carry_server "$server_dir" macos-aarch64 zerohead
# Tauri signs the app, not programs among its resources. This is the copy: the server's own archive
# keeps the file its signed statement names. Not the hardened runtime, which would take DYLD_ settings
# away from the agents' tools; notarization will need it.
codesign --force --sign - --identifier app.zerohead.server "$server"
build_app "$target" app,dmg

app="$bundles/macos/zerohead.app"
codesign --verify --deep --strict "$app"
codesign --verify --strict "$app/Contents/Resources/zerohead"
cmp "$app/Contents/Resources/zerohead" "$server"

releases="$out/releases/$version"
mkdir -p "$releases"
cp "$(only "$bundles/dmg/*.dmg")" "$releases/$prefix-macos-aarch64.dmg"
# What Tauri's updater reads on a Mac: the app in one folder. COPYFILE_DISABLE keeps ._ files out.
COPYFILE_DISABLE=1 tar --no-xattrs -czf "$releases/$prefix-macos-aarch64.app.tar.gz" -C "$bundles/macos" zerohead.app
finish "$out" macos-aarch64 macos-aarch64.dmg macos-aarch64.app.tar.gz
