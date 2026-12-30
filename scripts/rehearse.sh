#!/usr/bin/env bash
# Runs only with disposable keys, a local directory and a read-only workflow.
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
case "$1" in
  sign)
    export RELEASE_SIGNING_KEY
    RELEASE_SIGNING_KEY=$(openssl genpkey -algorithm ed25519)
    if [ "$PLATFORM" = android ]; then
      export ANDROID_KEYSTORE_PASSWORD ANDROID_KEYSTORE CERTIFICATE
      ANDROID_KEYSTORE_PASSWORD=$(openssl rand -hex 18)
      keytool -genkeypair -keystore "$work/test.p12" -alias zerohead -keyalg RSA -dname CN=test \
        -storepass:env ANDROID_KEYSTORE_PASSWORD
      ANDROID_KEYSTORE=$(base64 -w0 "$work/test.p12")
      CERTIFICATE=$(keytool -exportcert -keystore "$work/test.p12" -alias zerohead \
        -storepass:env ANDROID_KEYSTORE_PASSWORD | sha256sum | cut -d' ' -f1)
      scripts/release-android.sh unsigned/androidApp-release-unsigned.apk dist
      mv dist signed
    else
      scripts/release-sign.sh dist "$PLATFORM"
      if [[ "$PLATFORM" == desktop-* ]]; then
        python3 - "$work" "${PLATFORM#desktop-}" <<'PY'
import os, pathlib, runpy, subprocess, sys
make = runpy.run_path('scripts/test-desktop-update-sign.py')['make_key']
private, public, *_ = make(pathlib.Path(sys.argv[1]), '')
subprocess.run(['scripts/desktop-update-sign.py', 'dist', sys.argv[2]], check=True,
               env=dict(os.environ, TAURI_SIGNING_PRIVATE_KEY=private, ZEROHEAD_DESKTOP_UPDATE_KEY=public))
PY
      else
        test -s "dist/releases/$VERSION/notes.json.signed"
      fi
      dest="signed/releases/$VERSION"
      mkdir -p "$dest"
      mv dist/releases/"$VERSION"/*.sig* "$dest/"
    fi ;;
  upload)
    export BUCKET_DIR="$work/bucket" R2_ACCOUNT_ID=test AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test
    # A function shadows the CLI even if the stand-in is missing.
    aws() { bash scripts/stand-in-bucket.sh "$@"; }
    export -f aws
    scripts/release-upload.sh dist "$VERSION" "$PLATFORM"
    cmp "dist/latest/$PLATFORM" "$BUCKET_DIR/latest/$PLATFORM"
    if [[ "$PLATFORM" == desktop-* ]]; then
      jq -e --arg v "$VERSION" '.zerohead == $v and .version == $v' "$BUCKET_DIR/latest/$PLATFORM.json"
    fi
    echo "latest/$PLATFORM at $(date -u +%FT%TZ)" ;;
  github)
    gh() {
      case "$*" in
        'release view '*) return 1 ;;
        'release create '*) cp "${@: -1}" "$GITHUB_STEP_SUMMARY" ;;
        *) return 2 ;;
      esac
    }
    export -f gh
    scripts/release-github.sh "$VERSION" dist/notes-current.md
    test "$(grep -c '^| \[zerohead-' "$GITHUB_STEP_SUMMARY")" = 8 ;;
  *) exit 2 ;;
esac
