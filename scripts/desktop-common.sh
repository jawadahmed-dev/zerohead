#!/usr/bin/env bash
# bash scripts/desktop-common.sh <system> <server release directory> <output directory>
set -euo pipefail
system=$1
version=$(sed -n 's/^version = "\([0-9.]*\)"$/\1/p' Cargo.toml)
test -n "$version" && test "${VERSION:-$version}" = "$version" || exit 1
prefix=zerohead-desktop-$version-$system
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$3/latest" "$3/releases/$version"
out=$(cd "$3" && pwd)
release=$out/releases/$version
latest=$2/latest/$system
field() { sed -n "s/^$1=//p" "$latest" | tr -d '\r'; }
sha() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }
test "$(field version)" = "$version"
archive=$2/releases/$version/$(field file)
test "$(sha "$archive")" = "$(field sha256)"
ext=''
case "$system" in
  windows-x86_64)
    ext=.exe
    export RUSTFLAGS='-C target-feature=+crt-static'
    "$(cygpath -u "$SYSTEMROOT")/System32/tar.exe" -xf "$(cygpath -w "$archive")" -C "$(cygpath -w "$stage")" ;;
  linux-x86_64|macos-aarch64) tar -xzf "$archive" -C "$stage" ;;
  *) exit 2 ;;
esac
target=$(rustc -vV | sed -n 's/^host: //p' | tr -d '\r')
ZEROHEAD_BUILD_PAGE=1 cargo build --locked --release --target "$target" -p zerohead-presence -p zerohead-page -p zerohead-update --bins
helpers=mobile/desktopApp/helpers/common
mkdir -p "$helpers"
cp "$stage/zerohead-$version-$system/zerohead$ext" "$helpers/"
for name in zerohead-presence zerohead-page zerohead-app-update; do
  cp "target/$target/release/$name$ext" "$helpers/"
  if [ -n "$ext" ]; then scripts/check-windows-imports.sh "$helpers/$name$ext"; fi
done
chmod 755 "$helpers"/zerohead*
test "$("$helpers/zerohead$ext" --version | tr -d '\r')" = "zerohead $version"
(cd mobile && ./gradlew --no-daemon -PdesktopShipping=true :desktopApp:createDistributable)
images=mobile/desktopApp/build/compose/binaries/main/app
# A release talks to the real Connect only.
for jar in $(find "$images" -name 'desktopApp*.jar' | tr ' ' '?'); do
  # grep reads to the end: with -q it can end unzip early, and pipefail then hides what was found.
  # shellcheck disable=SC2086
  if unzip -l $jar | grep test-connect >&2; then echo 'made for a test' >&2; exit 1; fi
done
bash scripts/desktop-archive.sh "$(ls -d "$images"/zerohead*)"
bundle=mobile/desktopApp/bundle
# shellcheck source=/dev/null
source "scripts/desktop-${system%%-*}.sh"
index=$out/latest/desktop-$system
printf 'version=%s\napp_version=%s\n' "$version" "$version" > "$index"
bash scripts/release-files.sh "desktop-$system" "$version" > "$stage/list"
while read -r file; do
  size=$(wc -c < "$release/$file")
  echo "$file: $size bytes" | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
  # The owner's limit (plan 61 §7). The updater of an app that is installed takes more (crates/update).
  test "$size" -lt 250000000
  sum=$(sha "$release/$file")
  echo "$sum  $file" > "$release/$file.sha256"
  printf 'file=%s\nsha256=%s\n' "$file" "$sum" >> "$index"
done < "$stage/list"
test -s "$release/$prefix${primary}.sha256"
