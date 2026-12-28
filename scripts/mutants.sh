#!/usr/bin/env bash
# Mutation tests for the Rust code: small faults are made one at a time, and each that no test
# notices is listed. Give it the files you changed, because every fault builds and tests again:
#
#   scripts/mutants.sh -f crates/engine/src/budgets.rs
#   scripts/mutants.sh -f crates/engine/src/budgets.rs --list          (only names the faults)
#   scripts/mutants.sh -f crates/update/src/lib.rs --iterate           (only what was missed before)
#   scripts/mutants.sh -f crates/store/src/update.rs -- --lib update:: (only these tests)
#   scripts/mutants.sh --in-diff my.diff                               (only changed lines)
#
# Every fault runs all tests of its crate. In the engine that took a minute and a half each, so
# name the tests there. A fault that only another test would notice is then listed too.
#
# The other arguments are cargo-mutants' own (https://mutants.rs). Needs
# `cargo install --locked cargo-mutants` and bubblewrap (`bwrap`), so Linux only.
#
# A fault can change which folder a test deletes or which program it starts. So never run
# `cargo mutants` itself here. This runs it in a sandbox: the disk is read-only, the home folder is
# an empty one, there is no network but its own loopback, and no process or service manager of
# yours can be reached. On GitHub the machine is thrown away, so there it runs without the sandbox.
#
# The results are in target/mutants/mutants.out (missed.txt is the list to read).
set -euo pipefail

repo="$(cd "$(dirname "$0")/.." && pwd)"
out="$repo/target/mutants"

if ! cargo mutants --version >/dev/null 2>&1; then
  echo "cargo-mutants is missing: cargo install --locked cargo-mutants" >&2
  exit 1
fi

# `--in-place` would put the faults in this checkout. After `--`, the words belong to cargo test.
args=()
diff=""
while [ $# -gt 0 ]; do
  case "$1" in
    --) args+=("$@"); break ;;
    --in-place | --in-place=* | -o | --output | --output=* | -d | --dir | --dir=* | --manifest-path*)
      echo "scripts/mutants.sh does not take $1." >&2
      exit 1
      ;;
    --in-diff) diff="$(realpath "${2:?--in-diff needs a file}")"; args+=(--in-diff "$diff"); shift 2 ;;
    --in-diff=*) diff="$(realpath "${1#*=}")"; args+=(--in-diff "$diff"); shift ;;
    *) args+=("$1"); shift ;;
  esac
done

mkdir -p "$out"
export CARGO_PROFILE_DEV_DEBUG=0 CARGO_PROFILE_TEST_DEBUG=0
cd "$repo"

if [ "${GITHUB_ACTIONS:-}" = true ]; then
  exec cargo mutants --output "$out" "${args[@]}"
fi

if ! command -v bwrap >/dev/null; then
  echo "bubblewrap (bwrap) is missing. It keeps the faults away from your own files." >&2
  exit 1
fi

cargo fetch --locked
cargo_home="${CARGO_HOME:-$HOME/.cargo}"
rustup_home="${RUSTUP_HOME:-$HOME/.rustup}"
# On the disk, because the copy and its build take gigabytes. It is /tmp inside.
scratch="$(mktemp -d "$repo/target/mutants-tmp.XXXXXX")"
trap 'rm -rf "$scratch"' EXIT INT TERM

sandbox=(
  --ro-bind / / --dev /dev --proc /proc
  --tmpfs /run --tmpfs /mnt --tmpfs /home --tmpfs /root --tmpfs "$HOME"
  --bind "$scratch" /tmp
  --ro-bind "$repo" "$repo" --bind "$out" "$out"
  --ro-bind "$rustup_home" "$rustup_home"
  --unshare-all --die-with-parent --new-session --clearenv
  --setenv HOME "$HOME" --setenv PATH "$cargo_home/bin:/usr/local/bin:/usr/bin:/bin"
  --setenv CARGO_HOME "$cargo_home" --setenv RUSTUP_HOME "$rustup_home"
  --setenv CARGO_NET_OFFLINE true --setenv LANG C.UTF-8 --setenv TERM "${TERM:-dumb}"
  --setenv CARGO_PROFILE_DEV_DEBUG 0 --setenv CARGO_PROFILE_TEST_DEBUG 0
  --chdir "$repo"
)
# Not the whole of ~/.cargo: it can hold a crates.io token.
for part in bin registry git; do
  [ -d "$cargo_home/$part" ] && sandbox+=(--ro-bind "$cargo_home/$part" "$cargo_home/$part")
done
[ -n "${CARGO_BUILD_JOBS:-}" ] && sandbox+=(--setenv CARGO_BUILD_JOBS "$CARGO_BUILD_JOBS")
[ -n "$diff" ] && sandbox+=(--ro-bind "$diff" "$diff")

status=0
bwrap "${sandbox[@]}" cargo mutants --output "$out" "${args[@]}" || status=$?
exit "$status"
