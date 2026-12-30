"""One comparison for the deploy triggers and the publication gates."""
import os
import sys
import time

from release_stage import api, output, require, tree

LIVE = {'connect': 'The live service answers', 'site': 'The live site serves this build'}


def changes(before, head):
    a, b = tree(before), tree(head)
    changed = {key for key in a.keys() | b.keys() if a.get(key) != b.get(key)}
    result = {'connect': 'connect' in changed, 'site': bool({'site', 'design'} & changed),
              'program': 'Cargo.toml' in changed, 'android': False}
    if 'mobile' in changed:
        def properties(root):
            return tree(root['mobile'][1]).get('gradle.properties') if 'mobile' in root else None
        result['android'] = properties(a) != properties(b)
    return result


def deployed(service, head):
    path = f'deploy-{service}.yml'
    repo = os.environ['GITHUB_REPOSITORY']
    runs = api(f'actions/workflows/{path}/runs?branch=main&head_sha={head}&per_page=100')
    for run in runs['workflow_runs']:
        if not (run['head_sha'] == head and run['head_branch'] == 'main' and
                run['repository']['full_name'] == repo == run['head_repository']['full_name'] and
                run['path'] == '.github/workflows/' + path and run['event'] in ('push', 'workflow_dispatch')):
            continue
        if run['status'] != 'completed':
            return False
        require(run['conclusion'] == 'success', f"{path} run {run['id']} ended {run['conclusion']}")
        # The site workflow can succeed with deployment skipped. Require the
        # actual probe, including on partial reruns, before opening the gate.
        jobs = api(f"actions/runs/{run['id']}/jobs?filter=latest&per_page=100")['jobs']
        require(any(j['name'] == 'Deploy' and j['conclusion'] == 'success' and
                    any(s['name'] == LIVE[service] and s['conclusion'] == 'success' for s in j['steps'])
                    for j in jobs), f'{path} skipped deployment or its live check')
        return True
    return False


def wait(required, head, probe=deployed, clock=time.monotonic, pause=time.sleep):
    deadline = clock() + 600
    pending = set(required)
    print(f'Deployments required for {head}: {sorted(pending)}', flush=True)
    while pending:
        for service in sorted(pending):
            if probe(service, head):
                pending.remove(service)
                print(f'{service} deployed and answering', flush=True)
        left = deadline - clock()
        require(left > 0, f'deployment deadline reached: {sorted(pending)}')
        if pending:
            # Four publishers may wait at once. Leave room in the repository's
            # shared Actions API allowance even if both deploys take ten minutes.
            pause(min(10, left))


def main(action):
    head = os.environ['GITHUB_SHA']
    before = os.environ.get('BEFORE')
    if not before or before == '0' * 40:  # manual publication or existing tag
        before = api(f'git/commits/{head}')['parents'][0]['sha']
    changed = changes(before, head)
    if action == 'wait':
        wait([k for k in LIVE if changed[k]], head)
    else:
        output('changed', str(changed[action]).lower())


if __name__ == '__main__':
    try:
        main(sys.argv[1])
    except Exception as error:
        sys.exit(f'::error::Cannot publish: {error}. Check the deployments for this commit.')
