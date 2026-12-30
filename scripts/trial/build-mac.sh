#!/usr/bin/env bash
set -euo pipefail
test "$GITHUB_ACTIONS" = true
test "$(uname -m)" = arm64
ZEROHEAD_BUILD_PAGE=1 cargo build --release --locked -p zerohead -p zerohead-presence -p zerohead-page -p zerohead-update --bins
helpers=mobile/desktopApp/helpers/common
mkdir -p "$helpers"
cp target/release/{zerohead,zerohead-presence,zerohead-page,zerohead-app-update} "$helpers/"
python3 scripts/trial/sample.py "$helpers/zerohead" "$helpers/sample.zip"
(cd mobile && ./gradlew --console=plain "-PdesktopTestConnect=$ORIGIN" :desktopApp:createDistributable :shared:jvmTestClasses)
app='mobile/desktopApp/build/compose/binaries/main/app/zerohead trial.app'
jar=$(find "$app" -name 'desktopApp*.jar' -print -quit)
test "$(unzip -p "$jar" test-connect)" = "$ORIGIN"
test "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$app/Contents/Info.plist")" = app.zerohead.trial
chmod 755 "$app/Contents/app/resources/"zerohead*
bash scripts/desktop-archive.sh "$app"
while IFS= read -r -d '' file; do
  if file -b "$file" | grep -q 'Mach-O'; then codesign --force --sign - "$file"; fi
done < <(find "$app/Contents" -type f -print0)
codesign --force --sign - "$app/Contents/runtime"
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
mkdir trial-image
ditto "$app" 'trial-image/zerohead trial.app'
ln -s /Applications trial-image/Applications
hdiutil create -volname 'zerohead trial' -srcfolder trial-image -format UDZO zerohead-trial.dmg
