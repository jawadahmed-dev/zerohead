#!/usr/bin/env bash
# Builds the desktop app for Linux x86_64 (.deb, .rpm and AppImage) into a folder you name. It uploads
# nothing.
#
#   scripts/release-linux.sh <server folder> && scripts/desktop-linux.sh <server folder> <out folder>
#
# scripts/desktop-common.sh says how the out folder is laid out. The app needs at least the glibc and
# the WebKitGTK it was built with, so build it on the oldest system it must run on: Ubuntu 22.04, which
# also covers Debian 12. Needs Rust, curl, and (Ubuntu's names) libwebkit2gtk-4.1-dev libgtk-3-dev
# libayatana-appindicator3-dev librsvg2-dev patchelf file xdg-utils squashfs-tools, and for the AppImage's sound and
# video gstreamer1.0-plugins-base, -good, -bad and gstreamer1.0-libav.
set -euo pipefail

server_dir="$(cd "${1:?usage: scripts/desktop-linux.sh <server folder> <out folder>}" && pwd)"
mkdir -p "${2:?usage: scripts/desktop-linux.sh <server folder> <out folder>}"
out="$(cd "$2" && pwd)"
# shellcheck source=scripts/desktop-common.sh
. "$(dirname "$0")/desktop-common.sh"
target=x86_64-unknown-linux-gnu

get_tauri_cli "$target"
carry_server "$server_dir" linux-x86_64 zerohead
# The tools that make the AppImage are AppImages themselves, and need no FUSE this way.
export APPIMAGE_EXTRACT_AND_RUN=1
build_app "$target" deb,rpm,appimage

releases="$out/releases/$version"
mkdir -p "$releases"
cp "$(only "$bundles/deb/*.deb")" "$releases/$prefix-linux-x86_64.deb"
cp "$(only "$bundles/rpm/*.rpm")" "$releases/$prefix-linux-x86_64.rpm"

# The tool that fills the AppImage takes the server program for a library and rewrites it, after which
# it crashes. So the program is put back as it was, and the image is packed again behind the same start.
built="$(only "$bundles/appimage/*.AppImage")"
appimage="$releases/$prefix-linux-x86_64.AppImage"
offset="$("$built" --appimage-offset)"
unsquashfs -no-progress -o "$offset" -d "$stage/appimage" "$built" >/dev/null
cp "$server" "$stage/appimage/usr/lib/zerohead/zerohead"
head -c "$offset" "$built" >"$appimage"
mksquashfs "$stage/appimage" "$stage/image" -root-owned -noappend -no-progress -comp zstd >/dev/null
cat "$stage/image" >>"$appimage"
chmod 755 "$appimage"
rm -rf "$stage/appimage" "$stage/image"
unsquashfs -no-progress -o "$offset" -d "$stage/appimage" "$appimage" usr/lib/zerohead/zerohead >/dev/null
cmp "$stage/appimage/usr/lib/zerohead/zerohead" "$server"

# The .deb must carry the server program unchanged, and nothing under a home folder.
dpkg-deb -x "$releases/$prefix-linux-x86_64.deb" "$stage/deb"
cmp "$stage/deb/usr/lib/zerohead/zerohead" "$server"
[ -x "$stage/deb/usr/lib/zerohead/zerohead" ] && [ -x "$stage/deb/usr/bin/zerohead-desktop" ] ||
  { echo "the .deb's programs cannot be run" >&2; exit 1; }
[ -z "$(find "$stage/deb" -mindepth 1 -maxdepth 1 ! -name usr)" ] || { echo "the .deb writes outside /usr" >&2; exit 1; }
finish "$out" linux-x86_64 linux-x86_64.deb linux-x86_64.rpm linux-x86_64.AppImage
