#!/usr/bin/env bash
set -euo pipefail
local_path() { case "$1" in s3://zerohead-downloads/*) echo "$BUCKET_DIR/${1#s3://zerohead-downloads/}" ;; *) echo "$1" ;; esac; }
if [ "$1" = s3api ]; then
  key=""
  while [ $# -gt 0 ]; do [ "$1" = --key ] && key="$2"; shift; done
  if [ -n "${AWS_FAIL:-}" ]; then echo "An error occurred (503) when calling the HeadObject operation: Slow Down" >&2; exit 254; fi
  [ -f "$BUCKET_DIR/$key" ] && exit 0
  echo "An error occurred (404) when calling the HeadObject operation: Not Found" >&2
  exit 254
fi
[ "$1" = s3 ] || { echo "unexpected: $*" >&2; exit 2; }
shift
[ "$1" = --endpoint-url ] && shift 2
[ "$1" = cp ] || { echo "unexpected: $*" >&2; exit 2; }
src="$(local_path "$2")"; dst="$3"
if [ "$dst" = - ]; then cat "$src"; exit 0; fi
dst="$(local_path "$dst")"
mkdir -p "$(dirname "$dst")"
echo "$dst" >>"$BUCKET_DIR/../writes"
cp "$src" "$dst"
