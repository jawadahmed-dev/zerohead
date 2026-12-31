#!/usr/bin/env python3
"""How long the desktop app takes from its start until Today can be used, beside an older release.

    python scripts/desktop-start.py --old <installer of a release> --sha256 <its hash> \
        --new <folder of the packed app> --server <zerohead of this branch> --out <folder>

It looks at the screen only, so both apps are measured the same way: a start is over with the first
picture that is the finished one (`done`). Each app has a zerohead of its own with the same company, in a
temporary home. The starts take turns. The first one after installing is counted apart.

Only for a clean machine such as GitHub's (.github/workflows/desktop-build.yml, input `start`), because the
old app installs itself and its background service there. Never where somebody uses zerohead.
Needs: pip install mss numpy pillow psutil websocket-client, and openssl.
"""
import argparse, hashlib, hmac, io, json, os, pathlib, platform, shutil, signal, socket, sqlite3, ssl, statistics, subprocess, sys, tempfile, threading, time, uuid

import mss, numpy, psutil
from PIL import Image
from websocket import create_connection

WINDOWS, MAC = os.name == "nt", sys.platform == "darwin"
MESSAGES = 2000
# How much of what the app drew may still differ from the finished picture: the team breathes and blinks.
NEARLY = 0.04
QUIET, LONGEST = 3.0, 60.0


def port():
    while True:
        with socket.socket() as one:
            one.bind(("127.0.0.1", 0))
            if one.getsockname()[1] != 4747:
                return one.getsockname()[1]


class Api:
    """One signed-in connection to a zerohead."""
    def __init__(self, at, credential):
        self.socket, self.count = create_connection(f"ws://127.0.0.1:{at}/ws", timeout=30), 0
        # Only the 0.41.0 comparison app has a paired device. Re-read access on each new connection.
        if isinstance(credential, pathlib.Path):
            access = json.loads((credential / 'access.json').read_text())
            url = f'http://127.0.0.1:{at}'
            nonce = os.urandom(32).hex()
            proof = self('auth.challenge', nonce=nonce)['proof']
            message = f'zerohead-access-v1\n{url}\n{nonce}'.encode()
            if access['url'] != url or not hmac.compare_digest(proof, hmac.digest(access['proof_key'].encode(), message, 'sha256').hex()):
                self.socket.close()
                raise RuntimeError('The local server did not prove its address')
            credential = access['token']
        self("auth.login", token=credential)

    def __call__(self, method, **params):
        self.count += 1
        self.socket.send(json.dumps({"id": str(self.count), "method": method, "params": params}))
        while True:
            said = json.loads(self.socket.recv())
            if said.get("id") == str(self.count):
                if not said["ok"]:
                    raise RuntimeError(f"{method}: {said['error']}")
                return said["result"]


def seed(api, home):
    """A company at rest: nothing runs, because its tool is not connected, and that needs the owner."""
    company = api("companies.create", name="Northgate Press")["company"]["id"]
    who = [api("agents.create", company_id=company, name=name, title=title, adapter="claude_code", adapter_config={})["agent"]["id"]
           for name, title in (("Ada", "Lead"), ("Milo", "Writer"), ("Nia", "Research"))]
    for at, title in enumerate(["Send the October invoices", "Rewrite the returns page", "Compare cotton paper suppliers", "Answer the wedding fair",
                                "Order the parts", "Plan the spring catalogue", "Check the new label", "Thank the first customers"]):
        api("tasks.create", company_id=company, title=title, assignee_agent_id=who[at % 3])
    chat = api("bot_chats.open", company_id=company, agent_id=who[0])["bot"]["task_id"]
    file = next(pathlib.Path(home).glob("companies/*/company.sqlite"))
    with sqlite3.connect(file, timeout=30) as db:
        begin = int(time.time() * 1000) - (MESSAGES + 100) * 60_000
        db.executemany("insert into task_comments(id, task_id, author, body, created_at) values (?, ?, ?, ?, ?)", [
            (str(uuid.uuid4()), chat, "user" if i % 2 == 0 else f"agent:{who[0]}",
             f"What about batch {i}?" if i % 2 == 0 else f"Answer {i}. The first line says what it is.\n\nThe second has the **reason** and a list:\n\n- one thing\n- another thing\n\nThis closes answer {i}.",
             begin + i * 60_000) for i in range(MESSAGES)])


