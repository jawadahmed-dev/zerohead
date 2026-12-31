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
retained = {"standalone_chat." + m for m in ("list", "get", "attachments", "ui_blocks", "delete")}
retained.update("push." + m for m in ("subscribe", "unsubscribe", "set_live", "test"))
candidates = {"assistants." + m for m in ("create_thread", "list_threads", "send_message", "update_thread", "promote_to_task")}
candidates.update("standalone_chat." + m for m in ("create", "send", "cancel", "update", "resolve_ui_block"))
candidates.update("remotes." + m for m in ("add_by_code", "list", "remove", "rename"))
candidates.update(("connect.account", "connect.pair_start", "connect.pair_cancel", "push.public_key"))
uses = defaultdict(set)
for line in git("grep", "-I", "-oE", r"[a-z_]+(\.[a-z_]+)+", ref, "--", "mobile", "crates", "connect", "web", "desktop",
                "scripts", "site", ":!*.md", ":!*.lock", ":!*.svg", ":!*.yaml").splitlines():
    _, path, name = line.split(":", 2)
    if path == "scripts/removal-callers.py" or (name not in methods and name not in candidates):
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

missing = retained - methods
# The tests must keep asking for the retired names to prove the server refuses them.
# Journey 2 signs in on a released binary before upgrading it. Keep every other hit fatal.
expected = {
    'crates/server/tests/api.rs': {name for name in candidates if name.startswith(('remotes.', 'connect.', 'push.'))},
    'crates/server/tests/old_chats.rs': {name for name in candidates if name.startswith(('assistants.', 'standalone_chat.'))},
    'crates/server/tests/managed_browser.rs': {'standalone_chat.create'},
    'crates/server/tests/slash.rs': {'assistants.create_thread'},
    'crates/server/tests/account.rs': {'connect.account', 'connect.pair_start'},
    'crates/server/tests/connect.rs': {'connect.account', 'connect.pair_start', 'connect.pair_cancel', 'remotes.list'},
    'mobile/shared/src/jvmTest/kotlin/app/zerohead/mobile/account/JourneysEndToEndTest.kt': {'connect.account'},
}
stale = {}
for name in sorted(candidates - methods):
    for path in sorted(uses[name]):
        if name in expected.get(path, set()):
            print('Upgrade or refusal test:', name, path)
        else:
            stale.setdefault(name, []).append(path)
if missing or stale:
    sys.exit(f"Missing retained methods: {sorted(missing)}; references to removed methods: {stale}")
