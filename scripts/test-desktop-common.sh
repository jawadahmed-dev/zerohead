# Only sourced on a clean Actions runner. No real service, no setup or user account.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
export ZEROHEAD_HOME=$work/data ZEROHEAD_APP_HOME=$work/preferences
mkdir -p "$ZEROHEAD_HOME/companies/test"
echo 'keep me' > "$ZEROHEAD_HOME/companies/test/page.md"
cp -R "$ZEROHEAD_HOME" "$work/before"
check_data() { diff -r "$work/before" "$ZEROHEAD_HOME"; }
version=$(sed -n 's/^version=//p' "$1/latest/desktop-$SYSTEM")
prefix=$(cd "$1/releases/$version" && pwd)/zerohead-desktop-$version-$SYSTEM
old() {
  curl -fsSL --retry 3 "https://zerohead.app/download/releases/0.41.0/zerohead-desktop-0.41.0-$SYSTEM$1" -o "$work/old$1"
  echo "$2  $work/old$1" | shasum -a 256 -c -
}
window() {
  rm -f "$ZEROHEAD_APP_HOME/ready"
  # With this Java does not start when the archive of classes does not fit the files that were installed.
  JAVA_TOOL_OPTIONS=-Xshare:on "$1" --check
  test "$(cat "$ZEROHEAD_APP_HOME/ready")" = "$version"
  check_data
}
updates() {
  TEST_DESKTOP_APP=$1 TEST_DESKTOP_UPDATE=$2 cargo test --locked -p zerohead-update --test desktop -- --include-ignored --nocapture
  check_data
}
