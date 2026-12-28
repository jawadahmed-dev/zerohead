#!/usr/bin/env bash
# What scripts/desktop-linux.sh, desktop-macos.sh and desktop-windows.sh share. They source it; it
# does nothing by itself.
#
# Each of them takes a release folder of the server for its system (scripts/release-*.sh made it, and
# it is only read) and an out folder, and lays the out folder out as the download bucket is:
#
#   <out>/releases/<version>/zerohead-desktop-<version>-<name>(.sha256)
#   <out>/latest/desktop-<system>        version=, app_version=, then file= and sha256= for each file
#
# <version> is zerohead's, the one of the server program inside. app_version is the app's own (plan/54
# §8), which its updater compares.
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
version="$(sed -n 's/^version = "\(.*\)"$/\1/p' Cargo.toml | head -n 1)"
app_version="$(sed -n 's/^version = "\(.*\)"$/\1/p' desktop/Cargo.toml | head -n 1)"
[ -n "$version" ] && [ -n "$app_version" ] || { echo "no version in Cargo.toml or desktop/Cargo.toml" >&2; exit 1; }
prefix="zerohead-desktop-$version"
stage="$(mktemp -d)"
# Tauri's command rewrites desktop/Cargo.toml while it builds: it is put back however this ends.
cp desktop/Cargo.toml "$stage/Cargo.toml"
trap 'cmp -s "$stage/Cargo.toml" desktop/Cargo.toml || cp "$stage/Cargo.toml" desktop/Cargo.toml; rm -rf "$stage"' EXIT

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }
field() { sed -n "s/^$2=//p" "$1" | tr -d '\r'; }

# Tauri's own command, as its release publishes it, checked against the hash below. To change it, also
# compare desktop/bundle/windows/installer.nsi with the new template.
tauri_cli_version=2.13.1
get_tauri_cli() { # get_tauri_cli <target>; sets tauri_cli
  local target="$1" sum file url
  case "$target" in
    x86_64-unknown-linux-gnu) sum=a7ce5f42f83c7c6d943b64497969a36d496ca7a10f5be1c4e231e4c29684a245 file="cargo-tauri-$target.tgz" ;;
    aarch64-apple-darwin) sum=226c0e0983c7f94df459997f673a8a118c63771b0175f6acf5a21b9307f2f468 file="cargo-tauri-$target.zip" ;;
    x86_64-pc-windows-msvc) sum=b4ecddd30c3150e0c9ca829a2b65d8c56e03adfb94bb9bb2437cafb2c0b32f3c file="cargo-tauri-$target.zip" ;;
    *) echo "no Tauri command for $target" >&2; exit 1 ;;
  esac
  url="https://github.com/tauri-apps/tauri/releases/download/tauri-cli-v$tauri_cli_version/$file"
  echo "== Tauri's command, $tauri_cli_version"
  mkdir "$stage/cli"
  curl -fsSL --retry 5 --retry-all-errors -o "$stage/cli/$file" "$url"
  [ "$(sha256 "$stage/cli/$file")" = "$sum" ] || { echo "$url is not the file it was" >&2; exit 1; }
  unpack "$stage/cli/$file" "$stage/cli"
  tauri_cli="$stage/cli/cargo-tauri"
  [ -f "$tauri_cli" ] || tauri_cli="$tauri_cli.exe"
  chmod +x "$tauri_cli"
}

unpack() { # unpack <archive> <folder>
  case "$(uname -s)" in
    # Windows' own tar reads a .zip; the one of Git Bash does not.
    MINGW* | MSYS*) "$(cygpath -u "${SYSTEMROOT:-C:\\Windows}")/System32/tar.exe" -xf "$(cygpath -w "$1")" -C "$(cygpath -w "$2")" ;;
    *) case "$1" in *.zip) unzip -q "$1" -d "$2" ;; *) tar --no-same-owner -xzf "$1" -C "$2" ;; esac ;;
  esac
}

# Puts the server program of the release folder in desktop/bundle/server/, which
# desktop/tauri.bundle.conf.json carries in the app.
carry_server() { # carry_server <server release folder> <platform> <program>; sets server
  local latest="$1/latest/$2" file sum archive name="zerohead-$version-$2"
  [ -f "$latest" ] || { echo "$1 has no latest/$2: build the server first (scripts/release-*.sh)" >&2; exit 1; }
  [ "$(field "$latest" version)" = "$version" ] || { echo "the server in $1 is $(field "$latest" version), not $version" >&2; exit 1; }
  file="$(field "$latest" file)" sum="$(field "$latest" sha256)"
  archive="$1/releases/$version/$file"
  [ "$(sha256 "$archive")" = "$sum" ] || { echo "$archive is not what latest/$2 names" >&2; exit 1; }
  mkdir "$stage/server"
  unpack "$archive" "$stage/server"
  rm -rf desktop/bundle/server
  mkdir -p desktop/bundle/server
  server="desktop/bundle/server/$3"
  cp "$stage/server/$name/$3" "$server"
  chmod 755 "$server"
  [ "$("$server" --version | tr -d '\r')" = "zerohead $version" ] || { echo "the carried $3 is not zerohead $version" >&2; exit 1; }
}

# build_app <target> <bundles>: the app and its installers, under desktop/target/<target>/release/bundle.
# ZEROHEAD_DESKTOP_UPDATE_KEY (the public key of the app's updater) is read by the app's own build.
build_app() {
  echo "== the app $app_version with zerohead $version inside ($2)"
  [ -n "${ZEROHEAD_DESKTOP_UPDATE_KEY:-}" ] || echo "ZEROHEAD_DESKTOP_UPDATE_KEY is not set: this app cannot update itself."
  bundles="desktop/target/$1/release/bundle"
  rm -rf "$bundles"
  # No signing key here: the updater's signatures are made in a job of their own (release.yml).
  (cd desktop && env -u TAURI_SIGNING_PRIVATE_KEY -u TAURI_SIGNING_PRIVATE_KEY_PASSWORD \
    CI=true "$tauri_cli" tauri build --ci --target "$1" --bundles "$2" --config tauri.bundle.conf.json -- --locked)
}

only() { # only <glob>: the one file it names
  local found
  # shellcheck disable=SC2206 # the glob is meant to expand
  found=($1)
  [ ${#found[@]} -eq 1 ] && [ -e "${found[0]}" ] || { echo "expected one file for $1, not: ${found[*]}" >&2; exit 1; }
  echo "${found[0]}"
}

# finish <out folder> <system> <name>...: checksums and latest/desktop-<system>, for files put in
# releases/ already.
finish() {
  local out="$1" system="$2" name file sum
  shift 2
  mkdir -p "$out/latest"
  printf 'version=%s\napp_version=%s\n' "$version" "$app_version" >"$stage/latest"
  for name in "$@"; do
    file="$prefix-$name"
    sum="$(sha256 "$out/releases/$version/$file")"
    echo "$sum  $file" >"$out/releases/$version/$file.sha256"
    printf 'file=%s\nsha256=%s\n' "$file" "$sum" >>"$stage/latest"
  done
  cp "$stage/latest" "$out/latest/desktop-$system"
  echo "== done"
  ls -l "$out/releases/$version" "$out/latest"
}
