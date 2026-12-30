"""The last signed update of the desktop app. Only on clean GitHub runners, via branch-tests.yml.

The old executable is the debug build of the tag, with a test key. A driver, in that checkout
only, reports when update.status came back and operates the window and menu. The updater itself,
the installed files it downloads, the old server and both databases are real.
"""
import hashlib
import http.server
import json
import os
from pathlib import Path
import runpy
import shutil
import socket
import subprocess as sp
import sys
import tempfile
import threading
import time
import urllib.request

import psutil
import websocket

WIN, MAC = os.name == 'nt', sys.platform == 'darwin'
LINUX = not WIN and not MAC
SYSTEM = os.environ['SYSTEM']
EXE = '.exe' if WIN else ''
TAG = '0.41.0'
SERVER_SUM = {
    'linux-x86_64': 'b09d3a9f482ff6c20a23616aca6b36dc87e610da1999b3c5787e793e8b0b8c49',
    'macos-aarch64': '8dae6185908d1a0ad3532ae1d1aaa3fbf444d8190816755cb80a82a8e88166b9',
    'windows-x86_64': '6e1c75ec522eb08e57c644671375903ea26cb536f91154708266dd4c959d0f45',
}
APP_SUM = {
    'linux-x86_64': 'e7e7af41bc3d3754b9e6104e08fb2bd80279b7c92c3bb534ad99545e856b15ad',
    'macos-aarch64': 'ec3124f5228f1789d2d5f075237cb35cce2ebbee95f8b8c37fcec485058c3d4e',
    'windows-x86_64': 'd7b6ae6d924b38b32574b6ba6eb83a2b4c491cd51d95b772ca9f629c8c1eb747',
}
SUFFIX = '-setup.exe' if WIN else '.app.tar.gz' if MAC else '.AppImage'
OLD = Path('before/desktop').resolve()
DIST = Path('packed').resolve()
VERSION = dict(line.split('=', 1) for line in (DIST / 'latest' / f'desktop-{SYSTEM}').read_text().splitlines())['version']
# Before release day the workspace and the previous release have the same version. Use the
# same test-only version hook as test-update.sh. No changes to package versions or installers.
NEXT = '0.42.0' if VERSION == TAG else VERSION
PACKAGE = DIST / 'releases' / VERSION / f'zerohead-desktop-{VERSION}-{SYSTEM}{SUFFIX}'


def run(*args, **kwargs):
    sp.run(args, check=True, **kwargs)


def wait(what, condition, seconds=90):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        value = condition()
        if value:
            return value
        threading.Event().wait(0.2)
    raise RuntimeError(f'Timed out: {what}')


def download(work, name, sums):
    dest = work / name
    run('curl', '-fsSL', '--retry', '3', f'https://zerohead.app/download/releases/{TAG}/{name}', '-o', dest)
    if hashlib.sha256(dest.read_bytes()).hexdigest() != sums[SYSTEM]:
        raise RuntimeError(f'Wrong archive: {name}')
    return dest


def instrument(path, at, extra):
    text = path.read_text()
    assert text.count(at) == 1
    path.write_text(text.replace(at, at + '\n' + extra))


