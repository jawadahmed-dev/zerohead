# Sourced by desktop-common.sh in Git Bash.
primary=-setup.exe
nsis='/c/Program Files (x86)/NSIS/makensis.exe'
MSYS2_ARG_CONV_EXCL='*' "$nsis" /V2 "/DVERSION=$version" "/DIMAGE=$(cygpath -aw "$images/zerohead-desktop")" \
  "/DOUTPUT=$(cygpath -aw "$release/$prefix$primary")" "$(cygpath -aw "$bundle/installer.nsi")"
