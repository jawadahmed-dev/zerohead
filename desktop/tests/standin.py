#!/usr/bin/env python3
"""Stands in for the server program: the commands of plan/55 §13, over a real `zerohead serve`.

Everything is in the folder $STANDIN: `real` names the real program, `port` the port, and the files
`installed`, `no-git`, `old` (no --json, as before the desktop app), `no-manager`, `broken` and
`refuse-uninstall` say how this computer is. It never touches a real service.
"""

import json
import os
import signal
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

ROOT = Path(os.environ["STANDIN"])
REAL = (ROOT / "real").read_text().strip()
PORT = int((ROOT / "port").read_text())
HOME = ROOT / "data"
ADDRESS = f"http://localhost:{PORT}"


def has(name):
    return (ROOT / name).exists()


def answers():
    try:
        with urllib.request.urlopen(f"{ADDRESS}/api/health", timeout=2) as answer:
            return json.load(answer)["version"]
    except OSError:
        return None


def pid():
    try:
        number = int((ROOT / "pid").read_text())
        state = Path(f"/proc/{number}/stat").read_text().rsplit(")", 1)[1].split()[0]
        return None if state == "Z" else number
    except (OSError, ValueError, IndexError):
        return None


def version():
    return subprocess.run([REAL, "--version"], capture_output=True, text=True).stdout.split()[-1]


def status():
    running = pid() is not None
    service = "no_manager" if has("no-manager") else "installed" if has("installed") else "not_installed"
    say(
        ok=True,
        version=version(),
        service=service,
        reason="systemd is not running" if has("no-manager") else None,
        running=running,
        ours=running and answers() is not None,
        answers=answers(),
        address=ADDRESS,
        port=PORT,
        home=str(HOME),
        program={"path": os.path.abspath(__file__), "version": version()} if has("installed") else None,
        git={"found": not has("no-git"), "path": None if has("no-git") else "/usr/bin/git"},
    )


def say(**answer):
    print(json.dumps(answer))
    sys.exit(0 if answer["ok"] else 1)


def stop():
    if number := pid():
        os.kill(number, signal.SIGTERM)
        for _ in range(100):
            if pid() is None:
                break
            time.sleep(0.1)


def install():
    print("Installing zerohead")
    if has("broken"):
        print("Job for zerohead.service failed.", file=sys.stderr)
        say(ok=False, error="The background service could not be started.")
    (ROOT / "installed").touch()
    if pid() is None:
        web = (ROOT / "web").read_text().strip()
        serve = [REAL, "serve", "--home", str(HOME), "--port", str(PORT), "--web-dir", web]
        with open(ROOT / "serve.log", "a") as log:
            process = subprocess.Popen(serve, stdout=log, stderr=log, start_new_session=True)
        (ROOT / "pid").write_text(str(process.pid))
        for _ in range(100):
            if answers():
                break
            time.sleep(0.1)
    status()


def main():
    args = sys.argv[1:]
    with open(ROOT / "calls.log", "a") as log:
        log.write(" ".join(args) + "\n")
    match args[:2]:
        case ["service", "status"]:
            status()
        case ["service", "install"]:
            install()
        case ["service", "uninstall"]:
            if has("refuse-uninstall"):
                say(ok=False, error="The background service could not be stopped.")
            stop()
            (ROOT / "installed").unlink(missing_ok=True)
            say(ok=True, home=str(HOME))
        case ["pair", *_]:
            json_wanted = "--json" in args
            if json_wanted and has("old"):
                sys.exit("error: unexpected argument '--json' found")
            place = ["--home", str(HOME), "--port", str(PORT)]
            said = subprocess.run([REAL, "pair", *place], capture_output=True, text=True).stdout
            if not json_wanted:
                print(said, end="")
                return
            code = said.split("Pairing code: ")[1].split()[0]
            say(ok=True, code=code, url=f"{ADDRESS}/pair#code={code}", port=PORT, expires_in_s=600)
        case ["restart", *_]:
            stop()
            install()
        case _:
            sys.exit(f"the stand-in does not know {args}")


main()
