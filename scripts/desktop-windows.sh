#!/usr/bin/env bash
# Builds the desktop app's setup program for Windows x64, on Windows in Git Bash, into a folder you
# name. It uploads nothing.
#
#   scripts/release-windows.sh <server folder> && scripts/desktop-windows.sh <server folder> <out folder>
#
# scripts/desktop-common.sh says how the out folder is laid out, and
# desktop/bundle/windows/installer.nsi is the setup program. It is not signed (plan/54 §11). Needs
# Windows with Git Bash, the MSVC build tools and Rust with `x86_64-pc-windows-msvc` and `llvm-tools`.
set -euo pipefail

server_dir="$(cd "${1:?usage: scripts/desktop-windows.sh <server folder> <out folder>}" && pwd)"
mkdir -p "${2:?usage: scripts/desktop-windows.sh <server folder> <out folder>}"
out="$(cd "$2" && pwd)"
# shellcheck source=scripts/desktop-common.sh
. "$(dirname "$0")/desktop-common.sh"
target=x86_64-pc-windows-msvc
case "$(uname -s)" in
  MINGW* | MSYS*) ;;
  *) echo "build the Windows app on Windows, in Git Bash" >&2; exit 1 ;;
esac

get_tauri_cli "$target"
carry_server "$server_dir" windows-x86_64 zerohead.exe
# The C runtime inside, as in the server, so the app needs no Visual C++ runtime.
export CARGO_TARGET_X86_64_PC_WINDOWS_MSVC_RUSTFLAGS="-C target-feature=+crt-static"
build_app "$target" nsis
scripts/check-windows-imports.sh "desktop/target/$target/release/zerohead-desktop.exe"

releases="$out/releases/$version"
mkdir -p "$releases"
cp "$(only "$bundles/nsis/*-setup.exe")" "$releases/$prefix-windows-x86_64-setup.exe"
finish "$out" windows-x86_64 windows-x86_64-setup.exe
