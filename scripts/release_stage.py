"""Select immutable Actions artifacts. Never run code from another checkout."""
import datetime as dt
import hashlib
import json
import os
import re
import subprocess
import sys
from functools import lru_cache
from pathlib import Path

WORKFLOW = '.github/workflows/release-build.yml'
SYSTEMS = ('linux-x86_64', 'macos-aarch64', 'windows-x86_64')
BUILDS = ['android-unsigned'] + [prefix + s for s in SYSTEMS for prefix in ('build-', 'desktop-')]
ERRORS = (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError)


def require(ok, why):
    if not ok:
        raise ValueError(why)


def api(path):
    repo = os.environ['GITHUB_REPOSITORY']
    return json.loads(subprocess.check_output(['gh', 'api', f'repos/{repo}/{path}'], timeout=20))


def output(key, value):
    with open(os.environ['GITHUB_OUTPUT'], 'a') as f:
        print(f'{key}={value}', file=f)


@lru_cache(None)
def tree(sha):
    # Nonrecursive: compare Git's object IDs AND modes. No diff file cap, rename
    # detection, ignored submodules or assumptions about the merge's parents.
    require(re.fullmatch('[0-9a-f]{40}', sha), 'missing commit or tree')
    data = api('git/trees/' + sha)
    require(data['truncated'] is False and data['tree'], 'incomplete Git tree')
    return {e['path']: (e['mode'], e['sha']) for e in data['tree']}


def inputs_of(sha):
    root = tree(sha).copy()
    for name, mode in [('CHANGELOG.md', '100644'), ('plan', '040000')]:
        if root.get(name, (None,))[0] == mode:
            del root[name]
    mode, site = root.pop('site')
    require(mode == '040000', 'site is not a directory')
    for name, item in tree(site).items():
        if name != 'content' or item[0] != '040000':
            root['site/' + name] = item
    return root


def versions(read=lambda path: Path(path).read_text()):
    def field(path, pattern):
        matches = re.findall(pattern, read(path), re.M)
        require(len(matches) == 1, f'expected one version or build in {path}')
        return matches[0]
    semver = r'([0-9]+\.[0-9]+\.[0-9]+)'
    return [field('Cargo.toml', '^version = "' + semver + '"$'),
            field('mobile/gradle.properties', r'^zerohead\.version=' + semver + '$'),
            field('mobile/gradle.properties', r'^zerohead\.build=([0-9]+)$')]


def timestamp(s):
    return dt.datetime.fromisoformat(s.replace('Z', '+00:00'))


def artifacts(run_id, sha, now):
    data = api(f'actions/runs/{run_id}/artifacts?per_page=100')
    found = {}
    for a in data['artifacts']:
        r = a['workflow_run']
        require(r['id'] == run_id and r['head_sha'] == sha and
                r['head_repository_id'] == r['repository_id'], 'wrong artifact origin')
        require(not a['expired'] and timestamp(a['expires_at']) > now + dt.timedelta(hours=2),
                'artifact expired or about to expire')
        require(a['size_in_bytes'] > 0 and re.fullmatch('sha256:[0-9a-f]{64}', a['digest']),
                'missing artifact or digest')
        found[a['name']] = [int(a['id']), a['digest']]
    require(len(found) == data['total_count'], 'ambiguous artifacts')
    return found


def seal(found, sha, expected):
    # The last job runs only after every build and installer test. Bind its
    # success to these exact artifact IDs, even across partial reruns.
    record = {'sha': sha, 'versions': expected, 'files': {k: found[k] for k in BUILDS}}
    text = json.dumps(record, sort_keys=True)
    return 'stage-' + hashlib.sha256(text.encode()).hexdigest(), text


def match(run, head, expected, now):
    repo = os.environ['GITHUB_REPOSITORY']
    require(run['repository']['full_name'] == repo == run['head_repository']['full_name'], 'fork or wrong repository')
    require(run['path'] == WORKFLOW and run['event'] == 'workflow_dispatch' and
            run['display_title'] == 'Stage release', 'not a manual stage')
    require(run['status'] == 'completed' and run['conclusion'] == 'success', 'unfinished or failed stage')
    require(dt.timedelta(0) <= now - timestamp(run['created_at']) < dt.timedelta(days=14), 'old stage')
    sha = run['head_sha']
    if sha != head:
        a, b = inputs_of(sha), inputs_of(head)
        changes = sorted(k for k in a.keys() | b.keys() if a.get(k) != b.get(k))
        require(not changes, f'different inputs: {changes[:5]!r}')
    found = artifacts(run['id'], sha, now)
    name, _ = seal(found, sha, expected)
    require(name in found, 'missing successful final check for these artifacts and versions')
    return {k: found[k][0] for k in BUILDS}


def select(head, expected, requested=''):
    now = dt.datetime.now(dt.timezone.utc)
    if requested:
        require(re.fullmatch('[1-9][0-9]*', requested), 'expected a staging run ID')
        run = api(f'actions/runs/{requested}')
        require(run['workflow_id'] == api('actions/workflows/release-build.yml')['id'], 'wrong workflow ID')
        runs = [run]
    else:
        runs = api('actions/workflows/release-build.yml/runs?event=workflow_dispatch&per_page=100')['workflow_runs']
    for run in runs:
        if not requested and run['display_title'] != 'Stage release':
            continue
        try:
            files = match(run, head, expected, now)
        except ERRORS as error:
            print(f"Stage {run['id']} refused: {error}", file=sys.stderr)
            continue
        print(f"Stage {run['id']} fits {head}: {expected}", file=sys.stderr)
        return run['id'], files
    raise ValueError('no matching completed stage')


def main(command, requested=''):
    head = os.environ['GITHUB_SHA']
    expected = versions()
    if command == 'seal':
        found = artifacts(int(os.environ['GITHUB_RUN_ID']), head, dt.datetime.now(dt.timezone.utc))
        name, text = seal(found, head, expected)
        Path('stage.json').write_text(text)
        output('seal', name)
        return
    require(command == 'select', 'expected seal or select')
    output('version', expected[0])
    output('android', expected[1])
    try:
        run, files = select(head, expected, requested)
        if requested:
            automatic, _ = select(head, expected)
            require(automatic == run, f'automatic selection would take stage {automatic} instead')
    except ERRORS as error:
        if requested:
            raise
        print(f'::notice::Building from this commit: {error}')
        return
    output('files', json.dumps(files))
    output('run', run)


if __name__ == '__main__':
    main(*sys.argv[1:])
