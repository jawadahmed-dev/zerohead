"""The trial owns one marked Linux folder, and one matching folder on Windows."""
import argparse
import fcntl
import http.client
import json
import os
from pathlib import Path
import pwd
import re
import secrets
import select
import shutil
import signal
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time
from urllib.parse import urlsplit

from copy_data import restore


REPO = Path(__file__).resolve().parents[2]
HOME = Path.home()
ROOT = HOME / 'zerohead-trial'
DATA = ROOT / 'data'
CONNECT = ROOT / 'connect'
PROGRAM = ROOT / 'zerohead'
APP = ROOT / 'app'
ORIGIN = 'http://127.0.0.1:47932'
MAIL = ROOT / 'mail.url'
DISTRO = os.getenv('WSL_DISTRO_NAME')
LINUX_TEST = not DISTRO and os.getenv('GITHUB_ACTIONS') == 'true'
WINDOWS = 'windows.zip'
BOOT = Path('/proc/sys/kernel/random/boot_id').read_text().strip()
LABELS = {'window': 'Trial window', 'team': 'Trial computer', 'service': 'Sign-in', 'mail': 'Email codes'}


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def run(args, *, failure=None, **kw):
    try:
        return subprocess.run(args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                              text=True, check=True, **kw).stdout.strip()
    except (OSError, subprocess.SubprocessError) as error:
        if failure:
            raise RuntimeError(failure) from error
        raise


def lock(action):
    # A fixed child, never an arbitrary path supplied to remove. Reject aliases,
    # even broken symlinks. A directory lock serializes simultaneous starts.
    require((LINUX_TEST or HOME == Path(pwd.getpwuid(os.getuid()).pw_dir)) and HOME.is_absolute()
            and ROOT.resolve() == ROOT and re.fullmatch(r'/[a-zA-Z0-9/._-]+', str(ROOT)),
            'Use your own Linux home folder, without spaces or links.')
    for protected in (HOME / '.local/share/zerohead', HOME / '.local/bin'):
        require(not protected.resolve().is_relative_to(ROOT) and not ROOT.is_relative_to(protected.resolve()),
                'The trial folder overlaps your installation. Choose a separate Linux home.')
    require(not os.getenv('ZEROHEAD_AGENT_SESSION'), 'Open the trial yourself from Linux.')
    if not LINUX_TEST:
        require(not any(os.getenv(k) for k in ('ZEROHEAD_HOME', 'ZEROHEAD_APP_HOME', 'ZEROHEAD_PORT',
                                                'ZEROHEAD_SERVICE_NAME', 'ZEROHEAD_CONNECT_URL')),
                'Open a fresh Ubuntu window without settings for another zerohead.')
    if not ROOT.exists():
        if action != 'start':
            print('There is no trial here.')
            sys.exit(0)
        ROOT.mkdir(mode=0o700)
        (ROOT / '.trial').write_text(secrets.token_hex(16))
    fd = os.open(ROOT, os.O_DIRECTORY | os.O_NOFOLLOW)
    fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
    require(ROOT.stat().st_uid == os.getuid() and ROOT.stat().st_mode & 0o077 == 0
            and not ROOT.is_mount() and all(not p.is_symlink() and not p.is_mount()
                                          and (p.is_dir() or (p.is_file() and p.stat().st_nlink == 1)) for p in ROOT.iterdir())
            and (ROOT / '.trial').is_file() and re.fullmatch('[0-9a-f]{32}', (ROOT / '.trial').read_text()),
            'That folder is not a private trial folder. Leave it in place and check it first.')
    return (ROOT / '.trial').read_text()


def windows(action):
    def native(path):
        return run(['wslpath', '-w', path])
    port = [(ROOT / 'port').read_text()] if action == 'start' else []
    result = run(['powershell.exe', '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File',
                native(REPO / 'scripts/trial/windows.ps1'), action, marker, native(ROOT / WINDOWS),
                str(PROGRAM), str(DATA), DISTRO, *port], timeout=600 if action == 'start' else 135,
               failure=f'Windows could not {action if action != "status" else "find"} the trial. Check mirrored networking and access to this Linux folder.')
    if action == 'remove' and 'could-not-forget' in result:
        print('Windows could not confirm that it forgot the trial approval key.')
    return result


