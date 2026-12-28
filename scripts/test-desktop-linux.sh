#!/usr/bin/env bash
# Installs, starts and removes the Linux desktop app (made by scripts/desktop-linux.sh) in clean
# containers of the systems it must run on. Needs docker.
#
#   scripts/test-desktop-linux.sh <out folder> [<image>=<deb|rpm|appimage>...]
#
# In each container, a user has a zerohead data folder already. The package is installed as the system's
# own tool does it, its files are checked, the app is started on a virtual screen until its window and
# its page are there, and the package is removed again. The data folder must be the same afterwards,
# byte for byte. The AppImage runs where WebKitGTK is not installed, to show that it carries it.
#
# The app is given a test service name, a free port and folders of its own (never 4747). A container has
# no user service manager, so this shows the window and not a working service.
#
#   scripts/test-desktop-linux.sh --runner <out folder>
#
# This one is for GitHub's runner, which has a user service manager: it installs the .deb there, and the
# app has to set up its service and sign itself in (scripts/test-desktop-signed-in.mjs asks the server).
# It refuses to run where zerohead is. Needs sudo, xvfb, dbus and Node 22 or newer.
#
# With SCREENS=<folder>, a picture of each window goes there.
set -euo pipefail

if [ "${1:-}" = --runner ]; then
  out="$(cd "${2:?usage: scripts/test-desktop-linux.sh --runner <out folder>}" && pwd)"
  own="$HOME/.local/share/app.zerohead.desktop"
  for there in "$HOME/.local/share/zerohead" "$HOME/.local/bin/zerohead" "$own" /usr/bin/zerohead-desktop; do
    [ ! -e "$there" ] || { echo "$there is on this computer: this test would touch it" >&2; exit 2; }
  done
  version="$(sed -n 's/^version=//p' "$out/latest/desktop-linux-x86_64")"
  tmp="$(mktemp -d)"
  export XDG_RUNTIME_DIR="/run/user/$(id -u)" DISPLAY=:97
  export ZEROHEAD_SERVICE_NAME="zerohead-desktoptest-$$" ZEROHEAD_SERVICE_RUNTIME=1 ZEROHEAD_PORT=47821
  export ZEROHEAD_HOME="$tmp/home" ZEROHEAD_INSTALL_DIR="$tmp/bin"
  server=/usr/lib/zerohead/zerohead
  cleanup() {
    pkill -x zerohead-deskto || true
    [ ! -x "$server" ] || "$server" service uninstall --from-app --json >/dev/null 2>&1 || true
    sudo apt-get remove -y -qq zerohead >/dev/null 2>&1 || true
    kill "$(cat "$tmp/xvfb" 2>/dev/null)" 2>/dev/null || true
    rm -rf "$tmp" "$own" "$HOME/.config/autostart/zerohead.desktop"
  }
  trap cleanup EXIT
  sudo loginctl enable-linger "$(id -un)"
  for _ in $(seq 1 20); do systemctl --user show-environment >/dev/null 2>&1 && break; sleep 1; done
  sudo apt-get install -y -qq "$out/releases/$version/zerohead-desktop-$version-linux-x86_64.deb" >/dev/null
  Xvfb :97 -screen 0 1400x1000x24 >/dev/null 2>&1 &
  echo $! >"$tmp/xvfb"
  sleep 1
  dbus-run-session -- zerohead-desktop >"$tmp/log" 2>&1 &
  ok=1
  node "$(dirname "$0")/test-desktop-signed-in.mjs" "$own" "$ZEROHEAD_PORT" || ok=0
  sleep 5
  [ -z "${SCREENS:-}" ] || { mkdir -p "$SCREENS" && import -window root "$SCREENS/runner-deb.png" || true; }
  [ "$ok" = 1 ] || { sed 's/^/  | /' "$tmp/log"; "$server" service status --json; exit 1; }
  systemctl --user is-active --quiet "$ZEROHEAD_SERVICE_NAME.service" || { echo "FAIL the service is not systemd's"; exit 1; }
  pkill -x zerohead-deskto
  sleep 1
  curl -fsS -o /dev/null "http://127.0.0.1:$ZEROHEAD_PORT/api/health" || { echo "FAIL closing the app stopped the service"; exit 1; }
  "$server" service uninstall --from-app --json
  if systemctl --user is-active --quiet "$ZEROHEAD_SERVICE_NAME.service" || [ -e "$ZEROHEAD_INSTALL_DIR/zerohead" ]; then echo "FAIL the service was not removed"; exit 1; fi
  [ -f "$ZEROHEAD_HOME/instance.sqlite" ] || { echo "FAIL the service's own data is gone"; exit 1; }
  echo "PASS the service outlives the app, and the carried program removes it and keeps its data"
  exit 0
