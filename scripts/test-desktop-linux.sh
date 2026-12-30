#!/usr/bin/env bash
source scripts/test-desktop-common.sh
test ! -e /opt/zerohead && test ! -e /usr/bin/zerohead-desktop || exit 1
for kind in deb rpm; do
  if [ "$kind" = deb ]; then
    sudo apt-get install -y "$prefix.deb"
  else
    # The runner has Debian names for the same X11 libraries.
    sudo rpm --nodeps -i "$prefix.rpm"
  fi
  window /usr/bin/zerohead-desktop
  for helper in zerohead zerohead-presence zerohead-page zerohead-app-update; do test -x "/opt/zerohead/lib/app/resources/$helper"; done
  if [ "$kind" = deb ]; then sudo dpkg -r zerohead; else sudo rpm --nodeps -e zerohead; fi
  test ! -e /opt/zerohead
  check_data
done
export APPIMAGE_EXTRACT_AND_RUN=1
old .AppImage e7e7af41bc3d3754b9e6104e08fb2bd80279b7c92c3bb534ad99545e856b15ad
chmod 755 "$work/old.AppImage"
# Only an AppImage with our mark at its end is ours to replace. The one of the Tauri app has none.
mkdir "$work/zerohead-desktop"
ours() (cd "$work/zerohead-desktop" && "$OLDPWD/mobile/desktopApp/helpers/common/zerohead-app-update" --clean "$1")
if ours "$work/old.AppImage"; then echo 'It takes another AppImage for its own' >&2; exit 1; fi
# Tauri's own updater writes the new file in place of the old one.
cat "$prefix.AppImage" > "$work/old.AppImage"
ours "$work/old.AppImage"
updates "$work/old.AppImage" "$prefix.AppImage"
window "$work/old.AppImage"
rm "$work/old.AppImage"
check_data
