"""GitHub only. A real packed app, its screens under test input, and a live WAL from 0.41.0."""
import hashlib
import json
import os
from pathlib import Path
import secrets
import signal
import socket
import sqlite3
import subprocess
import tempfile
from unittest.mock import patch

from copy_data import files


assert os.environ.get('GITHUB_ACTIONS') == 'true'
repo = Path.cwd()
script = repo / 'scripts/trial.sh'
packed = repo / 'packed'
with tempfile.TemporaryDirectory() as folder:
    home = Path(folder)
    trial = home / 'zerohead-trial'
    real = home / '.local/share/zerohead'
    env = dict(os.environ, HOME=folder, ZEROHEAD_TELEMETRY='0', ZEROHEAD_PORT='47935', ZEROHEAD_CONNECT_URL='http://127.0.0.1:47932')
    env['PATH'] = f"{home}/tools:/mnt/c/windows-tools:{env['PATH']}"
    archive = home / 'released.tar.gz'
    release = 'zerohead-0.41.0-linux-x86_64'
    subprocess.run(['curl', '-fsSL', '--retry', '3', '-A', 'zerohead-tests', '-o', archive,
                    f'https://zerohead.app/download/releases/0.41.0/{release}.tar.gz'], check=True)
    assert hashlib.sha256(archive.read_bytes()).hexdigest() == 'b09d3a9f482ff6c20a23616aca6b36dc87e610da1999b3c5787e793e8b0b8c49'
    subprocess.run(['tar', '-C', home, '-xzf', archive], check=True)
    subprocess.run([home / release / 'zerohead', '--home', real, 'company', 'import', 'solo-saas-founder', '--yes', '--introduce'],
                   env=env, cwd=home, check=True)
    (real / 'connect-link.json').write_text('this must never travel')
    if not (real / 'connector.key').exists():
        (real / 'connector.key').write_text(secrets.token_urlsafe(32))
    old = sqlite3.connect(real / 'instance.sqlite')
    old.execute('PRAGMA journal_mode=WAL')
    old.execute("UPDATE companies SET name='Only in the WAL'")
    old.execute("INSERT INTO chat_bridges(platform,updated_at) VALUES ('telegram',1),('whatsapp',1),('slack',1)")
    old.commit()
    company = next((real / 'companies').iterdir())
    with sqlite3.connect(company / 'company.sqlite') as db:
        db.execute("UPDATE agents SET status='active'")
        db.execute('UPDATE routines SET paused=0,next_due_at=1')
        db.execute("""INSERT INTO connectors(id,slug,name,url,auth,approval,created_at,updated_at)
            VALUES ('c','app','App','http://127.0.0.1:47935','none','{}',1,1)""")
        db.execute("INSERT INTO triggers(id,connector_id,slug,name,composio_trigger_id,created_at,updated_at) VALUES ('t','c','event','Event','outside',1,1)")
        db.execute("""INSERT INTO tracker_integrations(id,kind,name,auth_kind,sealed_credentials,workspace_id,workspace_name,webhook_token,created_at,updated_at)
                      VALUES ('i','linear','App','none','v1.test','w','Office','local',1,1)""")
        tasks = db.execute('SELECT count(*) FROM tasks').fetchone()[0]
        agent = db.execute('SELECT id FROM agents LIMIT 1').fetchone()[0]
    workspace = company / 'agents' / agent / 'work'
    workspace.mkdir(parents=True, exist_ok=True)
    (workspace / 'package.json').write_text('{}')
    (workspace / 'node_modules').mkdir()
    (workspace / 'node_modules/link').symlink_to(real)
    (workspace / 'shortcut').symlink_to(real)
    os.mkfifo(workspace / 'pipe')
    (workspace / 'keep').write_text('kept')

    # Make a listed file disappear precisely at open, without a race or a delay.
    def vanished(parts, optional):
        source = home / 'moving'
        source.write_text('changed')
        counts = {'gone': 0}
        fd = os.open(home, os.O_DIRECTORY)
        try:
            with patch('copy_data.os.open', side_effect=FileNotFoundError()):
                files(fd, home / 'never', (*parts, 'moving'), counts)
            assert optional and counts['gone'] == 1
        except FileNotFoundError:
            assert not optional
        finally:
            os.close(fd)

    for parts in [('agents', agent, 'work'), ('runs',), ('attachments',)]:
        vanished(parts, True)
    for parts in [('agents', agent, 'memory'), ('memory',), ('skills',)]:
        vanished(parts, False)

    def fingerprint():
        return {p.relative_to(real): hashlib.sha256(p.read_bytes()).digest() for p in real.rglob('*') if p.is_file()}

    before = fingerprint()

    def kit(*args, answer='', fails=False):
        print('Trial:', args)
        result = subprocess.run([script, *args], env=env, text=True, input=answer, capture_output=True, timeout=600)
        assert 'Only in the WAL' not in result.stdout + result.stderr
        print('\n'.join(line for line in result.stdout.splitlines() if 'http://' not in line and 'code is' not in line), result.stderr)
        assert (result.returncode != 0) == fails
        assert fingerprint() == before
        return result.stdout

    def saved():
        with sqlite3.connect(trial / 'data/instance.sqlite') as db:
            assert db.execute('SELECT state,service FROM account').fetchall() == [('attached', env['ZEROHEAD_CONNECT_URL'])]
        return json.loads((trial / 'data/access.json').read_text())['server_id']

    def check_browser():
        # WSL discovery can find a Windows browser even when Linux lacks one.
        # Stand in for both programs; only the trial's own setting may change.
        windows = home / 'windows.exe'
        chromium = home / '.cache/ms-playwright/chromium-1010/chrome-linux64/chrome'
        chromium.parent.mkdir(parents=True)
        for path in (windows, chromium):
            path.write_text('#!/bin/sh\nprintenv HOME >/dev/null && printf "Chromium 120.0\\n"\n')
            path.chmod(0o700)
        pid = json.loads((trial / 'team.pid').read_text())[1]
        command = ['node', '--import', 'tsx', 'scripts/trial.ts', 'browser', (trial / 'port').read_text(), str(pid)]
        subprocess.run(command + [windows], cwd=trial / 'connect', env=env, check=True)
        assert str(chromium) in kit('status')
        subprocess.run(command + [chromium], cwd=trial / 'connect', env=env, check=True)
        assert 'A browser is ready' in kit('status')

    def join():
        # Hand the very same app folder to the desktop screens with test input.
        pid = int((trial / 'choices/zerohead-trial/window.pid').read_text())
        assert pid == json.loads((trial / 'window.pid').read_text())[1]
        os.kill(pid, signal.SIGTERM)
        subprocess.run(['./gradlew', ':shared:jvmTest', '--tests', '*TrialJourneyTest', '--rerun', '--console=plain'],
                       cwd=repo / 'mobile', check=True, env=dict(os.environ, ZEROHEAD_TRIAL_TEST='yes',
                       ZEROHEAD_HOME=str(trial / 'data'), ZEROHEAD_APP_HOME=str(trial / 'choices')))

    try:
        trial.symlink_to(real)
        kit('remove', answer='yes\n', fails=True)
        trial.unlink()
        with socket.socket() as taken:
            taken.bind(('127.0.0.1', 47932))
            taken.listen()
            kit('start', '--from', packed, fails=True)
        kit('start', '--from', packed)
        assert kit('status').count(': running') == 4
        pid = json.loads((trial / 'team.pid').read_text())[1]
        team = dict(item.split('=', 1) for item in Path(f'/proc/{pid}/environ').read_bytes().decode().split('\0') if item)
        assert team['HOME'] == str(trial / 'user')
        assert f'{home}/tools' in team['PATH'].split(':') and '/mnt/c/windows-tools' not in team['PATH'].split(':')
        check_browser()
        kit('start', fails=True)
        join()
        first = saved()
        keys = (trial / 'keys').read_bytes()
        kit('stop')
        assert kit('status').count(': stopped') == 4
        # A reused PID cannot stop another process, even the leader of another session.
        with subprocess.Popen(['cat'], start_new_session=True, stdin=subprocess.PIPE) as other:
            receipt = trial / 'team.pid'
            boot = json.loads(receipt.read_text())[0]
            receipt.write_text(json.dumps([boot, other.pid, '0']))
            kit('stop')
            assert other.poll() is None
        kit('start', '--copy', fails=True)
        kit('start')
        assert first == saved() and keys == (trial / 'keys').read_bytes()
        kit('remove', answer='no\n')
        assert trial.exists()
        kit('remove', answer='yes\n')
        assert not trial.exists()
        print('Fresh trial, sign-up, restart, removal and the everyday checksums passed.')
        copied_counts = kit('start', '--copy', '--from', packed)
        assert 'links: 1, special files: 1, generated folders: 1' in copied_counts
        data = trial / 'data'
        copied_workspace = data / workspace.relative_to(real)
        assert (copied_workspace / 'keep').read_text() == 'kept'
        assert not any(os.path.lexists(copied_workspace / name) for name in ('shortcut', 'node_modules', 'pipe'))
        assert not (data / 'connect-link.json').exists()
        assert (data / '.restore-hold').is_file()
        with sqlite3.connect(data / 'instance.sqlite') as db:
            assert db.execute('SELECT name FROM companies').fetchone() == ('Only in the WAL',)
            for table in ('chat_bridges', 'push_subscriptions', 'account', 'harness_connections'):
                assert not db.execute(f'SELECT 1 FROM {table}').fetchone()
            assert db.execute("SELECT 1 FROM agent_holds WHERE reason='restored'").fetchone()
        with sqlite3.connect(data / 'companies' / company.name / 'company.sqlite') as db:
            assert db.execute('SELECT count(*) FROM tasks').fetchone()[0] == tasks
            assert db.execute("SELECT 1 FROM agents WHERE status='paused'").fetchone()
            assert not db.execute('SELECT 1 FROM routines WHERE paused=0').fetchone()
            for table in ('runs', 'tracker_integrations', 'connectors', 'triggers'):
                assert not db.execute(f'SELECT 1 FROM {table}').fetchone()
        join()
        copied = saved()
        kit('stop')
        kit('start')
        assert copied == saved() and (data / '.restore-hold').is_file()
        with sqlite3.connect(data / 'companies' / company.name / 'company.sqlite') as db:
            assert not db.execute('SELECT 1 FROM runs').fetchone()
        kit('remove', answer='yes\n')
        assert not trial.exists()
        print('0.41.0 migration, live WAL, hold after restart and everyday checksums passed.')
    finally:
        if trial.is_dir() and not trial.is_symlink():
            for name in ('mail', 'team', 'service', 'window'):
                file = trial / f'{name}.log'
                if file.exists():
                    print(name, file.read_text(errors='replace')[-2000:])
            subprocess.run([script, 'stop'], env=env, check=False)
        old.close()
