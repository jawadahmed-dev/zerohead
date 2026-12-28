#!/usr/bin/env bash
# Opens the disk image of the desktop app (made by scripts/desktop-macos.sh) on a Mac with Apple
# Silicon, copies the app out as a person would, starts it, and removes it.
#
#   scripts/test-desktop-macos.sh <out folder>
#
# It checks the ad-hoc signatures, the microphone text and entitlement, that http://localhost is allowed,
# that the archive for the updater holds the same app, that a window comes, and that a data folder made
# before is the same afterwards, byte for byte.
#
# It makes that data folder at the real place (~/Library/Application Support/zerohead), so it refuses to
# run where one exists: it is for GitHub's runners. The app is copied to a temporary folder, and gets a
# test service name, a free port (never 4747) and folders of its own. Whatever the app set up is removed
# again through the program it carries, once that program can (`service uninstall --from-app`).
#
# With SCREENS=<folder>, a picture of the screen goes there.
set -euo pipefail

out="$(cd "${1:?usage: scripts/test-desktop-macos.sh <out folder>}" && pwd)"
[ "$(uname -s) $(uname -m)" = "Darwin arm64" ] || { echo "this test runs on a Mac with Apple Silicon" >&2; exit 2; }
data="$HOME/Library/Application Support/zerohead"
own="$HOME/Library/Application Support/app.zerohead.desktop"
[ ! -e "$data" ] && [ ! -e "$own" ] || { echo "zerohead is on this Mac: this test would touch it" >&2; exit 2; }

latest="$out/latest/desktop-macos-aarch64"
version="$(sed -n 's/^version=//p' "$latest")"
base="$out/releases/$version/zerohead-desktop-$version-macos-aarch64"
tmp="$(cd "$(mktemp -d)" && pwd -P)"
app="$tmp/zerohead.app"
pid=""
# The folder's files are ours: it did not exist.
cleanup() {
  [ -z "$pid" ] || kill "$pid" 2>/dev/null || true
  [ ! -d "$tmp/image" ] || hdiutil detach -quiet "$tmp/image" 2>/dev/null || true
  rm -rf "$tmp" "$data" "$own"
}
trap cleanup EXIT
pass() { echo "PASS $1"; }
die() {
  echo "FAIL $1"
  [ ! -f "$tmp/log" ] || sed 's/^/  | /' "$tmp/log"
  exit 1
}

mkdir -p "$data/companies/one/memory"
head -c 200000 /dev/urandom >"$data/instance.sqlite"
echo "a page" >"$data/companies/one/memory/page.md"
echo "not a program" >"$data/zerohead"
state() { (cd "$data" && find . -exec stat -f '%N %Sp %Su %Fm %z' {} + | sort && find . -type f -exec shasum -a 256 {} + | sort -k 2); }
state >"$tmp/before"

for name in dmg app.tar.gz; do
  [ "$(shasum -a 256 "$base.$name" | cut -d' ' -f1)" = "$(cut -d' ' -f1 "$base.$name.sha256")" ] || die "the checksum of the .$name"
done
mkdir "$tmp/image"
hdiutil attach -quiet -nobrowse -readonly -mountpoint "$tmp/image" "$base.dmg"
[ "$(readlink "$tmp/image/Applications")" = /Applications ] || die "the image has no Applications to drag to"
ditto "$tmp/image/zerohead.app" "$app"
mkdir "$tmp/archive"
tar -xzf "$base.app.tar.gz" -C "$tmp/archive"
diff -r "$tmp/image/zerohead.app" "$tmp/archive/zerohead.app" || die "the updater's archive holds another app"
hdiutil detach -quiet "$tmp/image"
rmdir "$tmp/image"
pass "the image holds the app, and the updater's archive the same one"

server="$app/Contents/Resources/zerohead"
codesign --verify --deep --strict "$app" || die "the app's signature"
codesign --verify --deep --strict "$tmp/archive/zerohead.app" || die "the signature of the app in the archive"
for signed in "$app" "$server"; do
  codesign -dv "$signed" 2>"$tmp/signature"
  grep -qx 'Signature=adhoc' "$tmp/signature" || die "$signed is not signed ad-hoc: $(cat "$tmp/signature")"
done
codesign -d --entitlements - --xml "$app" 2>/dev/null | grep -q 'com.apple.security.device.audio-input' || die "the microphone entitlement"
plist() { /usr/libexec/PlistBuddy -c "Print :$1" "$app/Contents/Info.plist"; }
[ -n "$(plist NSMicrophoneUsageDescription)" ] || die "the microphone text"
[ "$(plist NSAppTransportSecurity:NSAllowsLocalNetworking)" = true ] || die "http://localhost is not allowed"
[ "$(plist CFBundleIdentifier)" = app.zerohead.desktop ] || die "the identifier"
[ "$("$server" --version)" = "zerohead $version" ] || die "it does not carry zerohead $version"
pass "signed ad-hoc with zerohead $version inside, with its permissions"

port="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
[ "$port" != 4747 ] || port=47821
export ZEROHEAD_SERVICE_NAME="zerohead-desktoptest-$$" ZEROHEAD_SERVICE_RUNTIME=1 ZEROHEAD_PORT="$port"
export ZEROHEAD_HOME="$tmp/work/home" ZEROHEAD_INSTALL_DIR="$tmp/work/bin"
mkdir "$tmp/work"
"$app/Contents/MacOS/zerohead-desktop" >"$tmp/log" 2>&1 &
pid=$!
# Its windows, from the window server: that needs no permission.
cat >"$tmp/windows.swift" <<'SWIFT'
import CoreGraphics
let pid = Int(CommandLine.arguments[1])!
let list = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as? [[String: Any]] ?? []
let sizes = list.filter { $0[kCGWindowOwnerPID as String] as? Int == pid && $0[kCGWindowLayer as String] as? Int == 0 }
  .compactMap { $0[kCGWindowBounds as String] as? [String: Double] }
print(sizes.filter { $0["Width"]! > 300 && $0["Height"]! > 300 }.count)
SWIFT
swiftc -o "$tmp/windows" "$tmp/windows.swift"
for _ in $(seq 1 60); do
  kill -0 "$pid" 2>/dev/null || die "the app stopped"
  [ "$("$tmp/windows" "$pid")" = 0 ] || break
  sleep 1
done
[ "$("$tmp/windows" "$pid")" != 0 ] || die "no window came"
sleep 5
kill -0 "$pid" 2>/dev/null || die "the app did not stay"
[ -z "${SCREENS:-}" ] || { mkdir -p "$SCREENS" && screencapture -x "$SCREENS/macos.png" || true; }
pass "the app starts and shows its window"
kill "$pid"
wait "$pid" 2>/dev/null || true
pid=""

if "$server" service uninstall --help 2>/dev/null | grep -q -- --from-app; then
  "$server" service uninstall --from-app --json || die "the carried program did not remove the service"
  if launchctl print "gui/$(id -u)/app.zerohead.$ZEROHEAD_SERVICE_NAME" >/dev/null 2>&1; then die "the service is still there"; fi
  pass "the carried program removes what the app set up"
else
  echo "SKIP the carried program has no 'service uninstall --from-app' yet"
fi
rm -rf "$app"
state >"$tmp/after"
diff "$tmp/before" "$tmp/after" || die "the data folder changed"
pass "removed, and the data folder is as it was"
echo "All macOS desktop checks passed."