def artifacts(folder):
    if PROGRAM.exists() and (APP.is_dir() if LINUX_TEST else (ROOT / WINDOWS).is_file()):
        require(not folder, 'This trial already has its programs. Remove the trial to change builds.')
        return
    print('Getting the trial app and the program for Linux…')
    with tempfile.TemporaryDirectory(dir=ROOT) as temp:
        if not folder:
            repo = 'jawadahmedtaj/zerohead'
            failure = 'Could not get the trial. Sign in to GitHub CLI or use start --from with the two downloads.'
            result = json.loads(run(['gh', 'api', f'repos/{repo}/actions/artifacts?name=trial-windows-x86_64'], failure=failure))
            for item in result['artifacts']:
                workflow = item['workflow_run']
                if item['expired'] or workflow['head_branch'] not in ('feature/three-apps', 'feature/trial-kit', 'main'):
                    continue
                number = str(workflow['id'])
                build = json.loads(run(['gh', 'api', f'repos/{repo}/actions/runs/{number}'], failure=failure))
                if (build['event'] == 'workflow_dispatch' and build['path'] == '.github/workflows/desktop-build.yml'
                        and build['conclusion'] == 'success' and build['head_repository']['full_name'] == repo):
                    run(['gh', 'run', 'download', number, '-R', repo, '--pattern', 'trial-*', '--dir', temp], failure=failure)
                    break
            else:
                raise RuntimeError('No completed trial is available. Choose Desktop build → trial on GitHub first.')
            folder = Path(temp)

        def take(name, system):
            path = folder / name
            if not path.is_file():
                path = folder / f'trial-{system}-x86_64' / name
            require(path.is_file(), f'Could not find {name}. Get both trial downloads from the same build.')
            with tempfile.NamedTemporaryFile(dir=ROOT, delete=False) as part, path.open('rb') as src:
                shutil.copyfileobj(src, part)
            os.replace(part.name, ROOT / name)

        take('zerohead', 'linux')
        PROGRAM.chmod(0o700)
        if LINUX_TEST:
            take('linux.tar.gz', 'linux')
            APP.mkdir()
            run(['tar', '-C', APP, '-xzf', ROOT / 'linux.tar.gz'])
        else:
            take(WINDOWS, 'windows')


def service_files():
    # Copy only checked-in sources. In particular no .dev.vars, old state, login
    # or generated files of any other local service can be picked up by Wrangler.
    if not CONNECT.exists():
        print('Preparing sign-in on this computer…')
        with tempfile.TemporaryDirectory(dir=ROOT) as temp:
            work = Path(temp) / 'connect'
            work.mkdir()
            for name in ('src', 'migrations', 'test/app-fixture'):
                shutil.copytree(REPO / 'connect' / name, work / name)
            (work / 'scripts').mkdir()
            for name in ('package.json', 'pnpm-lock.yaml', 'pnpm-workspace.yaml', 'wrangler.jsonc', 'scripts/trial.ts',
                         'scripts/interop-proxy.ts', 'scripts/interop-support.ts'):
                shutil.copyfile(REPO / 'connect' / name, work / name)
            run(['pnpm', 'install', '--frozen-lockfile'], cwd=work, timeout=600,
                failure='Could not get the sign-in programs. Check your internet connection and pnpm in Linux.')
            work.rename(CONNECT)


def identity(pid):
    # field 22 is the start time since boot; a process name can contain spaces and ')'.
    try:
        fields = Path(f'/proc/{pid}/stat').read_text().rsplit(')', 1)[1].split()
        if fields[0] != 'Z' and fields[2] == str(pid) and fields[3] == str(pid):
            return [BOOT, pid, fields[19]]
    except (FileNotFoundError, ProcessLookupError):
        pass
    return None


def running(name):
    path = ROOT / f'{name}.pid'
    if path.exists():
        receipt = json.loads(path.read_text())
        require(isinstance(receipt, list) and len(receipt) == 3,
                'Could not identify a trial process. Restart Linux before removing the trial.')
        pid = receipt[1]
        if isinstance(pid, int) and pid > 1 and identity(pid) == receipt:
            return pid
    return None


def launch(name, command, cwd, env, ready):
    with (ROOT / f'{name}.log').open('wb') as log:
        child = subprocess.Popen(command, cwd=cwd, env=env, start_new_session=True, stdin=subprocess.DEVNULL,
                                 stdout=None if name == 'mail' and sys.stdout.isatty() else log, stderr=log)
    message = f'{LABELS[name]} could not start. Check {name}.log in the trial folder, then try again.'
    try:
        receipt = identity(child.pid)
        require(receipt, message)
        (ROOT / f'{name}.pid').write_text(json.dumps(receipt))
        deadline = time.monotonic() + 90
        while child.poll() is None and time.monotonic() < deadline:
            if ready(child.pid):
                return child.pid
            try:
                child.wait(timeout=0.2)
            except subprocess.TimeoutExpired:
                pass
        raise RuntimeError(message)
    except BaseException:
        if child.poll() is None:
            os.killpg(child.pid, signal.SIGTERM)
        raise


