"""Stage only the portable inventory. Never open the everyday folder with zerohead."""
import os
import re
import secrets
import shutil
import sqlite3
import stat
import subprocess
import tempfile
from contextlib import closing
from pathlib import Path


def stamp(path):
    try:
        info = path.lstat()
    except FileNotFoundError:
        return None
    if not stat.S_ISREG(info.st_mode):
        raise ValueError('Unexpected file in a database.')
    return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns, info.st_ctime_ns


def database(src, dest, scratch):
    # Even mode=ro can write -shm beside a live WAL. Give SQLite a private view
    # of the main file and its WAL, rejecting a checkpoint or write during capture.
    # No lock on the original, no immutable=1 (which would ignore the WAL).
    paths = [src, Path(str(src) + '-wal'), Path(str(src) + '-journal')]
    with tempfile.TemporaryDirectory(dir=scratch) as temp:
        before = list(map(stamp, paths))
        if not before[0] or before[2]:
            raise ValueError('Database unavailable.')
        for path, info in zip(paths, before):
            if info:
                shutil.copyfile(path, Path(temp) / path.name, follow_symlinks=False)
        if list(map(stamp, paths)) != before:
            raise RuntimeError('Your data changed during the copy. Try again when your team is quiet.')
        uri = (Path(temp) / src.name).as_uri() + '?mode=ro'
        with closing(sqlite3.connect(uri, uri=True)) as old, closing(sqlite3.connect(dest)) as new:
            old.backup(new)
            if new.execute('PRAGMA quick_check(1)').fetchone() != ('ok',):
                raise ValueError('Could not check a database.')


def files(src, dest):
    if src.is_symlink() or (src.exists() and not (src.is_file() or src.is_dir())):
        raise RuntimeError('A link or a special file is in the copy. Use a fresh trial instead.')
    if src.is_dir():
        dest.mkdir()
        for item in src.iterdir():
            files(item, dest / item.name)
    elif src.is_file():
        with os.fdopen(os.open(src, os.O_RDONLY | os.O_NOFOLLOW), 'rb') as old, dest.open('xb') as new:
            shutil.copyfileobj(old, new)
        dest.chmod(src.stat().st_mode & 0o700)


def snapshot(source, target, scratch, inventory):
    if not source.is_dir() or source.resolve() != source:
        raise RuntimeError('Could not find your usual data in Linux. Try start without --copy.')
    target.mkdir()
    (target / 'companies').mkdir()
    database(source / 'instance.sqlite', target / 'instance.sqlite', scratch)
    with closing(sqlite3.connect(target / 'instance.sqlite')) as db:
        ids = [row[0] for row in db.execute('SELECT id FROM companies')]
    if not ids:
        raise RuntimeError('There are no companies to copy. Try start without --copy.')
    folders = [('home', Path('.'))]
    for company in ids:
        if not re.fullmatch('[a-zA-Z0-9_-]+', company):
            raise ValueError('Unknown company folder.')
        folder = Path('companies') / company
        if (source / folder).resolve() != source / folder:
            raise ValueError('Unexpected company folder.')
        (target / folder).mkdir()
        database(source / folder / 'company.sqlite', target / folder / 'company.sqlite', scratch)
        folders.append(('company', folder))
    for line in inventory.read_text().splitlines():
        level, kind, action, *names = line.split()
        if action == 'save' and kind != 'database':
            for scope, folder in folders:
                if scope == level:
                    for name in names:
                        files(source / folder / name, target / folder / name)
    return ids


def disconnect(restored, ids):
    # A restore normally keeps integrations the owner can use again. In a
    # trial even a manual sync or a later Start here mustn't use those accounts.
    with closing(sqlite3.connect(restored / 'instance.sqlite')) as db:
        if not (restored / '.restore-hold').is_file() or not db.execute(
                "SELECT 1 FROM agent_holds WHERE reason='restored'").fetchone():
            raise ValueError('Missing restore hold.')
        for table in ('push_subscriptions', 'connect_devices', 'account', 'harness_connections'):
            if db.execute(f'SELECT 1 FROM {table}').fetchone():
                raise ValueError('Unexpected link.')
        db.executescript('''PRAGMA foreign_keys=ON; DELETE FROM chat_bridges;
            DELETE FROM openrouter_config; DELETE FROM composio_config;
            DELETE FROM operator_config; DELETE FROM voice_config;''')
    agents = tasks = 0
    for company in ids:
        with closing(sqlite3.connect(restored / 'companies' / company / 'company.sqlite')) as db:
            db.executescript('''PRAGMA foreign_keys=ON;
                DELETE FROM tracker_integrations; DELETE FROM connectors;
                UPDATE routines SET paused=1, next_due_at=NULL;
                UPDATE agents SET status='paused' WHERE status='active';''')
            agents += db.execute('SELECT count(*) FROM agents').fetchone()[0]
            tasks += db.execute('SELECT count(*) FROM tasks').fetchone()[0]
    print(f'Copied {len(ids)} companies, {agents} agents and {tasks} tasks. Work is on hold.')
    print('The copy has no connected apps. Its agents and routines are paused.')


def restore(root, source, inventory, env):
    print('Copying your companies. This can take a few minutes.')
    with tempfile.TemporaryDirectory(dir=root) as temp:
        scratch = Path(temp)
        saved, restored = scratch / 'snapshot', scratch / 'restored'
        ids = snapshot(source, saved, scratch, inventory)
        password = scratch / 'password'
        password.write_text(secrets.token_hex(32))
        for home, action in [(saved, 'export'), (restored, 'restore')]:
            command = [root / 'zerohead', '--home', home, action, scratch / 'copy', '--password-file', password]
            if action == 'restore':
                command.append('--yes')
            # The ordinary commands name the companies and paths. Keep those out of logs too.
            subprocess.run(command, env=env, cwd=scratch, check=True, stdin=subprocess.DEVNULL,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        disconnect(restored, ids)
        restored.rename(root / 'data')