fi

if [ "${1:-}" != --inside ]; then
  out="$(cd "${1:?usage: scripts/test-desktop-linux.sh <out folder> [<image>=<kind>...]}" && pwd)"
  shift
  [ $# -gt 0 ] || set -- ubuntu:22.04=deb debian:12=deb ubuntu:latest=deb fedora:latest=rpm debian:12=appimage fedora:latest=appimage
  here="$(cd "$(dirname "$0")" && pwd)"
  screens="${SCREENS:-$(mktemp -d)}"
  mkdir -p "$screens"
  screens="$(cd "$screens" && pwd)"
  failed=""
  for pair in "$@"; do
    echo "== $pair"
    # WebKit wants more shared memory than docker's 64 MB.
    docker run --rm --shm-size=1g -v "$out:/out:ro" -v "$here:/scripts:ro" -v "$screens:/screens" \
      "${pair%=*}" bash /scripts/test-desktop-linux.sh --inside "${pair##*=}" "${pair%=*}" || failed="$failed $pair"
  done
  [ -z "$failed" ] || { echo "FAILED:$failed"; exit 1; }
  echo "All Linux desktop checks passed."
  exit 0
fi

kind="$2" image="$3"
latest=/out/latest/desktop-linux-x86_64
case "$kind" in deb | rpm) ext="$kind" ;; appimage) ext=AppImage ;; *) echo "unknown kind $kind" >&2; exit 2 ;; esac
version="$(sed -n 's/^version=//p' "$latest")"
file="$(sed -n 's/^file=//p' "$latest" | grep "\.$ext\$")"
package="/out/releases/$version/$file"
pass() { echo "PASS $image $kind: $1"; }
die() {
  echo "FAIL $image $kind: $1"
  [ ! -f /tmp/app.log ] || sed 's/^/  | /' /tmp/app.log
  exit 1
}

# What the test itself needs: a virtual screen, and ways to look at it.
quiet() { "$@" >/tmp/setup.log 2>&1 || { tail -n 40 /tmp/setup.log; die "could not set the container up: $*"; }; }
if command -v apt-get >/dev/null; then
  export DEBIAN_FRONTEND=noninteractive
  quiet apt-get update
  quiet apt-get install -y --no-install-recommends xvfb xauth x11-utils dbus dbus-x11 procps imagemagick
else
  quiet dnf install -y --setopt=install_weak_deps=False xorg-x11-server-Xvfb xorg-x11-xauth xwininfo dbus-daemon dbus-x11 procps-ng ImageMagick which diffutils findutils
