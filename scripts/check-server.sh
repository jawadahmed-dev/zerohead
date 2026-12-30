#!/usr/bin/env bash
# Start the program the way an older service does. Check health and an old bookmark before packing.
set -euo pipefail

bin="$(realpath "${1:?usage: scripts/check-server.sh <program>}")"
work="$(mktemp -d)"
pid=""
cleanup() {
  if [ -n "$pid" ]; then
    kill "$pid" 2>/dev/null || true
    wait "$pid" 2>/dev/null || true
  fi
  rm -rf "$work"
}
trap cleanup EXIT

# python3, or python where there is no python3 (a GitHub Windows runner).
free_port() {
  local code='import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])'
  python3 -c "$code" 2>/dev/null || python -c "$code"
}
port="$(free_port)"
while [ "$port" = 4747 ] || [ "$port" = 47932 ]; do port="$(free_port)"; done
url="http://127.0.0.1:$port"

cd "$work"
"$bin" --home "$work/data" --bind 127.0.0.1 --port "$port" \
  serve --no-pairing-code >"$work/log" 2>&1 &
pid=$!

fail() {
  echo "$bin failed startup check: $1" >&2
  exit 1
}

# Up to 20 seconds for the server to answer; sooner if it has stopped.
for _ in $(seq 1 100); do
  health="$(curl -fs --max-time 2 "$url/api/health")" && break
  kill -0 "$pid" 2>/dev/null || fail "it stopped before it answered"
  sleep 0.2
done
grep -q '"ok":true' <<<"$health" || fail "no healthy answer"
page="$(curl -fs --max-time 5 "$url/tasks/123")" || fail "no answer for the bookmark"
grep -q 'zerohead has a new app' <<<"$page" || fail "missing instructions"
grep -qF 'https://zerohead.app/docs/get-started/install' <<<"$page" || fail "missing download"
if grep -Eiq 'pairing code|pair#code=' "$work/log"; then fail "printed a pairing code"; fi
echo "$bin started and answered at the old address"
