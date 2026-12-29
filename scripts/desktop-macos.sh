# Sourced by desktop-common.sh. Sign individual native files before their enclosing bundles.
primary=.dmg
test "$(uname -m)" = arm64
app=$images/zerohead.app
chmod 755 "$app/Contents/app/resources/"zerohead*
while IFS= read -r -d '' file; do
  if file -b "$file" | grep -q 'Mach-O'; then codesign --force --sign - "$file"; fi
done < <(find "$app/Contents" -type f -print0)
codesign --force --sign - "$app/Contents/runtime"
codesign --force --sign - "$app"
codesign --verify --deep --strict --verbose=2 "$app"
mkdir "$stage/image"
ditto "$app" "$stage/image/zerohead.app"
ln -s /Applications "$stage/image/Applications"
hdiutil create -volname zerohead -srcfolder "$stage/image" -format UDZO "$release/$prefix.dmg"
COPYFILE_DISABLE=1 tar --no-xattrs -czf "$release/$prefix.app.tar.gz" -C "$images" zerohead.app
