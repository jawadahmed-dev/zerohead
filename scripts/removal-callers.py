"""Plan 61 F preflight. Print evidence from tracked files at a commit, never their contents.

Run at the repository root: python3 scripts/removal-callers.py [ref]. A hit may
be a test fixture, type check or comment. Look at it before retiring a method.
"""

import re
import subprocess
import sys
from collections import defaultdict


def git(*args):
    return subprocess.check_output(["git", *args], text=True)


ref = git("rev-parse", "--verify", "--end-of-options", (sys.argv[1] if len(sys.argv) > 1 else "HEAD") + "^{commit}").strip()
wire = git("show", f"{ref}:contract/generated/Methods.ts")
methods = set(re.findall(r'"([a-z_]+(?:\.[a-z_]+)+)": MethodDef', wire))
if len(methods) < 60 or "auth.login" not in methods:
    sys.exit("Could not read the generated method table")

old = ("web/", "desktop/", "crates/tui/")
clients = ("mobile/", "crates/client/", "crates/cli/", "connect/", "scripts/", "site/")
uses = defaultdict(set)
for line in git("grep", "-I", "-oE", r"[a-z_]+(\.[a-z_]+)+", ref, "--", "mobile", "crates", "connect", "web", "desktop",
                "scripts", "site", ":!*.md", ":!*.lock", ":!*.svg", ":!*.yaml").splitlines():
    _, path, name = line.split(":", 2)
    if name not in methods:
        continue
    if path.startswith(old):
        if ".test." not in path and "/e2e/" not in path and "/test/" not in path and "/tests/" not in path:
            uses[name].add(path.split("/")[0] if not path.startswith("crates/") else "tui")
    elif path.startswith(clients) or "/tests/" in path or "test" in path.lower():
        uses[name].add(path)

if not any(p.startswith("mobile/") for p in uses["bot_chats.send"]):
    sys.exit("Did not find the native chat caller; check paths and spelling")
print(ref, len(methods), "methods; literal references outside the server implementation")
for method in sorted(methods):
    paths = sorted(uses[method])
    if method.startswith(("assistants.", "standalone_chat.", "remotes.", "connect.", "devices.", "push.")) or not any(
        p.startswith(clients) and "test" not in p.lower() for p in paths
    ):
        print(method, *paths, sep="\n  ")
