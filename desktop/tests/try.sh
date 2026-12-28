#!/usr/bin/env bash
# Runs the app on Linux as on a new computer: a temporary home, a free port, a screen and a D-Bus of
# its own, and the stand-ins beside this file. The person's own zerohead, folders, browser and
# desktop are not touched.
#
#   tests/try.sh <folder> [--no-tray]     prepares <folder> (once) and starts the desktop there
#   echo 'click' > <folder>/desk          what tests/desk.py understands
#   <folder>/app [--hidden] &             starts the app; <folder>/on <command> runs one beside it
#
# Needs Xvfb, dbus, python3 with dbus and gi, and a built server and web app.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(mkdir -p "$1" && cd "$1" && pwd)"
repo="$(cd "$here/../.." && pwd)"
if [ ! -e "$root/port" ]; then
  mkdir -p "$root"/{home/Downloads,run,bin,standin}
  chmod 700 "$root/run"
  python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])' >"$root/standin/port"
  echo "$repo/target/debug/zerohead" >"$root/standin/real"
  echo "$repo/web/dist" >"$root/standin/web"
  cp "$root/standin/port" "$root/port"
  printf '#!/bin/sh\necho "$1" >>"%s/opened"\n' "$root" >"$root/bin/xdg-open"
fi
cat >"$root/on" <<EOF
#!/usr/bin/env bash
unset WAYLAND_DISPLAY XAUTHORITY SESSION_MANAGER
export HOME="$root/home" XDG_RUNTIME_DIR="$root/run" XDG_SESSION_TYPE=x11 GDK_BACKEND=x11 NO_AT_BRIDGE=1
export XDG_CONFIG_HOME="$root/home/.config" XDG_DATA_HOME="$root/home/.local/share" XDG_CACHE_HOME="$root/home/.cache"
export DISPLAY=${TRY_DISPLAY:-:97} DBUS_SESSION_BUS_ADDRESS="unix:path=$root/run/bus"
export STANDIN="$root/standin" ZEROHEAD_DESKTOP_PROGRAM="$here/standin.py" PATH="$root/bin:\$PATH"
exec "\$@"
EOF
printf '#!/bin/sh\nexec "%s/on" "%s/../target/debug/zerohead-desktop" "$@"\n' "$root" "$here" >"$root/app"
chmod +x "$root/on" "$root/app" "$root/bin/xdg-open"
rm -f "$root/desk" "$root/run/bus"
mkfifo "$root/desk"
Xvfb "${TRY_DISPLAY:-:97}" -screen 0 1440x960x24 >/dev/null 2>&1 &
trap 'kill $(jobs -p) 2>/dev/null' EXIT
dbus-daemon --session --nofork --address="unix:path=$root/run/bus" >/dev/null 2>&1 &
sleep 1
# Held open for writing, so that one written line does not end it.
"$root/on" python3 "$here/desk.py" "${@:2}" <> "$root/desk" >"$root/desk.log" 2>&1
