#!/usr/bin/env bash
# bash scripts/desktop-archive.sh <packed app>
#
# Puts an archive of classes into the app that `createDistributable` made: start.jsa, beside the jars. Java
# comes without one here, and then reads and checks more than ten thousand classes at every start, which is half of it.
# It has to fit the Java and the jars beside it exactly, with their times, so it is made after them and
# nothing in the folder may be changed any more. Where it does not fit, the app starts without it.
#
# Which classes a start needs is learned twice: from the packed app, which draws its window with nothing
# behind it, and from WholeStartTest, which goes from a signed-in folder to Today.
# Needs a screen, or xvfb-run on Linux.
set -euo pipefail
image=$(cd "$1" && pwd)
root=$(cd "$(dirname "$0")/.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
native() { if command -v cygpath >/dev/null; then cygpath -m "$1"; else echo "$1"; fi; }
for launcher in "$image/zerohead-desktop.exe" "$image/Contents/MacOS/zerohead" "$image/bin/zerohead"; do [ ! -e "$launcher" ] || break; done
folder=$(dirname "$(find "$image" -name '*.cfg' -not -path '*/runtime/*' | head -n 1)")
settings=$(find "$folder" -maxdepth 1 -name '*.cfg')
archive=$folder/start.jsa
app() {
  local flags=$1; shift
  mkdir -p "$work/home" "$work/app"
  local run=("$launcher" "$@")
  if [ "$(uname -s)" = Linux ] && [ -z "${DISPLAY:-}" ]; then run=(xvfb-run -a "${run[@]}"); fi
  ZEROHEAD_HOME=$(native "$work/home") ZEROHEAD_APP_HOME=$(native "$work/app") JAVA_TOOL_OPTIONS=$flags "${run[@]}"
}

rm -f "$archive"
app "-XX:DumpLoadedClassList=$(native "$work/window.lst")" --check
(cd "$root/mobile" && ZEROHEAD_CLASS_LIST=$(native "$work/start.lst") ./gradlew --console=plain -q :shared:jvmTest --rerun --tests '*WholeStartTest')
# Each list counts its classes. Together they are only names. A class of a test is not in the app and is left out.
cat "$work/window.lst" "$work/start.lst" | tr -d '\r' | grep -v '^#\|source:' | sed 's/ id: [0-9]*//' \
  | grep -E '^(@lambda-(proxy|form-invoker) .+|[^ @]+)$' | awk '!seen[$0]++' > "$work/all.lst"

cp -p "$settings" "$work/settings"
# Only this collector can put objects into an archive. The app's own one can read them.
sed 's/UseSerialGC/UseG1GC/' "$work/settings" > "$settings"
# Several threads write a list, and now and then a line of it is torn. Java names the first line that it
# cannot read and stops. Without that line it is asked again.
for try in $(seq 30); do
  if app "-Xshare:dump -XX:SharedClassListFile=$(native "$work/all.lst") -Xlog:cds=error,cds+heap=error" > "$work/log" 2>&1; then break; fi
  torn=$(tr -d '\r' < "$work/log" | sed -n 's/.*class list file .* \([0-9]*\):[0-9]*\.$/\1/p' | head -n 1) || true
  if [ -z "$torn" ] || [ "$try" = 30 ]; then cat "$work/log"; exit 1; fi
  echo "left out a torn line: $(sed -n "${torn}p" "$work/all.lst" | cut -c1-160)"
  sed "${torn}d" "$work/all.lst" > "$work/less.lst"
  mv "$work/less.lst" "$work/all.lst"
done
cp -p "$work/settings" "$settings"
test -s "$archive" || { cat "$work/log"; exit 1; }
# With this it does not start at all when the archive does not fit, so it shows that this one is used.
fits() { app -Xshare:on --check; }
fits
# Every other way the app has to start without it: when it is gone, cut short, or made for another Java
# or other jars. A move keeps the times.
starts_without() {
  if fits > "$work/refused" 2>&1; then echo "$1: the archive was used all the same" >&2; exit 1; fi
  app "" --check || { echo "$1: the app does not start" >&2; exit 1; }
  echo "$1: it starts without the archive"
}
mv "$archive" "$work/good.jsa"
starts_without "no archive"
head -c 4000000 "$work/good.jsa" > "$archive"
starts_without "half an archive"
# The version of the Java that made it stands in its header.
python=$(command -v python3 || command -v python)
"$python" - "$(native "$work/good.jsa")" "$(native "$archive")" <<'PY'
import sys
data = bytearray(open(sys.argv[1], "rb").read())
at = data.index(b"OpenJDK", 0, 4096)
data[at:at + 7] = b"AnyJava"
open(sys.argv[2], "wb").write(data)
PY
starts_without "an archive of another Java"
cp "$work/good.jsa" "$archive"
jar=$(ls "$folder"/desktopApp*.jar)
touch -r "$jar" "$work/time"
touch -t 202001010000 "$jar"
starts_without "an archive for other jars"
touch -r "$work/time" "$jar"
rm "$archive"
mv "$work/good.jsa" "$archive"
fits
echo "start.jsa: $(wc -l < "$work/all.lst") classes and more, $(wc -c < "$archive") bytes, $(gzip -9 < "$archive" | wc -c) packed"