def stop():
    problem = None
    if not LINUX_TEST:
        try:
            windows('stop')
        except RuntimeError as error:
            problem = error
    for name in LABELS:
        pid = running(name)
        if not pid:
            continue
        try:
            fd = os.pidfd_open(pid)
            try:
                if running(name) != pid:
                    continue
                poll = select.poll()
                poll.register(fd, select.POLLIN)
                os.killpg(pid, signal.SIGINT if name == 'team' else signal.SIGTERM)
                require(poll.poll(30000), f'{LABELS[name]} still runs. Try stop again.')
            finally:
                os.close(fd)
        except ProcessLookupError:
            pass
    MAIL.unlink(missing_ok=True)
    if problem:
        raise problem


def get(url):
    at = urlsplit(url)
    require(at.scheme == 'http' and at.hostname == '127.0.0.1' and at.port and at.port > 1024 and at.port != 4747,
            'That address is not for the trial.')
    connection = http.client.HTTPConnection(at.hostname, at.port, timeout=2)
    try:
        connection.request('GET', at.path)
        response = connection.getresponse()
        if response.status == 200:
            return response.read(512).decode()
    except (OSError, http.client.HTTPException):
        pass
    finally:
        connection.close()
    return None


def codes():
    if MAIL.exists():
        url = MAIL.read_text()
        answer = get(url)
        if answer:
            print(f'Open this page for email codes: {url}')
            if re.fullmatch(r'Your zerohead trial code is \d{6}\.', answer):
                print(answer)
            return True
    return False


def browser(offer=False):
    pid = running('team')
    if not pid:
        return
    command = ['node', '--import', 'tsx', 'scripts/trial.ts', 'browser', (ROOT / 'port').read_text(), str(pid)]
    if run(command, cwd=CONNECT, failure='The trial computer did not answer. Check team.log in the trial folder.') == 'ready':
        print('A browser is ready for pictures of pages.')
        return
    print('Pictures of pages need Chromium in Linux.')
    for path in sorted((HOME / '.cache/ms-playwright').glob('chromium-*/chrome-linux*/chrome'), reverse=True):
        if path.is_file() and os.access(path, os.X_OK):
            if offer and sys.stdin.isatty() and input('Use the Chromium already here for the trial? [y/N] ').lower() in ('y', 'yes'):
                failure = 'Check the browser under Settings → Managed browser.'
                require(run(command + [path], cwd=CONNECT, failure=failure) == 'ready', failure)
                print('The trial can now use Chromium.')
            else:
                print(f'In the trial, choose Settings → Managed browser and use {path}')
            break


