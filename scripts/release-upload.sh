#!/usr/bin/env bash
# Uploads a release folder (made by scripts/release-linux.sh, release-macos.sh and
# release-windows.sh, and signed by release-sign.sh) to the download bucket `zerohead-downloads`.
# Only `.github/workflows/release.yml` and `release-android.yml` (for `android`) run it, with the bucket's keys, once for each platform as soon
# as that one is built, signed and cleared by its desktop dependencies.
#
#   scripts/release-upload.sh <release folder> <version> [<platform>...]
#
# The platforms are linux-x86_64, macos-aarch64 and windows-x86_64; with none named, all three
# must be in the folder. The desktop app's are the same with desktop- before them (scripts/desktop-*.sh),
# and are always named. scripts/release-files.sh has the files of each. Needs R2_ACCOUNT_ID, AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY and `aws`.
#
#   releases/<version>/zerohead-<version>-<platform>.tar.gz(.sha256, .signed)   never replaced
#                      (.zip instead of .tar.gz for windows-x86_64)
#   releases/<version>/zerohead-desktop-<version>-<name>(.sha256, .signed)      never replaced
#   latest/<platform>                                                          written last
#   latest/desktop-<system>.json     required for the update from 0.41.0
#
# Its rules, where "every platform" is every one named (or all three when none is):
#   - Every platform is checked before anything is uploaded: a folder missing one, or with no
#     signed statement for one, or one that names another platform, version or checksum, uploads
#     nothing at all.
#   - A published file is never replaced.
#   - latest/<platform> is never moved back: when any platform's names a later version, nothing is
#     uploaded.
#   - For each platform the checksum goes up first, then the signed statement (scripts/release-sign.sh,
#     plan/10 §3), then the archive; every latest/<platform> is written only after every platform's
#     files are up, so the install commands never name a file that is not there.
#   - The release notes belong to the version, not a platform: the first call that brings them
#     uploads them, before its latest/, and later calls keep them. Two calls at the same time write
#     the same bytes.
#   - A version whose archive is in the bucket keeps what is published: a release made before
#     signing existed gets no .signed file now.
#   - The app's updater needs a signature of the very file that is published. It goes up as <file>.sig
#     before the file (scripts/desktop-update-sign.py), and the .json is made from the published one. A
#     missing signature stops publication. Recheck the published bridge also on a rerun.
#   - A question the bucket did not answer is an error. It is never read as "not there".
#   - Run again for a version that is fully published, it uploads nothing and succeeds; for one
#     whose upload stopped halfway, it uploads what is missing, platform by platform, and writes
#     latest/ from the published checksums.
#
# It prints sha256_<platform, with _ for ->=<checksum of the published archive> for each platform
# (for the desktop app, sha256_desktop_<the end of the file's name, with _> for each file), and appends those lines to $GITHUB_OUTPUT when set.
set -euo pipefail

files_of="$(dirname "$0")/release-files.sh"
dist="${1:?usage: scripts/release-upload.sh <release folder> <version> [<platform>...]}"
version="${2:?usage: scripts/release-upload.sh <release folder> <version> [<platform>...]}"
shift 2
platforms=("$@")
[ ${#platforms[@]} -gt 0 ] || platforms=(linux-x86_64 macos-aarch64 windows-x86_64)
if [ -z "${R2_ACCOUNT_ID:-}" ] || [ -z "${AWS_ACCESS_KEY_ID:-}" ] || [ -z "${AWS_SECRET_ACCESS_KEY:-}" ]; then
  echo "::error::the R2 secrets are not set (see the top of .github/workflows/release.yml)" >&2
  exit 1
fi
export AWS_DEFAULT_REGION="${AWS_DEFAULT_REGION:-auto}"
# R2 does not need the checksums newer AWS CLIs add to every request.
export AWS_REQUEST_CHECKSUM_CALCULATION=when_required AWS_RESPONSE_CHECKSUM_VALIDATION=when_required

endpoint="https://$R2_ACCOUNT_ID.r2.cloudflarestorage.com"
bucket=zerohead-downloads
fail() {
  echo "::error::$1" >&2
  exit 1
}

# The folder, every platform, before anything is asked of the bucket.
# `files` has each platform's file names, `sum` each file's checksum.
declare -A files sum
for p in "${platforms[@]}"; do
  files[$p]="$("$files_of" "$p" "$version" 2>/dev/null)" || fail "zerohead has no release for '$p'; nothing uploaded"
  latest_file="$dist/latest/$p"
  [ -f "$latest_file" ] || fail "$dist has no latest/$p; nothing uploaded"
  [ "$(sed -n 's/^version=//p' "$latest_file")" = "$version" ] || fail "the $p build in $dist is not version $version"
  [ "$(sed -n 's/^file=//p' "$latest_file")" = "${files[$p]}" ] || fail "latest/$p in $dist names '$(sed -n 's/^file=//p' "$latest_file")', not the files of $version"
  for f in ${files[$p]}; do
    sum[$f]="$(sed -n "/^file=$f\$/{n;s/^sha256=//p;}" "$latest_file")"
    [ -n "${sum[$f]}" ] || fail "latest/$p in $dist has no checksum for $f; nothing uploaded"
    archive="$dist/releases/$version/$f"
    [ -f "$archive" ] && [ -f "$archive.sha256" ] || fail "$dist has no $f with its checksum for $version"
    [ -f "$archive.signed" ] || fail "$dist has no signed statement for $f (scripts/release-sign.sh); nothing uploaded"
    [ "$(sed -n 's/^platform=//p' "$archive.signed")" = "$p" ] && [ "$(sed -n 's/^version=//p' "$archive.signed")" = "$version" ] &&
      [ "$(sed -n 's/^file=//p' "$archive.signed")" = "$f" ] && [ "$(sed -n 's/^sha256=//p' "$archive.signed")" = "${sum[$f]}" ] ||
      fail "the signed statement in $dist does not name $p, $f and checksum ${sum[$f]}; nothing uploaded"
  done
done
content_type() {
  case "$1" in
    *.tar.gz) echo application/gzip ;;
    *.zip) echo application/zip ;;
    *.apk) echo application/vnd.android.package-archive ;;
    *) echo application/octet-stream ;;
  esac
}
# The file the desktop app's updater takes, and how Tauri names the system.
update_file() {
  case "$1" in
    desktop-windows-x86_64) echo "zerohead-desktop-$version-windows-x86_64-setup.exe" ;;
    desktop-macos-aarch64) echo "zerohead-desktop-$version-macos-aarch64.app.tar.gz" ;;
    desktop-linux-x86_64) echo "zerohead-desktop-$version-linux-x86_64.AppImage" ;;
  esac
}
tauri_target() { sed 's/^desktop-//; s/^macos/darwin/' <<<"$1"; }
for p in "${platforms[@]}"; do
  f="$(update_file "$p")"
  if [ -n "$f" ]; then
    [ -s "$dist/releases/$version/$f.sig" ] || fail "missing $f.sig for the update from 0.41.0"
    [ -n "$(sed -n 's/^app_version=//p' "$dist/latest/$p")" ] || fail "missing app_version in latest/$p"
  fi
