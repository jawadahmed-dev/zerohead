"""GitHub Apple Silicon only. Put the released app and a live service on the runner first."""
import hashlib
import json
import os
from pathlib import Path
import plistlib
import select
import secrets
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time
import urllib.request
import zipfile
from contextlib import closing

assert sys.platform == 'darwin' and os.environ.get('GITHUB_ACTIONS') == 'true'
home = Path.home()
repo = Path(__file__).resolve().parents[2]
support = home / 'Library/Application Support'
trial = support / 'zerohead-devices-trial'
old = support / 'zerohead'
agents = home / 'Library/LaunchAgents'
legacy = home / 'Applications/zerohead.app'
app = home / 'Applications/zerohead trial.app'
program = home / '.local/bin/zerohead'
domain = f'gui/{os.getuid()}'
old_name = f'zerohead-test-devices-{os.getpid()}'
label = f'{domain}/app.zerohead.{old_name}'
trial_label = f'{domain}/app.zerohead.zerohead-trial-devices'
assert not any(p.exists() for p in (trial, old, legacy, app, program))
assert not (agents / 'app.zerohead.zerohead.plist').exists()
assert subprocess.run(['launchctl', 'print', trial_label], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode != 0


def run(*cmd, **kwargs):
    return subprocess.run(cmd, check=True, **kwargs)


def checksum(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def contents(folder):
    # SQLite's live shared-memory lock table changes on reads by the old
    # service itself. Compare its presence, and every byte of the DB and WAL.
    return {str(p.relative_to(folder)): ('present' if folder == old and p.name.endswith('.sqlite-shm') else checksum(p))
            for p in folder.rglob('*') if p.is_file()}


def get(file, digest):
    dest = work / file
    run('curl', '-fsSL', '--retry', '3', '-A', 'zerohead-tests', '-o', dest, f'https://zerohead.app/download/releases/0.41.0/{file}')
    assert checksum(dest) == digest
    return dest


def snapshot():
    state = subprocess.check_output(['launchctl', 'print', label], text=True)
    pid = next(line.strip() for line in state.splitlines() if line.startswith('\tpid = '))
    with urllib.request.urlopen(f'http://127.0.0.1:{port}/api/health', timeout=5) as answer:
        assert json.load(answer)['version'] == '0.41.0'
    # Both apps implement Start at login with LaunchAgents. sfltool dumpbtm can
    # wait for a privacy prompt on a runner, so check files and launchd directly.
    login = subprocess.check_output(['launchctl', 'print-disabled', domain], text=True, timeout=15)
    entries = sorted(line.strip() for line in login.splitlines() if 'zerohead' in line.lower() and 'trial' not in line.lower())
    return pid, checksum(program), contents(old), contents(legacy), contents(agents), entries


def reopen():
    # No overrides for the app. Wait for an actual new Today frame, not a process ID.
    settings = trial / 'choices/settings.json'
    before = json.loads(settings.read_text())
    end = time.monotonic() + 90
    with closing(select.kqueue()) as events:
        fd = os.open(settings.parent, os.O_RDONLY)
        events.control([select.kevent(fd, filter=select.KQ_FILTER_VNODE, flags=select.KQ_EV_ADD | select.KQ_EV_CLEAR,
                                     fflags=select.KQ_NOTE_WRITE)], 0)
        process = subprocess.Popen([app / 'Contents/MacOS/zerohead trial'], cwd=home,
                                   env={k: v for k, v in os.environ.items() if not k.startswith('ZEROHEAD_')})
        try:
            while time.monotonic() < end:
                current = json.loads(settings.read_text())
                if current.get('trial.last') != before['trial.last']:
                    assert current['trial.first'] == before['trial.first']
                    print('Packed app reached Today. First and latest:', current['trial.first'], current['trial.last'])
                    return
                assert process.poll() is None and events.control(None, 1, max(0, end - time.monotonic())), 'No new Today frame'
            raise TimeoutError('No new Today frame')
        finally:
            os.close(fd)
            process.terminate()
            process.wait(timeout=30)


with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    with socket.socket() as free:
        free.bind(('127.0.0.1', 0))
        port = free.getsockname()[1]
    assert port not in (4747, 47932, 47936, 47937)
    old_app = get('zerohead-desktop-0.41.0-macos-aarch64.app.tar.gz', 'ec3124f5228f1789d2d5f075237cb35cce2ebbee95f8b8c37fcec485058c3d4e')
    old_bin = get('zerohead-0.41.0-macos-aarch64.tar.gz', '8dae6185908d1a0ad3532ae1d1aaa3fbf444d8190816755cb80a82a8e88166b9')
    legacy.parent.mkdir(exist_ok=True)
    program.parent.mkdir(parents=True, exist_ok=True)
    run('tar', '-xzf', old_app, '-C', legacy.parent)
    assert (legacy / 'Contents/MacOS/zerohead-desktop').is_file()
    run('tar', '-xzf', old_bin, '-C', program.parent, '--strip-components=1', 'zerohead-0.41.0-macos-aarch64/zerohead')
    original = dict(os.environ, ZEROHEAD_SERVICE_NAME=old_name, ZEROHEAD_SERVICE_RUNTIME='1', ZEROHEAD_HOME=str(old),
                    ZEROHEAD_TELEMETRY='0', ZEROHEAD_PORT=str(port))
    run(program, 'update', '--mode', 'off', env=original)
    run(program, 'company', 'import', 'personal-voice-notes', '--yes', env=original)
    try:
        run(program, 'service', 'install', '--no-pairing-link', env=original)
        initial = snapshot()
        mount = work / 'mount'
        mount.mkdir()
        run('hdiutil', 'attach', '-nobrowse', '-readonly', '-mountpoint', mount, sys.argv[1], timeout=90)
        try:
            run('ditto', mount / app.name, app)
        finally:
            run('hdiutil', 'detach', mount)
        run('codesign', '--verify', '--deep', '--strict', app)
        info = plistlib.loads((app / 'Contents/Info.plist').read_bytes())
        assert info['CFBundleIdentifier'] == 'app.zerohead.trial'
        assert info['CFBundleURLTypes'][0]['CFBundleURLSchemes'] == ['zerohead-trial']
        resources = app / 'Contents/app/resources'
        # Refuse to run a package pointing anywhere but the local stand-in.
        with zipfile.ZipFile(next(resources.parent.glob('desktopApp*.jar'))) as jar:
            assert jar.read('test-connect') == b'http://127.0.0.1:47936'
        for name in ('zerohead', 'zerohead-app-update', 'zerohead-page', 'zerohead-presence'):
            run('codesign', '--verify', '--strict', resources / name)
        status = run(resources / 'zerohead-presence', input='{"id":1,"command":"status"}\n', capture_output=True, text=True)
        print('Approval methods:', json.loads(status.stdout)['ways'])
        # The runner advertises Mac password but nobody is there to answer.
        # Model a Mac without an enclave for the setup test only. The packed
        # helper still creates, protects and uses the real approval-password key.
        helpers = work / 'helpers'
        helpers.mkdir()
        for name in ('zerohead', 'zerohead-page', 'sample.zip'):
            (helpers / name).symlink_to(resources / name)
        fixture = helpers / 'zerohead-presence'
        fixture.write_text('''#!/usr/bin/env python3
import sys, json, os, subprocess
line = sys.stdin.buffer.readline()
child = subprocess.Popen([os.environ['TRIAL_APPROVAL_PROGRAM']], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
try:
    while line:
        child.stdin.write(line)
        child.stdin.flush()
        answer = json.loads(child.stdout.readline())
        if 'ways' in answer and not answer.get('key'):
            assert 'password' in answer['ways']
            answer['ways'] = ['password']
        print(json.dumps(answer), flush=True)
        if 'need' not in answer: break
        line = sys.stdin.buffer.readline()
finally:
    child.stdin.close()
    child.wait()
''')
        fixture.chmod(0o700)
        (work / 'test-connect').write_text('http://127.0.0.1:47936')
        approval = secrets.token_urlsafe(24)
        for step in ('start', 'remove'):
            run('./gradlew', '--no-configuration-cache', ':shared:jvmTest', '--tests', '*MacTrialJourneyTest', '--rerun',
                cwd=repo / 'mobile', timeout=800, env=dict(os.environ, ZEROHEAD_MAC_JOURNEY=str(work), ZEROHEAD_PACKED_HELPERS=str(helpers),
                TRIAL_APPROVAL_PROGRAM=str(resources / 'zerohead-presence'),
                ZEROHEAD_TRIAL_APPROVAL=approval, ZEROHEAD_TRIAL_STEP=step))
            if step == 'start':
                reopen()
                for file in (trial / 'data/companies').glob('*/company.sqlite'):
                    with sqlite3.connect(file) as db:
                        assert not db.execute('SELECT 1 FROM runs').fetchone()
            after = snapshot()
            for key, a, b in zip(('PID and port', 'program', 'data', 'app', 'LaunchAgents', 'login entries'), initial, after):
                if a != b and isinstance(a, dict):
                    print(key, 'changed:', [p for p in a.keys() | b.keys() if a.get(p) != b.get(p)])
                assert a == b, key
            print(step, 'passed. Same 0.41.0 process, port, program, data, app, LaunchAgents and login entries.')
        assert subprocess.run(['launchctl', 'print', trial_label], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode != 0
    finally:
        subprocess.run(['launchctl', 'bootout', trial_label], stderr=subprocess.DEVNULL)
        run(program, 'service', 'uninstall', env=original)