def refusing_connect(folder):
    """Where the measured app looks for Connect: TLS as in life, with a certificate nobody trusts."""
    key, cert = folder / "key.pem", folder / "cert.pem"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", str(key), "-out", str(cert), "-days", "2", "-subj", "/CN=nobody"],
                   check=True, capture_output=True, env={**os.environ, "MSYS_NO_PATHCONV": "1"})
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert, key)
    listener = socket.create_server(("127.0.0.1", int(os.environ["ZEROHEAD_MEASURE_PORT"])))

    def serve():
        while True:
            one, _ = listener.accept()
            try:
                one.settimeout(5)
                context.wrap_socket(one, server_side=True).close()
            except OSError:
                one.close()
    threading.Thread(target=serve, daemon=True).start()


class App:
    def __init__(self, name, command, env, helpers=()):
        self.name, self.command, self.env, self.helpers = name, command, {**os.environ, **env}, helpers
        self.process, self.log = None, open(OUT / f"{name}.log", "ab")

    def start(self):
        self.before = {p.pid for p in psutil.process_iter()}
        self.process = subprocess.Popen(self.command, env=self.env, stdout=self.log, stderr=self.log, start_new_session=not WINDOWS)

    def processes(self):
        """The app and everything it started. A Mac's web views belong to nobody, so they are known by when they came."""
        root = psutil.Process(self.process.pid)
        all = [root, *root.children(recursive=True)]
        if MAC:
            all += [p for p in psutil.process_iter(["name"]) if p.pid not in self.before and p not in all and (p.info["name"] or "").startswith("com.apple.WebKit")]
        return all

    def memory(self):
        """What would be free again without it, in MB: shared parts are counted once or not at all."""
        total = 0
        for p in self.processes():
            try:
                if MAC:
                    said = subprocess.run(["sudo", "footprint", "-f", "bytes", str(p.pid)], capture_output=True, text=True).stdout
                    total += next(int(line.split("phys_footprint:")[1].split()[0]) for line in said.splitlines() if "phys_footprint:" in line)
                else:
                    full = p.memory_full_info()
                    total += full.uss if WINDOWS else full.pss
            except (psutil.Error, StopIteration):
                pass
        return round(total / 1_000_000)

    def stop(self):
        if self.process is None:
            return
        try:
            all = self.processes()
        except psutil.NoSuchProcess:
            return
        for p in all:
            try:
                p.terminate()
            except psutil.Error:
                pass
        for p in psutil.wait_procs(all, timeout=8)[1]:
            try:
                p.kill()
            except psutil.Error:
                pass
        time.sleep(1.5)


class Screen:
    def __init__(self):
        self.mss = mss.MSS()
        self.all = self.mss.monitors[1]

    def grab(self):
        # A frame that is told apart needs no more than every third point.
        return numpy.asarray(self.mss.grab(self.all))[::3, ::3, :3].astype(numpy.int16)

    def save(self, picture, name):
        Image.fromarray(picture[:, :, ::-1].astype(numpy.uint8)).save(OUT / f"{name}.png")


def differs(one, other):
    return numpy.abs(one - other).max(axis=2) > 24


def measure(app, screen, name):
    """Starts the app and gives when its window came and when Today was finished, in seconds."""
    empty = screen.grab()
    frames, begin = [], time.perf_counter()
    app.start()
    moved = begin
    while True:
        picture = screen.grab()
        now = time.perf_counter()
        if not frames or differs(picture, frames[-1][1]).mean() > 0.004:
            moved = now
        frames.append((now - begin, picture))
        if app.process.poll() is not None:
            raise RuntimeError(f"{app.name} ended with {app.process.returncode}")
        if differs(picture, empty).mean() > 0.15 and now - moved > QUIET or now - begin > LONGEST:
            break
    last = frames[-1][1]
    drawn = differs(last, empty)
    # The clock of the system's own bars is not the app.
    drawn[:12] = drawn[-20:] = False
    size = drawn.sum()
    away = [(differs(picture, last) & drawn).sum() / size for _, picture in frames]
    done = next(i for i in range(len(frames)) if max(away[i:]) < NEARLY)
    window = next(i for i, (_, picture) in enumerate(frames) if (differs(picture, empty) & drawn).sum() / size > 0.5)
    screen.save(frames[done][1], f"{name}-done")
    screen.save(frames[max(done - 1, 0)][1], f"{name}-before")
    screen.save(last, f"{name}-last")
    rows, columns = numpy.where(drawn)
    app.corner = (int(numpy.percentile(columns, 0.5)) * 3, int(numpy.percentile(rows, 0.5)) * 3)
    with open(OUT / f"{name}.txt", "w") as course:
        # How much of the finished picture was still missing, at every look.
        course.writelines(f"{at:.3f} {left:.3f}\n" for (at, _), left in zip(frames, away))
    return {"window": round(frames[window][0], 2), "done": round(frames[done][0], 2), "looks": round(len(frames) / frames[-1][0])}