done

notes_file="$dist/releases/$version/notes.json"
notes_signed="$dist/releases/$version/notes.json.signed"
has_notes=0
if [ -f "$notes_file" ] || [ -f "$notes_signed" ]; then
  [ -f "$notes_file" ] || fail "$dist has notes.json.signed without notes.json; nothing uploaded"
  [ -f "$notes_signed" ] || fail "$dist has notes.json without notes.json.signed (scripts/release-sign.sh); nothing uploaded"
  [ "$(wc -c <"$notes_file")" -le 65536 ] || fail "$notes_file exceeds 64 KiB; nothing uploaded"
  notes_sum="$(sha256sum "$notes_file" | cut -d' ' -f1)"
  [ "$(sed -n '1p' "$notes_signed")" = "zerohead release notes" ] &&
    [ "$(sed -n 's/^version=//p' "$notes_signed")" = "$version" ] &&
    [ "$(sed -n 's/^file=//p' "$notes_signed")" = "notes.json" ] &&
    [ "$(sed -n 's/^sha256=//p' "$notes_signed")" = "$notes_sum" ] ||
    fail "the signed notes statement in $dist does not name version $version and checksum $notes_sum; nothing uploaded"
  has_notes=1
fi

s3() { aws s3 --endpoint-url "$endpoint" "$@"; }
# Whether an object is in the bucket: 0 when it is, 1 when it is not. Any other answer ends the
# upload, so that a failed question never looks like "not there".
there() {
  local out
  if out="$(aws s3api head-object --endpoint-url "$endpoint" --bucket "$bucket" --key "$1" 2>&1)"; then
    return 0
  fi
  case "$out" in
    *"(404)"* | *"Not Found"* | *NoSuchKey*) return 1 ;;
  esac
  fail "could not ask the bucket about $1: $out"
}
later() { # whether version $1 is later than version $2
  [ "$1" != "$2" ] && [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -n 1)" = "$1" ]
}
immutable() { # immutable <local file> <key> <content type>
  s3 cp "$1" "s3://$bucket/$2" --cache-control "public, max-age=31536000, immutable" --content-type "$3"
}

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
wait_all() {
  local pid failed=0
  for pid in "$@"; do
    wait "$pid" || failed=1
  done
  [ "$failed" -eq 0 ] || exit 1
}

