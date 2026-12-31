# Sourced by desktop-common.sh in Git Bash.
primary=-setup.exe
# All of NSIS is in this one file, so its checksum covers what makes the setup program and what is put in it.
nsis=nsis-3.13
curl -fsSL --retry 5 --retry-all-errors "https://downloads.sourceforge.net/project/nsis/NSIS%203/${nsis#*-}/$nsis.zip" -o "$stage/nsis.zip"
test "$(sha "$stage/nsis.zip")" = ba63dffc4410ee89193e1cb5a41989991bd77c61068da17e3156d136b7b0b3d8
"$(cygpath -u "$SYSTEMROOT")/System32/tar.exe" -xf "$(cygpath -w "$stage/nsis.zip")" -C "$(cygpath -w "$stage")"
nsis=$stage/$nsis/makensis.exe
MSYS2_ARG_CONV_EXCL='*' "$nsis" /V2 "/DVERSION=$version" "/DIMAGE=$(cygpath -aw "$images/zerohead-desktop")" \
  "/DOUTPUT=$(cygpath -aw "$release/$prefix$primary")" "$(cygpath -aw "$bundle/installer.nsi")"
