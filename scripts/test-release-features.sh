#!/usr/bin/env bash
# Tests scripts/check-release-features.sh against what `cargo tree` really prints for the
# feature sets a release could be built with. It builds nothing and contacts nothing (`cargo
# tree` needs the crates already fetched, as the other checks do).
#
#   scripts/test-release-features.sh
set -u

cd "$(git rev-parse --show-toplevel)"
export CARGO_BUILD_JOBS="${CARGO_BUILD_JOBS:-4}"
check=scripts/check-release-features.sh
failures=0

expect() { # expect <ok|refused> <features> <words the refusal says>
  want="$1" features="$2" words="${3:-}"
  out="$("$check" "$features" 2>&1)"
  rc=$?
  if [ "$want" = ok ] && [ "$rc" -eq 0 ]; then
    echo "ok: $features passes"
  elif [ "$want" = refused ] && [ "$rc" -ne 0 ] && grep -q -- "$words" <<<"$out"; then
    echo "ok: $features is refused ($words)"
  else
    echo "FAIL: $features should be $want, exit $rc: $out" >&2
    failures=$((failures + 1))
  fi
}

# What the release builds.
expect ok "updater"
for feature in test-update test-composio test-openrouter test-app-sign-in \
  zerohead-{update,connectors,store,link}/test-support zerohead-core/test-version \
  zerohead-server/test-{clock,composio,openrouter,app-sign-in,chat,devices,trackers}; do
  expect refused "updater,$feature" "${feature##*/}"
done
# No updater, with and without `test-support`.
expect refused "" "updater feature"
expect refused "zerohead-update/test-support" "updater feature"

[ "$failures" -eq 0 ] && echo "All release feature checks passed." || exit 1