# What each install command reads today. None yet means this is that platform's first release.
# Any platform already past this version stops the whole release.
pids=()
for p in "${platforms[@]}"; do
  (
    cur=""
    if there "latest/$p"; then
      cur="$(s3 cp "s3://$bucket/latest/$p" - | sed -n 's/^version=//p')"
      [ -n "$cur" ] || fail "latest/$p in the bucket names no version"
    fi
    if [ -n "$cur" ] && later "$cur" "$version"; then
      fail "latest/$p names $cur, later than $version; nothing uploaded"
    fi
    # An interruption between the two pointers leaves the JSON ahead.
    if [[ "$p" == desktop-* ]] && there "latest/$p.json"; then
      bridge="$(s3 cp "s3://$bucket/latest/$p.json" - | jq -er '.zerohead')" || fail "unreadable latest/$p.json"
      [[ "$bridge" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "invalid latest/$p.json"
      if later "$bridge" "$version"; then fail "latest/$p.json names $bridge, later than $version"; fi
    fi
    printf '%s' "$cur" >"$work/current-$p"
  ) &
  pids+=("$!")
done
wait_all "${pids[@]}"
declare -A current
for p in "${platforms[@]}"; do
  current[$p]="$(cat "$work/current-$p")"
done

# Each platform's files: the checksum first, then the signed statement, then the archive, uploaded
# in parallel across platforms (and notes alongside them). A platform whose archive is up already
# keeps what is published, and its published checksum is the one latest/ will name.
pids=()
for p in "${platforms[@]}"; do
  for f in ${files[$p]}; do
    (
      key="releases/$version/$f"
      archive="$dist/$key"
      if there "$key"; then
        was="$(s3 cp "s3://$bucket/$key.sha256" - | cut -d' ' -f1)"
        case "$was" in
          "" | *[!0-9a-f]*) fail "$key in the bucket has no readable checksum" ;;
        esac
        printf '%s' "$was" >"$work/published-$f"
        echo "$key was uploaded before; it is kept."
        exit 0
      fi
      immutable "$archive.sha256" "$key.sha256" "text/plain; charset=utf-8"
      immutable "$archive.signed" "$key.signed" "text/plain; charset=utf-8"
      if [ -f "$archive.sig" ]; then immutable "$archive.sig" "$key.sig" "text/plain; charset=utf-8"; fi
      immutable "$archive" "$key" "$(content_type "$f")"
      printf '%s' "${sum[$f]}" >"$work/published-$f"
    ) &
    pids+=("$!")
  done
done

if [ "$has_notes" -eq 1 ]; then
  (
    notes_key="releases/$version/notes.json"
    notes_signed_key="$notes_key.signed"
    if there "$notes_key"; then
      echo "$notes_key was uploaded before; it is kept."
    else
      immutable "$notes_signed" "$notes_signed_key" "text/plain; charset=utf-8"
      immutable "$notes_file" "$notes_key" "application/json; charset=utf-8"
    fi
  ) &
  pids+=("$!")
fi
wait_all "${pids[@]}"

# Then latest/, for every platform, from what is published. The updater's .json goes before
# latest/<platform>, so a version that latest/ names is finished.
pids=()
for p in "${platforms[@]}"; do
  f="$(update_file "$p")"
  if [ -n "$f" ]; then
    key="releases/$version/$f.sig"
    there "$key" || fail "published $f has no update signature"
    signature="$(s3 cp "s3://$bucket/$key" - | tr -d '\n')"
    [ -n "$signature" ] || fail "empty $key"
    app_version="$(sed -n 's/^app_version=//p' "$dist/latest/$p")"
    target="$(tauri_target "$p")"
    url="https://zerohead.app/download/releases/$version/$f"
    if [ "${current[$p]}" = "$version" ]; then
      s3 cp "s3://$bucket/latest/$p.json" - | jq -e --arg v "$version" --arg app "$app_version" \
        --arg target "$target" --arg url "$url" --arg sig "$signature" \
        '.version == $app and .zerohead == $v and .platforms[$target] == {url:$url,signature:$sig}' >/dev/null ||
        fail "latest/$p.json does not offer the signed update for $version"
    else
      jq -cn --arg v "$version" --arg app "$app_version" --arg date "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
        --arg target "$target" --arg url "$url" --arg sig "$signature" \
        '{version:$app,zerohead:$v,pub_date:$date,platforms:{($target):{url:$url,signature:$sig}}}' >"$work/$p.json"
      s3 cp "$work/$p.json" "s3://$bucket/latest/$p.json" \
        --cache-control "no-cache" --content-type "application/json; charset=utf-8"
    fi
  fi
  if [ "${current[$p]}" = "$version" ]; then
    echo "latest/$p names $version already."
  else
    (
      app_version="$(sed -n 's/^app_version=//p' "$dist/latest/$p")"
      printf 'version=%s\n' "$version" >"$work/latest-$p"
      [ -z "$app_version" ] || printf 'app_version=%s\n' "$app_version" >>"$work/latest-$p"
      for f in ${files[$p]}; do
        printf 'file=%s\nsha256=%s\n' "$f" "$(cat "$work/published-$f")" >>"$work/latest-$p"
      done
      s3 cp "$work/latest-$p" "s3://$bucket/latest/$p" \
        --cache-control "public, max-age=300" --content-type "text/plain; charset=utf-8"
    ) &
    pids+=("$!")
  fi
done
[ ${#pids[@]} -eq 0 ] || wait_all "${pids[@]}"
for p in "${platforms[@]}"; do
  for f in ${files[$p]}; do
    name="$p"
    case "$p" in desktop-*) name="${f/#zerohead-desktop-$version/desktop}" ;; esac
    printf 'sha256_%s=%s\n' "${name//[-.]/_}" "$(cat "$work/published-$f")" | tee -a "${GITHUB_OUTPUT:-/dev/null}"
  done
done