def start(args):
    require(not args.copy or not DATA.exists(), 'This trial already has data. Remove it first to make a new copy.')
    require(shutil.which('node') and shutil.which('pnpm') and shutil.which('git') and
            int(run(['node', '-p', 'process.versions.node.split(".")[0]'])) >= 22,
            'Install Node 24, pnpm and Git in Linux first.')
    with socket.socket() as service:
        try:
            service.bind(('127.0.0.1', 47932))
        except OSError:
            raise RuntimeError('Something else is using the trial sign-in address. Close it first.') from None
    artifacts(args.source)
    service_files()
    user = ROOT / 'user'
    user.mkdir(exist_ok=True)
    # Only Linux tools, signed in separately. Keep the trial's own installers local too.
    paths = [p for p in os.get_exec_path() if os.path.isabs(p) and not Path(p).is_relative_to('/mnt')
             and not Path(p).resolve().is_relative_to('/mnt')]
    paths.insert(0, str(user / '.local/bin'))
    env = dict(HOME=str(user), PATH=os.pathsep.join(paths), LANG='C.UTF-8', ZEROHEAD_CONNECT_URL=ORIGIN,
               npm_config_prefix=str(user / '.local'), DISABLE_AUTOUPDATER='1', OPENCODE_DISABLE_AUTOUPDATE='1',
               ZEROHEAD_TELEMETRY='0', ZEROHEAD_SERVICE_NAME='zerohead-trial-' + marker)
    require(run([PROGRAM, '--version'], env=env).startswith('zerohead '), 'Get the Linux program again.')
    if args.copy:
        try:
            restore(ROOT, HOME / '.local/share/zerohead', REPO / 'contract/data-names.txt', env)
        except (OSError, ValueError, sqlite3.Error, subprocess.SubprocessError) as error:
            raise RuntimeError('Could not check the copy. Make room for several copies and try again when your team is quiet.') from error
    print('Starting the sign-in service on this computer…')
    runtime = dict(env, PATH=os.environ['PATH'], CI='true', WRANGLER_SEND_METRICS='false',
                   XDG_CONFIG_HOME=str(ROOT / 'config'), WRANGLER_LOG_PATH=str(ROOT / 'logs'))
    wrangler = ['node', 'node_modules/wrangler/bin/wrangler.js']
    local = ['--local', '--persist-to', ROOT / 'state']
    run(wrangler + ['d1', 'migrations', 'apply', 'zerohead-connect'] + local, cwd=CONNECT, env=runtime, timeout=120,
        failure='Could not prepare the trial accounts. Check free space and the logs in the trial folder.')
    MAIL.unlink(missing_ok=True)
    launch('mail', ['node', '--import', 'tsx', 'scripts/trial.ts', 'mail'], CONNECT, runtime, lambda _: codes())
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        inspector = str(probe.getsockname()[1])
    require(inspector not in ('4747', '47932'), 'Try start again to get another address.')
    launch('service', wrangler + ['dev'] + local + ['--ip', '127.0.0.1', '--port', '47932', '--inspector-port', inspector,
           '--assets', 'test/app-fixture', '--env-file', ROOT / 'service.env', '--show-interactive-dev-session=false',
           '--log-level', 'warn'], CONNECT, runtime, lambda _: bool(get(ORIGIN + '/health')))
    print('Opening your trial computer…')
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        port = str(probe.getsockname()[1])
    require(port != '4747', 'Try start again to get another address.')
    (ROOT / 'port').write_text(port)
    env.update(ZEROHEAD_PORT=port, ZEROHEAD_HOME=str(DATA))
    launch('team', [PROGRAM, '--home', DATA, '--port', port, 'serve'], ROOT, env,
           lambda _: (DATA / 'access.json').exists() and get(f'http://127.0.0.1:{port}/api/health'))
    browser(offer=True)
    print('Opening zerohead trial. The first time can take a few minutes…')
    if LINUX_TEST:
        window = ROOT / 'choices/zerohead-trial/window.pid'
        window.unlink(missing_ok=True)
        launch('window', [APP / 'bin/zerohead trial'], ROOT,
               dict(os.environ, **env, ZEROHEAD_APP_HOME=str(ROOT / 'choices')),
               lambda pid: window.exists() and window.read_text() == str(pid))
    else:
        windows('start')
    print('Use a separate account for this trial. Your codes appear here and on the page above.')


def main():
    global marker
    parser = argparse.ArgumentParser(prog='scripts/trial.sh')
    parser.add_argument('action', choices=['start', 'stop', 'status', 'remove'])
    parser.add_argument('--copy', action='store_true')
    parser.add_argument('--from', dest='source', type=Path)
    args = parser.parse_args()
    require(args.action == 'start' or not (args.copy or args.source), 'Use --copy or --from only with start.')
    require(LINUX_TEST or (DISTRO and shutil.which('powershell.exe') and shutil.which('wslpath')),
            'Open Ubuntu on Windows and start the trial there.')
    marker = lock(args.action)
    if args.action == 'status':
        for name, label in LABELS.items():
            state = windows('status') if name == 'window' and not LINUX_TEST else ('running' if running(name) else 'stopped')
            print(f'{label}: {state}')
        if running('mail'):
            codes()
        browser()
    elif args.action == 'start':
        require(not any(running(name) for name in LABELS), 'Use status to see the trial, or stop before starting it again.')
        try:
            start(args)
        except BaseException:
            stop()
            raise
    else:
        if args.action == 'remove' and input('Delete the trial and all its data in Linux and Windows? Type yes: ') != 'yes':
            print('Kept the trial.')
            return
        stop()
        if args.action == 'remove':
            if not LINUX_TEST:
                windows('remove')
            shutil.rmtree(ROOT)
            print('Removed the trial.')
        else:
            print('Stopped the trial. Your trial data is saved.')


if __name__ == '__main__':
    try:
        main()
    except RuntimeError as error:
        sys.exit(str(error))
    except (OSError, ValueError, sqlite3.Error, subprocess.SubprocessError, shutil.Error, KeyboardInterrupt, EOFError):
        sys.exit('That step did not finish. Check the downloads, free space and Windows access, then try again.')
