# Sourced by desktop-common.sh. Keep the same package and launcher as the Tauri packages.
primary=.deb
root=$stage/root
app=$root/opt/zerohead
mkdir -p "$root/usr/bin" "$root/usr/share/applications" "$root/usr/share/pixmaps" "$root/opt"
cp -a "$images/zerohead" "$app"
chmod 755 "$app/lib/app/resources/"zerohead*
ln -s /opt/zerohead/bin/zerohead "$root/usr/bin/zerohead-desktop"
cp desktop/icons/icon.png "$root/usr/share/pixmaps/zerohead.png"
cp "$bundle/zerohead.desktop" "$root/usr/share/applications/"
mkdir "$root/DEBIAN"
cat > "$root/DEBIAN/control" <<EOF
Package: zerohead
Version: $version
Architecture: amd64
Maintainer: zerohead <support@zerohead.app>
Depends: git, libasound2, libx11-6, libxext6, libxi6, libxrender1, libxtst6, libxrandr2, libgl1, libfontconfig1
Description: Your team of AI agents
EOF
dpkg-deb --root-owner-group -Zxz --build "$root" "$release/$prefix.deb"
rm -r "$root/DEBIAN"
rpmbuild -bb --define "_topdir $stage/rpm" --define "payload $root" --define "version_number $version" "$bundle/zerohead.spec"
cp "$stage"/rpm/RPMS/x86_64/*.rpm "$release/$prefix.rpm"

# Only the runtime stub, checked before use. The filesystem comes from the same jpackage image.
curl -fsSL --retry 3 https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-x86_64 -o "$stage/runtime"
test "$(sha "$stage/runtime")" = 617aa77314d57c8b8e4fae9c3f0b35af7b30d5529cb69e98f64f92510ed98a46
cp "$bundle/zerohead.desktop" "$app/"
cp desktop/icons/icon.png "$app/zerohead.png"
ln -s zerohead.png "$app/.DirIcon"
sed -i 's/^Exec=zerohead-desktop /Exec=AppRun /' "$app/zerohead.desktop"
ln -s bin/zerohead "$app/AppRun"
mksquashfs "$app" "$stage/fs" -root-owned -noappend -no-progress -comp zstd -Xcompression-level 19
cat "$stage/runtime" "$stage/fs" > "$release/$prefix.AppImage"
chmod 755 "$release/$prefix.AppImage"