def build(work):
    private, public, _, _ = runpy.run_path('scripts/test-desktop-update-sign.py')['make_key'](work, '')
    run(sys.executable, 'scripts/desktop-update-sign.py', DIST, SYSTEM,
        env=dict(os.environ, TAURI_SIGNING_PRIVATE_KEY=private, ZEROHEAD_DESKTOP_UPDATE_KEY=public))
    instrument(OLD / 'src/window.rs', '        bring(&window);\n    }\n    close_setup(app);', r'''
        let dir = std::path::PathBuf::from(std::env::var_os("BRIDGE_CASE").unwrap());
        std::fs::write(dir.join("visible"), "").unwrap();''')
    instrument(OLD / 'src/app.rs', 'updates::follow(app, &status);', r'''
        let dir = std::path::PathBuf::from(std::env::var_os("BRIDGE_CASE").unwrap());
        std::fs::write(dir.join(status["running"].as_str().unwrap()), status["mode"].as_str().unwrap()).unwrap();''')
    instrument(OLD / 'src/app.rs', 'updates::watch(app);', r'''
        let handle = app.clone();
        std::thread::spawn(move || {
            for line in std::io::stdin().lines().map_while(Result::ok) {
                match line.as_str() {
                    "close" => {
                        let main = handle.get_webview_window(window::MAIN).unwrap();
                        assert!(main.is_visible().unwrap());
                        main.close().unwrap();
                    }
                    "update" => tray::pressed(&handle, "update"),
                    "quit" => quit(&handle),
                    _ => panic!(),
                }
            }
        });''')
    run('cargo', 'build', '--locked', '--features', 'tauri/custom-protocol', cwd=OLD,
        env=dict(os.environ, ZEROHEAD_DESKTOP_UPDATE_KEY=public))
    if VERSION == TAG:
        instrument(Path('crates/cli/src/test_update.rs'), 'pub fn init() {',
                   f'    zerohead_core::set_test_version("{NEXT}");')
    run('cargo', 'build', '--locked', '-p', 'zerohead', '--features', 'updater,test-update')
    return OLD / 'target/debug' / ('zerohead-desktop' + EXE)


def old_launcher(work, debug):
    archive = download(work, f'zerohead-desktop-{TAG}-{SYSTEM}{SUFFIX}', APP_SUM)
    if WIN:
        folder = Path(os.environ['LOCALAPPDATA']) / 'Programs/zerohead-desktop'
        assert not folder.exists()
        run(archive, '/S')
        program = folder / 'zerohead-desktop.exe'
        assert program.is_file()
        shutil.copy2(debug, program)
        return program, folder / 'app/resources/zerohead.exe'
    if MAC:
        run('tar', 'xzf', archive, '-C', work)
        app = work / 'zerohead.app'
        program = app / 'Contents/MacOS/zerohead-desktop'
        program.unlink()
        shutil.copy2(debug, program)
        run('codesign', '--force', '--sign', '-', app)
        return program, app / 'Contents/MacOS/zerohead'
    archive.chmod(0o755)
    offset = int(sp.check_output([archive, '--appimage-offset']))
    root = work / 'image'
    run('unsquashfs', '-no-progress', '-o', str(offset), '-d', root, archive)
    shutil.copy2(debug, root / 'usr/bin/zerohead-desktop')
    run('mksquashfs', root, work / 'fs', '-root-owned', '-noappend', '-no-progress', '-comp', 'zstd')
    program = work / 'zerohead.AppImage'
    with program.open('wb') as out, archive.open('rb') as stub, (work / 'fs').open('rb') as fs:
        out.write(stub.read(offset))
        shutil.copyfileobj(fs, out)
    program.chmod(0o755)
    return program, program


