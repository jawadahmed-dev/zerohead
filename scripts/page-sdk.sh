#!/usr/bin/env bash
set -euo pipefail
case "$RUNNER_OS" in
  Linux)
    sudo apt-get update -qq
    sudo apt-get install -y libwebkit2gtk-4.1-dev xvfb xauth dbus-x11 ;;
  Windows)
    nuget install Microsoft.Web.WebView2 -Version 1.0.3537.50 -Source https://api.nuget.org/v3/index.json -NonInteractive -DirectDownload -ExcludeVersion -OutputDirectory "$RUNNER_TEMP"
    echo "WEBVIEW2_SDK=$RUNNER_TEMP/Microsoft.Web.WebView2" >> "$GITHUB_ENV" ;;
esac
echo 'ZEROHEAD_BUILD_PAGE=1' >> "$GITHUB_ENV"
