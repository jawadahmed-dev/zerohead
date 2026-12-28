#!/usr/bin/env python3
"""Signs the file the desktop app's updater takes, for one system of a release folder.

    scripts/desktop-update-sign.py <release folder> <system>

Only the `sign_desktop_…` jobs of .github/workflows/release.yml run it. It writes <file>.sig beside the
setup program (Windows), the .app.tar.gz (macOS) or the AppImage (Linux), as `tauri signer sign` writes it:
a minisign signature in base64. scripts/release-upload.sh makes latest/desktop-<system>.json of it. Tauri's
own command is not used because the job that holds the key runs no code but ours and openssl.

    TAURI_SIGNING_PRIVATE_KEY           what `tauri signer generate` made, in base64
    TAURI_SIGNING_PRIVATE_KEY_PASSWORD  its password, may be empty
    ZEROHEAD_DESKTOP_UPDATE_KEY         the public key the apps are built with

With no private key it says so, writes nothing and succeeds: the installers are published all the same and
no app is offered an update. A private key that does not belong to the public one is an error and writes
nothing, as every app would refuse the update.
"""
import base64
import hashlib
import hmac
import os
import pathlib
import subprocess
import sys
import tempfile
import time

UPDATER_FILES = {
    "windows-x86_64": "windows-x86_64-setup.exe",
    "macos-aarch64": "macos-aarch64.app.tar.gz",
    "linux-x86_64": "linux-x86_64.AppImage",
}
# The fixed bytes before the 32 of an Ed25519 key in DER, private (PKCS#8) and public.
PRIVATE_DER = bytes.fromhex("302e020100300506032b657004220420")
PUBLIC_DER = bytes.fromhex("302a300506032b6570032100")


def fail(words):
    print(f"::error::{words}", file=sys.stderr)
    sys.exit(1)


def second_line(text, what):
    """The base64 line of a minisign file that is itself in base64."""
    try:
        return base64.b64decode(base64.b64decode(text.strip(), validate=True).decode().splitlines()[1], validate=True)
    except (ValueError, IndexError):
        fail(f"{what} is not a key made by `tauri signer generate`; nothing was signed")


def scrypt_sizes(ops, mem):
    """N and p of libsodium's scrypt for its two limits (r is 8)."""
    ops = max(ops, 32768)
    most = ops // 32 if ops < mem // 32 else mem // 1024
    log = next(n for n in range(1, 64) if 1 << n > most // 2)
    p = 1 if ops < mem // 32 else min(ops // 4 >> log, 0x3FFFFFFF) // 8
    return 1 << log, p


def read_private(text, password):
    """The key's number, its 32-byte seed and its public half."""
    raw = second_line(text, "TAURI_SIGNING_PRIVATE_KEY")
    if len(raw) != 158 or raw[:2] != b"Ed" or raw[4:6] != b"B2":
        fail("TAURI_SIGNING_PRIVATE_KEY is not a minisign key; nothing was signed")
    secret = raw[54:]
    if raw[2:4] == b"Sc":
        n, p = scrypt_sizes(int.from_bytes(raw[38:46], "little"), int.from_bytes(raw[46:54], "little"))
        stream = hashlib.scrypt(password.encode(), salt=raw[6:38], n=n, r=8, p=p, maxmem=n * 1024 * 2 + (1 << 20), dklen=104)
        secret = bytes(a ^ b for a, b in zip(secret, stream))
    number, key, check = secret[:8], secret[8:72], secret[72:]
    if not hmac.compare_digest(hashlib.blake2b(b"Ed" + number + key, digest_size=32).digest(), check):
        fail("TAURI_SIGNING_PRIVATE_KEY_PASSWORD is not the password of the key; nothing was signed")
    return number, key[:32], key[32:]


def main():
    if len(sys.argv) != 3 or sys.argv[2] not in UPDATER_FILES:
        fail("usage: scripts/desktop-update-sign.py <release folder> <" + "|".join(UPDATER_FILES) + ">")
    dist, system = pathlib.Path(sys.argv[1]), sys.argv[2]
    private = os.environ.get("TAURI_SIGNING_PRIVATE_KEY", "")
    if not private.strip():
        print("TAURI_SIGNING_PRIVATE_KEY is not set: no app is offered this version as an update.")
        return
    fields = dict(line.split("=", 1) for line in (dist / "latest" / f"desktop-{system}").read_text().splitlines())
    file = dist / "releases" / fields["version"] / f"zerohead-desktop-{fields['version']}-{UPDATER_FILES[system]}"
    number, seed, public = read_private(private, os.environ.get("TAURI_SIGNING_PRIVATE_KEY_PASSWORD", ""))
    known = os.environ.get("ZEROHEAD_DESKTOP_UPDATE_KEY", "")
    if not known.strip():
        fail("ZEROHEAD_DESKTOP_UPDATE_KEY is not set, so no app can check an update; nothing was signed")
    if second_line(known, "ZEROHEAD_DESKTOP_UPDATE_KEY") != b"Ed" + number + public:
        fail("TAURI_SIGNING_PRIVATE_KEY does not belong to ZEROHEAD_DESKTOP_UPDATE_KEY; nothing was signed")

    os.umask(0o077)
    with tempfile.TemporaryDirectory() as folder:
        folder = pathlib.Path(folder)
        (folder / "key").write_bytes(PRIVATE_DER + seed)
        (folder / "public").write_bytes(PUBLIC_DER + public)

        def sign(message):
            (folder / "message").write_bytes(message)
            tool = ["openssl", "pkeyutl", "-rawin", "-keyform", "DER", "-in", folder / "message"]
            subprocess.run([*tool, "-sign", "-inkey", folder / "key", "-out", folder / "signature"], check=True, capture_output=True)
            # What was just made must verify, or it is not published.
            subprocess.run([*tool, "-verify", "-pubin", "-inkey", folder / "public", "-sigfile", folder / "signature"], check=True, capture_output=True)
            return (folder / "signature").read_bytes()

        digest = hashlib.blake2b()
        with open(file, "rb") as data:
            while part := data.read(1 << 20):
                digest.update(part)
        # The app's version is in what is signed, so an old file cannot pass for a new version.
        comment = f"timestamp:{int(time.time())}\tfile:{file.name}\tversion:{fields['app_version']}"
        try:
            signature = sign(digest.digest())
            whole = sign(signature + comment.encode())
        except subprocess.CalledProcessError as error:
            fail(f"openssl could not sign: {error.stderr.decode(errors='replace').strip()}")
    text = "untrusted comment: signature from tauri secret key\n"
    text += base64.b64encode(b"ED" + number + signature).decode() + f"\ntrusted comment: {comment}\n"
    text += base64.b64encode(whole).decode() + "\n"
    pathlib.Path(f"{file}.sig").write_text(base64.b64encode(text.encode()).decode())
    os.chmod(f"{file}.sig", 0o644)
    print(f"Signed {file.name} for the app's updater (app {fields['app_version']}).")


main()
