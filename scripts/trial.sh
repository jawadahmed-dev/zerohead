#!/usr/bin/env bash
# Run from Linux. Keep the terminal for the codes that would normally come by email.
set -eu
umask 077
exec python3 -B "$(dirname "$0")/trial/kit.py" "$@"
