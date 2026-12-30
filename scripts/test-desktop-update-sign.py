#!/usr/bin/env python3
"""Tests scripts/desktop-update-sign.py with keys made when it runs, in the form `tauri signer generate`
gives them. openssl checks the signatures. It contacts nothing.

    scripts/test-desktop-update-sign.py
"""
import base64
import hashlib
import os
import pathlib
import subprocess
import sys
import tempfile

script = pathlib.Path(__file__).with_name("desktop-update-sign.py")
failures = 0


def check(name, ok, said=""):
    global failures
    print(("PASS " if ok else "FAIL ") + name)
    if not ok:
        failures += 1
        print("  | " + said)


def wrap(comment, raw):
    return base64.b64encode(f"untrusted comment: {comment}\n{base64.b64encode(raw).decode()}\n".encode()).decode()


def make_key(folder, password):
    """A key pair as Tauri writes it: the private and the public text, and the public half in DER."""
    der = subprocess.run(["openssl", "genpkey", "-algorithm", "ed25519", "-outform", "DER"], check=True, capture_output=True).stdout
    public = subprocess.run(["openssl", "pkey", "-inform", "DER", "-pubout", "-outform", "DER"], input=der, check=True, capture_output=True).stdout
    number, key, salt = os.urandom(8), der[-32:] + public[-32:], os.urandom(32)
    secret = number + key + hashlib.blake2b(b"Ed" + number + key, digest_size=32).digest()
    ops, mem = 1048576, 33554432
    stream = hashlib.scrypt(password.encode(), salt=salt, n=32768, r=8, p=1, maxmem=1 << 27, dklen=104)
    raw = b"EdScB2" + salt + ops.to_bytes(8, "little") + mem.to_bytes(8, "little") + bytes(a ^ b for a, b in zip(secret, stream))
    path = folder / f"{number.hex()}.der"
    path.write_bytes(public)
    return wrap("rsign encrypted secret key", raw), wrap("minisign public key", b"Ed" + number + public[-32:]), number, path


def main(folder):
    folder = pathlib.Path(folder)
    releases = folder / "dist" / "releases" / "0.2.0"
    releases.mkdir(parents=True)
    (folder / "dist" / "latest").mkdir()
    (folder / "dist" / "latest" / "desktop-linux-x86_64").write_text("version=0.2.0\napp_version=0.7.0\n")
    file = releases / "zerohead-desktop-0.2.0-linux-x86_64.AppImage"
    file.write_bytes(os.urandom(100000))
    sig = pathlib.Path(f"{file}.sig")

    def run(private, password, public):
        sig.unlink(missing_ok=True)
        env = {k: v for k, v in os.environ.items() if not k.startswith(("TAURI_", "ZEROHEAD_"))}
        env.update({"TAURI_SIGNING_PRIVATE_KEY": private, "TAURI_SIGNING_PRIVATE_KEY_PASSWORD": password, "ZEROHEAD_DESKTOP_UPDATE_KEY": public})
        done = subprocess.run([sys.executable, script, folder / "dist", "linux-x86_64"], env=env, capture_output=True, text=True)
        return done.returncode, done.stdout + done.stderr

    def verifies(der, message, signature):
        (folder / "m").write_bytes(message)
        (folder / "s").write_bytes(signature)
        return subprocess.run(["openssl", "pkeyutl", "-verify", "-rawin", "-pubin", "-keyform", "DER", "-inkey", der, "-in", folder / "m", "-sigfile", folder / "s"], capture_output=True).returncode == 0

    for password in ("a password", ""):
        private, public, number, der = make_key(folder, password)
        code, said = run(private, password, public)
        check(f"a key with {'a' if password else 'an empty'} password signs", code == 0 and sig.exists(), said)
        lines = base64.b64decode(sig.read_text()).decode().splitlines()
        raw = base64.b64decode(lines[1])
        comment = lines[2].removeprefix("trusted comment: ")
        check("the signature is minisign's kind for whole files, with the key's number", raw[:2] == b"ED" and raw[2:10] == number and len(raw) == 74)
        check("openssl verifies it over the file", verifies(der, hashlib.blake2b(file.read_bytes()).digest(), raw[10:]))
        check("and the comment with it", verifies(der, raw[10:] + comment.encode(), base64.b64decode(lines[3])))
        check("the comment names the file and the app's version", comment.endswith(f"\tfile:{file.name}\tversion:0.7.0"), comment)

    code, said = run("", "", public)
    check("a missing key stops publication", code != 0 and not sig.exists() and "::error::" in said, said)
    other = make_key(folder, "")
    for name, args in {
        "a wrong password": (private, "wrong", public),
        "a public key of another pair": (private, "", other[1]),
        "no public key": (private, "", ""),
        "something that is no key": ("bm90IGEga2V5", "", public),
    }.items():
        code, said = run(*args)
        check(f"{name} signs nothing and fails", code != 0 and not sig.exists() and "::error::" in said and "Traceback" not in said, said)

    if failures:
        sys.exit(f"{failures} check(s) failed.")
    print("All desktop-update-sign checks passed.")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as folder:
        main(folder)