def open_chat(app, screen):
    """Presses the first teammate in the sidebar, which stands higher in the new app."""
    from pynput.mouse import Button, Controller
    mouse = Controller()
    x, y = screen.all["left"] + app.corner[0] + 130, screen.all["top"] + app.corner[1]
    down = 199 if app.name == "new" else 308
    # Twice, because the first press may only bring the window forward.
    for _ in range(2):
        mouse.position = (x, y + down)
        time.sleep(0.4)
        mouse.click(Button.left)
        time.sleep(2)
    time.sleep(8)


def busy(servers, seconds):
    """What a day brings, for the zerohead of each app: every ten seconds a task changes, and each minute there is a message in the chat."""
    begin, apis = time.time(), [Api(at, token) for at, token in servers]
    found = []
    for api in apis:
        company = api("companies.list")["companies"][0]["id"]
        found.append((company, api("tasks.list", company_id=company)["tasks"], api("bot_chats.list", company_id=company)["bots"][0]["task_id"]))
    for step in range(seconds // 10):
        for api, (company, tasks, chat) in zip(apis, found):
            one = [task for task in tasks if task["kind"] == "work"][step % 8]
            api("tasks.update", company_id=company, task_id=one["id"], priority=("low", "high")[step // 8 % 2])
            if step % 6 == 0:
                page = api("bot_chats.entries", company_id=company, task_id=chat)
                api("bot_chats.send", company_id=company, task_id=chat, generation=page["chat"]["generation"], key=str(uuid.uuid4()), body=f"And **batch {step}**?\n\n- one\n- two")
        time.sleep(max(0, begin + (step + 1) * 10 - time.time()))
    for api in apis:
        api.socket.close()


def smooth_once(app, screen, name, flags):
    """How long the window's thread is held by what people do most, the first and the second time (`Held.kt`)."""
    from pynput.keyboard import Controller as Keys, Key
    from pynput.mouse import Button, Controller
    mouse, keys = Controller(), Keys()
    held = OUT / f"held-{name.replace(' ', '-')}.txt"
    # This one counts after the app's own settings, which name a collector already.
    app.env["_JAVA_OPTIONS"] = f"-Dzerohead.held={held.as_posix()} {flags}"
    measure(app, screen, f"{name}-start")
    left, top = screen.all["left"] + app.corner[0], screen.all["top"] + app.corner[1]
    command = Key.cmd if MAC else Key.ctrl

    def go(down):
        mouse.position = (left + 130, top + down)
        time.sleep(0.2)
        mouse.click(Button.left)

    def scroll():
        mouse.position = (left + 560, top + 420)
        for at in range(60):
            mouse.scroll(0, 2 if at < 40 else -2)
            time.sleep(0.03)

    def dialog():
        with keys.pressed(command):
            keys.press("n")
            keys.release("n")
        time.sleep(1.5)
        keys.press(Key.esc)
        keys.release(Key.esc)

    def write():
        mouse.position = (left + 560, top + 745)
        mouse.click(Button.left)
        for letter in "is the first batch ready to be sent":
            keys.press(letter)
            keys.release(letter)
            time.sleep(0.05)

    # The window may only have come forward with the first press.
    go(84)
    time.sleep(8)
    marks = []
    for turn in ("first", "second"):
        for what, act in (("open a chat", lambda: go(199)), ("scroll the long chat", scroll), ("type", write), ("open a dialog", dialog), ("open Tasks", lambda: go(112)), ("back to Today", lambda: go(84))):
            begin = time.time() * 1000
            act()
            time.sleep(2.5)
            marks.append((what, turn, begin, time.time() * 1000))
            if name.endswith("-0"):
                screen.save(screen.grab(), f"{name}-{turn}-{what}")
    # Long work: through hundreds of messages with Markdown that were never drawn.
    go(199)
    time.sleep(3)
    begin = time.time() * 1000
    mouse.position = (left + 560, top + 420)
    for at in range(1200):
        mouse.scroll(0, 3)
        time.sleep(0.025)
    time.sleep(3)
    marks.append(("through the long chat", "once", begin, time.time() * 1000))
    if name.endswith("-0"):
        screen.save(screen.grab(), f"{name}-through")
    time.sleep(1)
    app.stop()
    del app.env["_JAVA_OPTIONS"]
    spent = [tuple(map(float, line.split())) for line in held.read_text().splitlines() if line.count(" ") == 1]
    return {(what, turn): [took for at, took in spent if begin <= at <= end and took > 2] for what, turn, begin, end in marks}


def smooth(app, screen, result, times=3):
    """The middle one of [times] for each way to start it."""
    ways = {"as it is": "", "full compiler": "-XX:TieredStopAtLevel=4"}
    lines = ["| | " + " | ".join(f"{way}: longest | over 16 ms | over 50 ms | in all" for way in ways) + " |", "|---" * (4 * len(ways) + 1) + "|"]
    got = {way: [smooth_once(app, screen, f"{way}-{at}", flags) for at in range(times)] for way, flags in ways.items()}
    for mark in got["as it is"][0]:
        row = f"| {', '.join(mark)} "
        for way in ways:
            runs = [one[mark] or [0] for one in got[way]]
            longest = statistics.median(max(one) for one in runs)
            share = [sum(t > most for one in runs for t in one) / sum(map(len, runs)) for most in (16, 50)]
            whole = statistics.median(sum(one) for one in runs) / 1000
            row += f"| {longest:.0f} ms | {share[0]:.0%} | {share[1]:.1%} | {whole:.2f} s "
            result.setdefault("smooth", []).append([way, *mark, [round(max(one)) for one in runs], *share, round(whole, 2)])
        lines.append(row + "|")
    (OUT / "smooth.md").write_text("\n".join(lines) + "\n")
    print("\n".join(lines), flush=True)


def resting(app, seconds=20):
    """How many processors it keeps busy while nobody does anything."""
    def used():
        """What each of them has used. One that comes or ends meanwhile counts from or up to there."""
        if not MAC:
            found = {}
            for p in app.processes():
                try:
                    found[p.pid] = sum(p.cpu_times()[:2])
                except psutil.Error:
                    pass
            return found
        # The web views of a Mac belong to the system, which only `ps` may ask.
        said = subprocess.run(["ps", "-o", "pid=,time=", "-p", ",".join(str(p.pid) for p in app.processes())], capture_output=True, text=True).stdout
        return {int(pid): sum(float(part) * 60 ** at for at, part in enumerate(reversed(spent.split(":")))) for pid, spent in map(str.split, said.splitlines())}
    total, last = 0.0, used()
    for _ in range(seconds):
        time.sleep(1)
        now = used()
        total += sum(spent - last.get(pid, 0) for pid, spent in now.items())
        last = now
    return round(total / seconds, 2)


def threads(app, seconds=10):
    """Which threads are busy, on Linux, where they have names."""
    def used():
        found = {}
        for p in app.processes():
            for one in pathlib.Path(f"/proc/{p.pid}/task").glob("*"):
                words = (one / "stat").read_text().rsplit(")", 1)
                found[one.name] = (words[0].split("(", 1)[1], sum(map(int, words[1].split()[11:13])))
        return found
    before = used()
    time.sleep(seconds)
    busy = [(round((spent - before.get(at, (name, 0))[1]) / os.sysconf("SC_CLK_TCK") / seconds, 3), name) for at, (name, spent) in used().items()]
    return [one for one in sorted(busy, reverse=True) if one[0] > 0.004][:8]


def why(old, new, screen, result):
    """What keeps the app busy while nobody does anything, on Today."""
    fps = f"-Dskiko.fps.enabled=true -Dskiko.fps.periodSeconds=5 -Dzerohead.held={(OUT / 'rest.txt').as_posix()}"
    ways = {"as it is": fps, "characters still": f"{fps} -Dzerohead.still=true"}
    rows = []
    measure(old, screen, "why-old")
    time.sleep(10)
    rows.append(["0.41.0", resting(old, 60), ""])
    old.stop()
    for name, flags in ways.items():
        new.env["JAVA_TOOL_OPTIONS"] = flags
        begin = new.log.tell()
        measure(new, screen, f"why-{name}")
        time.sleep(10)
        row = [name, resting(new, 60), threads(new) if sys.platform == "linux" else ""]
        new.stop()
        with open(new.log.name, "rb") as log:
            log.seek(begin)
            row.append([line for line in log.read().decode(errors="replace").splitlines() if "FPS " in line or "drawn by" in line][-4:])
        rows.append(row)
        print("why", row, flush=True)
    del new.env["JAVA_TOOL_OPTIONS"]
    new.command.append("--hidden")
    new.start()
    time.sleep(20)
    screen.save(screen.grab(), "why-hidden")
    rows.append(["hidden", resting(new), ""])
    new.stop()
    new.command.pop()
    result["why"] = rows
    print("why", rows, flush=True)


def main():
    global OUT
    want = argparse.ArgumentParser()
    for name in ("old", "sha256", "new", "server", "out"):
        want.add_argument(f"--{name}", required=True)
    want.add_argument("--starts", type=int, default=10)
    want.add_argument("--rest", type=int, default=0, help="minutes that both stay open at the end, for their memory")
    want.add_argument("--why", action="store_true", help="only what keeps the apps busy at rest, and how long people wait for a picture")
    said = want.parse_args()
    if os.environ.get("GITHUB_ACTIONS") != "true":
        sys.exit("Only on a clean machine: the old app installs itself.")
    OUT = pathlib.Path(said.out).resolve()
    OUT.mkdir(parents=True, exist_ok=True)
    # Without links in it: the service of a Mac is known by the real path.
    work = pathlib.Path(tempfile.mkdtemp()).resolve()
    if hashlib.sha256(pathlib.Path(said.old).read_bytes()).hexdigest() != said.sha256:
        sys.exit("The old installer is another file.")
    refusing_connect(work)
    screen = Screen()

    # The older release, which sets up its service and signs itself in.
    service = f"zerohead-start-{os.getpid()}"
    at = port()
    old_env = {"ZEROHEAD_SERVICE_NAME": service, "ZEROHEAD_SERVICE_RUNTIME": "1", "ZEROHEAD_PORT": str(at), "ZEROHEAD_HOME": str(work / "old"), "ZEROHEAD_INSTALL_DIR": str(work / "oldbin")}
    if WINDOWS:
        subprocess.run([said.old, "/S"], check=True)
        program = pathlib.Path(os.environ["LOCALAPPDATA"], "Programs/zerohead-desktop/zerohead-desktop.exe")
        own = pathlib.Path(os.environ["LOCALAPPDATA"], "app.zerohead.desktop")
    elif MAC:
        subprocess.run(["tar", "xzf", said.old, "-C", str(work)], check=True)
        program = work / "zerohead.app/Contents/MacOS/zerohead-desktop"
        own = pathlib.Path.home() / "Library/Application Support/app.zerohead.desktop"
    else:
        subprocess.run(["sudo", "apt-get", "install", "-y", "-qq", said.old], check=True, stdout=subprocess.DEVNULL)
        program, own = pathlib.Path("/usr/bin/zerohead-desktop"), pathlib.Path.home() / ".local/share/app.zerohead.desktop"
    old = App("old", [str(program)], old_env)
    old.start()
    for second in range(240):
        time.sleep(1)
        if second in (60, 120, 180):
            # On Windows its setup now and then finds a file of its own still in use.
            old.stop()
            old.start()
        try:
            device = json.loads((own / "device.json").read_text())
            if device["delivered"]:
                break
        except (OSError, ValueError):
            pass
    else:
        screen.save(screen.grab(), "old-setup")
        carried = next((p for p in program.parent.parent.rglob("zerohead") if p.is_file()), None)
        if carried:
            print(subprocess.run([str(carried), "service", "install", "--from-app", "--json"], env={**os.environ, **old_env}, capture_output=True, text=True))
        sys.exit("The old app did not sign itself in.")
    old_at = at
    seed(Api(at, device["token"]), old_env["ZEROHEAD_HOME"])
    time.sleep(3)
    old.stop()

    # The new one, with a zerohead of its own and an app folder in which somebody has signed in.
    at, home = port(), work / "new"
    home.mkdir()
    env = {**os.environ, "ZEROHEAD_CONNECT_URL": "http://127.0.0.1:9"}
    server = subprocess.Popen([said.server, "--home", str(home), "--port", str(at), "serve"], env=env, stdout=open(OUT / "server.log", "wb"), stderr=subprocess.STDOUT)
    for _ in range(150):
        time.sleep(0.2)
        if (home / "access.json").exists():
            break
    access = json.loads((home / "access.json").read_text())
    seed(Api(at, home), home)
    folder = work / "app"
    gradle = ["cmd", "/c", "gradlew.bat"] if WINDOWS else ["./gradlew"]
    subprocess.run([*gradle, "--console=plain", "-q", ":shared:jvmTest", "--tests", "*AppFolderForMeasuringTest"], cwd="mobile", check=True, env={
        **os.environ, "ZEROHEAD_MEASURE_FOLDER": str(folder / "zerohead-desktop"), "ZEROHEAD_MEASURE_CONNECT": f"https://127.0.0.1:{os.environ['ZEROHEAD_MEASURE_PORT']}", "ZEROHEAD_MEASURE_SERVER_ID": access["server_id"]})
    # As an installer leaves it: files nobody has read yet.
    shutil.copytree(said.new, work / "installed", symlinks=True)
    program = next(p for p in ((work / "installed" / n) for n in ("zerohead-desktop.exe", "Contents/MacOS/zerohead", "bin/zerohead")) if p.exists())
    new = App("new", [str(program)], {"ZEROHEAD_HOME": str(home), "ZEROHEAD_APP_HOME": str(folder)})

    result = {"system": f"{platform.system()} {platform.release()} {platform.machine()}, {os.cpu_count()} processors", "old": [], "new": []}
    try:
        if said.why:
            why(old, new, screen, result)
            return smooth(new, screen, result)
        for turn in range(said.starts + 1):
            for app in (old, new):
                one = measure(app, screen, f"{app.name}-{turn:02}")
                if turn in (1, said.starts):
                    time.sleep(6)
                    one["memory"] = app.memory()
                    one["busy"] = resting(app)
                result[app.name].append(one)
                print(app.name, turn, one, flush=True)
                app.stop()
        for app in (old, new):
            measure(app, screen, f"{app.name}-chat-start")
            open_chat(app, screen)
            screen.save(screen.grab(), f"{app.name}-chat")
            result[f"{app.name}_chat"] = app.memory()
            print(app.name, "chat", result[f"{app.name}_chat"], flush=True)
            app.stop()
        if said.rest:
            servers = [(old_at, device["token"]), (at, home)]
            for where in ("the long chat", "Today"):
                # Both beside each other, as somebody leaves them. The old one first, see `processes`, so it is the one that is covered.
                for app in (old, new):
                    measure(app, screen, f"{app.name}-rest-start")
                    if where != "Today":
                        open_chat(app, screen)
                rows = result.setdefault("rest", {}).setdefault(where, [])
                for minute in range(0, said.rest + 1, 10):
                    rows.append({"minute": minute, "old": old.memory(), "new": new.memory()})
                    print("rest", where, rows[-1], flush=True)
                    if minute < said.rest:
                        busy(servers, 600)
                for app in (old, new):
                    app.stop()
    finally:
        (OUT / "result.json").write_text(json.dumps(result, indent=1))
        for app in (old, new):
            app.stop()
        server.terminate()
        carried = {True: pathlib.Path(os.environ.get("LOCALAPPDATA", ""), "Programs/zerohead-desktop/zerohead.exe"), False: pathlib.Path("/usr/lib/zerohead/zerohead")}[WINDOWS]
        if MAC:
            carried = next(work.glob("zerohead.app/Contents/Resources/zerohead"), carried)
        subprocess.run([str(carried), "service", "uninstall", "--from-app", "--json"], env={**os.environ, **old_env}, capture_output=True)

    lines = [f"### {result['system']}", "", "| | First start | Median of %d | Slowest | Window, median | Memory | In the long chat | Processors at rest |" % said.starts, "|---|---|---|---|---|---|---|---|"]
    for name, title in (("old", "Released app"), ("new", "New app")):
        first, *rest = result[name]
        done = [one["done"] for one in rest]
        memory = [one["memory"] for one in rest if "memory" in one]
        lines.append(f"| {title} | {first['done']:.2f} s | {statistics.median(done):.2f} s | {max(done):.2f} s | {statistics.median(o['window'] for o in rest):.2f} s | {max(memory)} MB | {result[name + '_chat']} MB | {max(o['busy'] for o in rest if 'busy' in o)} |")
    if "rest" in result:
        for where, rows in result["rest"].items():
            lines += ["", f"Left open on {where} with events coming in, released / new: " + ", ".join(f"{one['minute']} min {one['old']} / {one['new']} MB" for one in rows)]
    text = "\n".join(lines) + "\n"
    (OUT / "result.md").write_text(text)
    print(text)


if __name__ == "__main__":
    main()