class Downloads(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == '/latest.json':
            self.server.looked.set()
            if not self.server.offer.is_set():
                self.send_response(204)
                self.end_headers()
                return
            data = json.dumps({'version': VERSION, 'zerohead': NEXT, 'pub_date': '2026-12-30T00:00:00Z',
                               'platforms': {SYSTEM.replace('macos', 'darwin'): {
                                   'url': f'http://127.0.0.1:{self.server.server_port}/{PACKAGE.name}',
                                   'signature': Path(str(PACKAGE) + '.sig').read_text().strip()}}}).encode()
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        elif self.path == '/' + PACKAGE.name:
            self.server.taken.set()
            self.send_response(200)
            self.send_header('Content-Length', str(PACKAGE.stat().st_size))
            self.end_headers()
            with PACKAGE.open('rb') as body:
                shutil.copyfileobj(body, self.wfile)
        else:
            self.send_error(404)


def rpc(sock, method, **params):
    sock.send(json.dumps(dict(id=method, method=method, params=params)))
    while True:
        answer = json.loads(sock.recv())
        if answer.get('id') == method:
            if not answer['ok']:
                raise RuntimeError(f'{method} refused')
            return answer['result']


def seed(cmd, address, mode, own):
    code = json.loads(sp.check_output([*cmd, 'pair', '--json']))['code']
    request = urllib.request.Request(address + '/api/pair', json.dumps({'code': code, 'device_name': 'Desktop'}).encode(),
                                     {'Content-Type': 'application/json'})
    with urllib.request.urlopen(request, timeout=10) as result:
        device = json.load(result)
    own.mkdir(parents=True, exist_ok=True)
    (own / 'settings.json').write_text(json.dumps(dict(other=address, login_set=True, tray_told=True)))
    (own / 'device.json').write_text(json.dumps(dict(address=address, token=device['token'], device_id=device['device_id'])))
    (own / 'device.json').chmod(0o600)
    sock = websocket.create_connection(address.replace('http:', 'ws:') + '/ws', timeout=15)
    try:
        rpc(sock, 'auth.login', token=device['token'])
        rpc(sock, 'update.set_mode', mode=mode)
        for name in ['Northgate', 'Southgate']:
            rpc(sock, 'companies.create', name=name)
    finally:
        sock.close()


def stop(program):
    if program.poll() is None:
        program.terminate()
    program.wait(timeout=30)


def one_app(server):
    # The Windows jpackage launcher waits for a child of the same name. Only the
    # child loads the JVM. Linux may change its process name to a thread name.
    live = []
    for p in psutil.process_iter(['exe', 'status']):
        path = Path(p.info['exe'] or '')
        if p.pid == server.pid or p.info['status'] == psutil.STATUS_ZOMBIE:
            continue
        if path.name.lower() in ('zerohead' + EXE, 'zerohead-desktop' + EXE):
            live.append(p)
    if WIN:
        apps = [p for p in live if any(Path(m.path).name.lower() == 'jvm.dll' for m in p.memory_maps())]
        parents = {p.ppid() for p in apps}
        live = [p for p in live if p.pid not in parents]
        if len(apps) != 1:
            return None
    assert server.poll() is None
    return live[0] if len(live) == 1 else None


def scenario(root, old, debug, case, mode, own):
    print('==', case, mode)
    work = root / case
    work.mkdir()
    launcher, replacement = old_launcher(work, debug)
    data, prefs = work / 'data', work / 'prefs'
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    address = f'http://127.0.0.1:{port}'
    with http.server.ThreadingHTTPServer(('127.0.0.1', 0), Downloads) as feed:
        assert not {port, feed.server_port} & {4747, 47932}
        feed.offer, feed.looked, feed.taken = threading.Event(), threading.Event(), threading.Event()
        threading.Thread(target=feed.serve_forever, daemon=True).start()
        env = dict(os.environ, BRIDGE_CASE=str(work), ZEROHEAD_APP_HOME=str(prefs), ZEROHEAD_HOME=str(data),
                   ZEROHEAD_INSTALL_DIR=str(work / 'bin'), ZEROHEAD_SERVICE_NAME=f'zerohead-test-{os.getpid()}',
                   ZEROHEAD_PORT=str(port), ZEROHEAD_CONNECT_URL='http://127.0.0.1:9', APPIMAGE_EXTRACT_AND_RUN='1',
                   ZEROHEAD_DESKTOP_UPDATE_URL=f'http://127.0.0.1:{feed.server_port}/latest.json',
                   JAVA_TOOL_OPTIONS=f'-Djdk.net.hosts.file="{root / "hosts"}"')
        new = Path('target/debug').resolve() / ('zerohead' + EXE)
        common = ['--home', data, '--port', str(port)]

        def serve(binary, version):
            process = sp.Popen([binary, *common, 'serve', '--no-pairing-code'], env=env, stdout=sp.DEVNULL)

            def healthy():
                assert process.poll() is None
                try:
                    with urllib.request.urlopen(address + '/api/health', timeout=2) as result:
                        return json.load(result)['version'] == version
                except OSError:
                    return False

            wait(f'server {version}', healthy)
            return process

        def start():
            return sp.Popen([launcher] + (['--hidden'] if case in ('closed', 'off') else []), env=env, stdin=sp.PIPE)

        def press(word):
            print('Press:', word)
            app.stdin.write((word + '\n').encode())
            app.stdin.flush()

        def setting(file, key):
            try:
                return json.loads((own / file).read_text())[key]
            except (OSError, ValueError, KeyError):
                return False

        def observed(version):
            wait('app heard ' + version, lambda: (work / version).exists() and (work / version).read_text() == mode)

        server = serve(old, TAG)
        try:
            seed([old, *common], address, mode, own)
            app = start()
            observed(TAG)
            if mode != 'off':
                assert feed.looked.wait(30), 'old updater never checked'
            if case not in ('closed', 'off'):
                wait('window paired', lambda: setting('device.json', 'delivered'))
                wait('first window shown', (work / 'visible').exists)
            if case.startswith('restart'):
                press('quit')
                app.wait(timeout=30)
                (work / 'visible').unlink()
            assert not feed.taken.is_set()
            stop(server)
            feed.offer.set()
            server = serve(new, NEXT)
            if case.startswith('restart'):
                app = start()
                wait('reopened window shown', (work / 'visible').exists)
            observed(NEXT)
            if case == 'restart-off':
                assert not feed.looked.is_set()
                press('update')
            elif case in ('open', 'restart'):
                wait('update waiting for the open window', lambda: setting('settings.json', 'update_waits'))
                assert not feed.taken.is_set()
                press('close')
            assert feed.taken.wait(60), 'no download'
            app.wait(timeout=180)
            if LINUX:
                assert hashlib.sha256(launcher.read_bytes()).digest() == hashlib.sha256(PACKAGE.read_bytes()).digest()
            wait('new launcher in place', replacement.is_file, 180)
            wait('Kotlin app started', (prefs / 'zerohead-desktop/open.lock').exists, 120)
            for name in ['Northgate', 'Southgate']:
                run(new, *common, 'agents', '--company', name, env=env)
            current = wait('one app beside the server', lambda: one_app(server))
            current.terminate()
            current.wait(timeout=30)
            print('PASS', case, 'one app, one server, both companies')
        finally:
            feed.shutdown()
            stop(server)
        if WIN:
            run(launcher.parent / 'uninstall.exe', '/S', env=env)
            wait('uninstall', lambda: not launcher.parent.exists())


def main():
    if os.environ.get('GITHUB_ACTIONS') != 'true' or os.environ.get('RUNNER_ENVIRONMENT') != 'github-hosted':
        sys.exit('Only on a disposable GitHub runner')
    root = Path(tempfile.mkdtemp()).resolve()
    debug = build(root)
    archive = download(root, f'zerohead-{TAG}-{SYSTEM}' + ('.zip' if WIN else '.tar.gz'), SERVER_SUM)
    run('tar', 'xf', archive, '-C', root)
    old = root / f'zerohead-{TAG}-{SYSTEM}' / ('zerohead' + EXE)
    (root / 'hosts').write_text('127.0.0.1 localhost connect.zerohead.app zerohead.app\n')
    if LINUX:
        os.environ.update(HOME=str(root), XDG_DATA_HOME=str(root / 'data'), XDG_CONFIG_HOME=str(root / 'config'),
                          XDG_CACHE_HOME=str(root / 'cache'), GDK_BACKEND='x11', WEBKIT_DISABLE_DMABUF_RENDERER='1')
        desk = sp.Popen(['/usr/bin/python3', OLD / 'tests/desk.py'], stdin=sp.PIPE, stdout=sp.PIPE, text=True)
        assert desk.stdout.readline().strip() == 'READY'
    parent = Path(os.environ['LOCALAPPDATA']) if WIN else Path.home() / 'Library/Application Support' if MAC else root / 'data'
    own = parent / 'app.zerohead.desktop'
    assert not own.exists()
    for case in ('closed', 'open', 'restart', 'off', 'restart-off'):
        scenario(root, old, debug, case, 'off' if case.endswith('off') else 'notify', own)


if __name__ == '__main__':
    main()
