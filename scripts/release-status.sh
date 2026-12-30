#!/usr/bin/env bash
# Read GitHub and the public endpoints only. No local checkout of the release branch needed.
set -euo pipefail
export GITHUB_REPOSITORY
GITHUB_REPOSITORY=$(gh repo view --json nameWithOwner --jq .nameWithOwner)
exec python3 -B "$(dirname "$0")/release_status.py" "$@"