fi
[ "$(sha256sum "$package" | cut -d' ' -f1)" = "$(sed -n "/^file=$file\$/{n;s/^sha256=//p}" "$latest")" ] || die "the file is not the one latest/ names"

useradd -m tester
home=/home/tester
data="$home/.local/share/zerohead"
mkdir -p "$data/companies/one/memory" "$data/updates"
head -c 200000 /dev/urandom >"$data/instance.sqlite"
echo "a page" >"$data/companies/one/memory/page.md"
echo "not a program" >"$data/zerohead"
chmod 600 "$data/instance.sqlite"
chown -R tester: "$home"
state() { (cd "$data" && find . -printf '%p %y %m %u %T@ %s\n' | sort && find . -type f -exec sha256sum {} + | sort -k 2); }
state >/tmp/before

case "$kind" in
  deb)
    if dpkg -s git >/dev/null 2>&1; then die "git is here before the install"; fi
    quiet apt-get install -y "$package"
    remove=(apt-get remove -y zerohead) ;;
  rpm)
    quiet dnf install -y --nogpgcheck "$package"
    remove=(dnf remove -y zerohead) ;;
  appimage)
    # What an AppImage leaves to the system, as every desktop has it: the display, its drivers and fonts.
    if command -v apt-get >/dev/null; then
      quiet apt-get install -y --no-install-recommends libwayland-client0 libwayland-cursor0 libwayland-egl1 \
        libwayland-server0 libegl1 libgl1 libgles2 libgbm1 libgl1-mesa-dri libfontconfig1 libfreetype6 libfribidi0 \
        libharfbuzz0b libxcb1 libx11-xcb1 libasound2 fonts-dejavu-core
    else
      quiet dnf install -y --setopt=install_weak_deps=False libwayland-client libwayland-cursor libwayland-egl \
        libwayland-server libglvnd-egl libglvnd-glx libglvnd-gles mesa-libgbm mesa-dri-drivers mesa-libEGL mesa-libGL \
        fontconfig freetype fribidi harfbuzz libxcb libX11-xcb alsa-lib dejavu-sans-fonts
    fi
    if ldconfig -p | grep -q webkit2gtk; then die "WebKitGTK is here already, so this would prove nothing"; fi
    install -D -o tester "$package" "$home/zerohead.AppImage"
    chmod 755 "$home/zerohead.AppImage" ;;
esac
app=/usr/bin/zerohead-desktop
if [ "$kind" = appimage ]; then
  # No FUSE in a container.
  export APPIMAGE_EXTRACT_AND_RUN=1
  app="$home/zerohead.AppImage"
  (cd /tmp && env -u APPIMAGE_EXTRACT_AND_RUN "$app" --appimage-extract 'usr/lib/zerohead/zerohead' >/dev/null)
  server=/tmp/squashfs-root/usr/lib/zerohead/zerohead
else
  server=/usr/lib/zerohead/zerohead
  command -v git >/dev/null || die "git was not installed with it"
  [ -f /usr/share/applications/zerohead.desktop ] || die "there is no menu entry"
  if ldd "$app" | grep 'not found'; then die "a library is missing"; fi
fi
said="$("$server" --version 2>&1)" || true
[ "$said" = "zerohead $version" ] || die "it does not carry a zerohead $version that runs: $said"
pass "installed, with zerohead $version inside"

cat >/tmp/start <<START
export HOME=$home DISPLAY=:97 XDG_RUNTIME_DIR=/tmp/run APPIMAGE_EXTRACT_AND_RUN=${APPIMAGE_EXTRACT_AND_RUN:-}
export ZEROHEAD_SERVICE_NAME=zerohead-desktoptest ZEROHEAD_SERVICE_RUNTIME=1 ZEROHEAD_PORT=47821
export ZEROHEAD_HOME=/tmp/work/home ZEROHEAD_INSTALL_DIR=/tmp/work/bin
cd $home && exec dbus-run-session -- $app
START
install -d -o tester -m 700 /tmp/run /tmp/work
Xvfb :97 -screen 0 1400x1000x24 >/tmp/xvfb.log 2>&1 &
sleep 1
su tester -s /bin/bash /tmp/start >/tmp/app.log 2>&1 &
window() { DISPLAY=:97 xwininfo -root -tree 2>/dev/null | grep -q '"zerohead"'; }
page() { pgrep -f WebKitWebProcess >/dev/null; }
for _ in $(seq 1 60); do window && page && break; sleep 1; done
window || die "no window came"
page || die "the window has no page"
# Still there a little later: a crash of the page or the app comes just after the start.
sleep 5
window && page || die "it did not stay"
DISPLAY=:97 import -window root "/screens/${image//[:\/]/-}-$kind.png" 2>/dev/null || true
pass "the app starts and shows its page"
pkill -u tester || true
sleep 1

if [ "$kind" = appimage ]; then
  rm "$app"
else
  quiet "${remove[@]}"
  [ ! -e "$app" ] && [ ! -e /usr/lib/zerohead ] && [ ! -e /usr/share/applications/zerohead.desktop ] || die "files are left behind"
fi
state >/tmp/after
diff /tmp/before /tmp/after || die "the data folder changed"
pass "removed, and the data folder is as it was"
