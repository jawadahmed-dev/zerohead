#!/usr/bin/env bash
# Tests scripts/mac-retry.sh with a stand-in `gh`, and that no release can take a Blacksmith machine.
# It contacts nothing. Needs jq.
#
#   scripts/test-mac-retry.sh
set -uo pipefail
command -v jq >/dev/null || { echo "jq is not installed (GitHub's runners have it)" >&2; exit 2; }

root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0
mkdir "$tmp/bin"
cat >"$tmp/bin/gh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
case "$*" in
  *"--method POST"*) echo "${4##*/actions/}" >>"$STATE/calls" ;;
  *"/attempts/1/jobs"*) [ -z "${GH_FAIL:-}" ] || exit 1; jq -r "${@: -1}" "$STATE/jobs" ;;
  *"/workflows/5/runs"*) echo "$NEWEST" ;;
  *) echo "unexpected: $*" >&2; exit 2 ;;
esac
EOF
chmod +x "$tmp/bin/gh"

job() { # job <id> <name> <conclusion> <runner id> <steps> <label>
  printf '{"id":%s,"name":"%s","conclusion":"%s","runner_id":%s,"steps":%s,"labels":["%s"]}' "$@"
}
run() { # run <workflow name> <job>...
  local name="$1" IFS=,
  shift
  echo "{\"jobs\":[$*]}" >"$tmp/jobs"
  : >"$tmp/calls"
  out="$(PATH="$tmp/bin:$PATH" STATE="$tmp" GH_FAIL="${GH_FAIL:-}" NEWEST="${NEWEST:-1}" GITHUB_REPOSITORY=o/r \
    "$root/scripts/mac-retry.sh" 1 5 "$name" some/branch 2>&1)"
  rc=$?
}
check() { # check <name> <exit code> <calls>
  if [ "$rc" = "$2" ] && [ "$(cat "$tmp/calls")" = "$3" ]; then echo "PASS $1"; else
    echo "FAIL $1"; echo "$out" | sed 's/^/  | /'; failures=$((failures + 1))
  fi
}

ran='[{"name":"Build"}]'
linux="$(job 10 Linux success 7 "$ran" ubuntu-latest)"
iphone="$(job 11 iPhone cancelled 0 '[]' macos-latest)"
mac="$(job 12 'Desktop (macOS)' cancelled null '[]' macos-15)"

run Mobile "$linux" "$iphone" "$mac"
check "Macs that never came are run again together" 0 runs/1/rerun-failed-jobs
run Mobile "$linux" "$(job 11 iPhone failure 9 "$ran" macos-latest)"
check "a Mac job that ran and failed is not run again" 0 ""
run Mobile "$iphone" "$(job 12 'Desktop (macOS)' failure 9 "$ran" macos-latest)"
check "nor does it come along with one that got no Mac" 0 jobs/11/rerun
run Mobile "$(job 10 Linux failure 7 "$ran" ubuntu-latest)" "$iphone"
check "a failure on Linux stays as it is" 0 jobs/11/rerun
run Mobile "$(job 10 Linux cancelled 0 '[]' ubuntu-latest)"
check "another system without a machine is left alone" 0 ""
run Mobile "$linux"
check "nothing failed, nothing is run again" 0 ""
NEWEST=2 run Mobile "$iphone"
check "a newer run of the branch is not cancelled" 0 ""
NEWEST=2 run "Branch tests" "$iphone"
check "runs that stand beside each other do not matter" 0 runs/1/rerun-failed-jobs
GH_FAIL=1 run Mobile "$iphone"
check "a question GitHub does not answer runs nothing again" 1 ""

out="$(cd "$root/.github/workflows" && grep -n blacksmith release*.yml rehearse.yml android-build.yml deploy-*.yml;
  cd "$root/.github/workflows" && grep blacksmith- desktop-build.yml | grep -v "inputs.part == '' &&")"
if [ -z "$out" ]; then echo "PASS releases stay on GitHub"; else
  echo "FAIL releases stay on GitHub"; echo "$out"; failures=$((failures + 1))
fi

[ "$failures" -eq 0 ] || { echo "$failures check(s) failed."; exit 1; }
echo "All mac-retry checks passed."
