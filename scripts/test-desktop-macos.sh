#!/usr/bin/env bash
source scripts/test-desktop-common.sh
mkdir "$work/disk"
hdiutil attach -nobrowse -readonly -mountpoint "$work/disk" "$prefix.dmg"
app=$work/zerohead.app
ditto "$work/disk/zerohead.app" "$app"
hdiutil detach "$work/disk"
codesign --verify --deep --strict "$app"
for helper in zerohead zerohead-presence zerohead-page zerohead-app-update; do
  codesign --verify --strict "$app/Contents/app/resources/$helper"
done
if spctl --assess --type execute --verbose=4 "$app" > "$work/assessment" 2>&1; then
  echo 'spctl accepted' >> "$GITHUB_STEP_SUMMARY"
else
  echo "spctl exit $?" >> "$GITHUB_STEP_SUMMARY"
fi
cat "$work/assessment" | tee -a "$GITHUB_STEP_SUMMARY"
window "$app/Contents/MacOS/zerohead"
rm -rf "$app"
old .app.tar.gz ec3124f5228f1789d2d5f075237cb35cce2ebbee95f8b8c37fcec485058c3d4e
tar xzf "$work/old.app.tar.gz" -C "$work"
test -x "$app/Contents/MacOS/zerohead-desktop"
# The Tauri bridge replaces the whole bundle. The Compose updater expects its own launcher.
mv "$app" "$work/old.app"
tar xzf "$prefix.app.tar.gz" -C "$work"
test ! -e "$app/Contents/MacOS/zerohead-desktop"
updates "$app" "$prefix.app.tar.gz"
codesign --verify --deep --strict "$app"
window "$app/Contents/MacOS/zerohead"
rm -rf "$app"
check_data
