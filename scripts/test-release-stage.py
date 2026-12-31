"""Exercise the selector and deployment gates with actual Git object identities."""
import datetime as dt
from io import BytesIO
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import release_stage as stage
import release_deploy as deploy
import release_status as status


def git(*args):
    return subprocess.check_output(['git', *args], text=True).strip()


class Release(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(folder.name)
        git('init', '-q')
        git('config', 'user.email', 'test@example.invalid')
        git('config', 'user.name', 'test')
        self.sha = self.commit({'Cargo.toml': 'version = "1.2.3"', 'site/code': 'a', 'site/content/a': 'b',
                                'mobile/gradle.properties': 'zerohead.version=0.3.0\nzerohead.build=4'})
        self.now = dt.datetime.now(dt.timezone.utc)
        repo = {'full_name': os.environ['GITHUB_REPOSITORY']}
        self.run_data = dict(id=1, repository=repo, head_repository=repo, path=stage.WORKFLOW,
                             head_sha=self.sha, display_title='Stage release', event='workflow_dispatch',
                             created_at=self.now.isoformat(), status='completed', conclusion='success')
        self.files = {name: [i, 'sha256:' + '1' * 64] for i, name in enumerate(stage.BUILDS, 1)}
        name, _ = stage.seal(self.files, self.sha, stage.versions())
        self.files[name] = [8, 'sha256:' + '2' * 64]
        self.enterContext(patch.object(stage, 'api', self.api))
        stage.tree.cache_clear()

    def commit(self, files):
        for name, text in files.items():
            dest = Path(name)
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_text(text)
        git('add', '.')
        git('commit', '-qm', 'fixture', '--allow-empty')
        return git('rev-parse', 'HEAD')

    def api(self, path):
        if path.startswith('git/trees/'):
            entries = []
            for line in git('ls-tree', path.split('/')[-1]).splitlines():
                mode, _, sha, name = line.split()
                entries.append(dict(path=name, mode=mode, sha=sha))
            return dict(tree=entries, truncated=False)
        self.assertIn('runs/1/artifacts', path)
        r = dict(id=1, head_sha=self.sha, repository_id=1, head_repository_id=1)
        expires = self.now + dt.timedelta(days=10)
        return dict(total_count=len(self.files), artifacts=[
            dict(name=k, id=i, digest=d, expired=False, expires_at=expires.isoformat(), size_in_bytes=1, workflow_run=r)
            for k, (i, d) in self.files.items()])

    def matches(self, **override):
        return stage.match(dict(self.run_data, **override), git('rev-parse', 'HEAD'), stage.versions(), self.now)

    def test_merge_and_exceptions(self):
        self.assertEqual(len(self.matches()), 7)
        self.commit({})
        self.assertEqual(len(self.matches()), 7)
        self.commit({'site/content/a': 'new', 'plan/day': 'b', 'CHANGELOG.md': 'a'})
        self.assertEqual(len(self.matches()), 7)
        self.commit({'site/content-other/a': 'x'})
        with self.assertRaisesRegex(ValueError, 'different inputs'):
            self.matches()

    def test_version(self):
        self.commit({'Cargo.toml': 'version = "1.3.0"'})
        with self.assertRaises(ValueError):
            self.matches()
        with self.assertRaisesRegex(ValueError, 'versions'):
            stage.match(self.run_data, self.sha, stage.versions(), self.now)

    def test_provenance_and_parts(self):
        for change in [dict(event='push'), dict(path='other.yml'), dict(conclusion='failure'),
                       dict(head_repository={'full_name': 'fork/repo'}), dict(status='in_progress'),
                       dict(created_at=(self.now - dt.timedelta(days=14)).isoformat())]:
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.matches(**change)
        self.files['android-unsigned'][0] += 100
        with self.assertRaises(ValueError):
            self.matches()
        self.files.pop('desktop-macos-aarch64')
        with self.assertRaises(KeyError):
            self.matches()

    def test_push_paths(self):
        self.assertFalse(any(deploy.changes(self.sha, self.commit({'plan/day': 'x'})).values()))
        head = self.commit({'connect/new': 'x', 'design/new': 'y', 'mobile/gradle.properties': 'a', 'Cargo.toml': 'b'})
        self.assertTrue(all(deploy.changes(self.sha, head).values()))

    def test_live(self):
        run = dict(self.run_data, head_branch='main', path='.github/workflows/deploy-site.yml', event='push')
        jobs = [{'name': 'Deploy', 'conclusion': 'success', 'steps': [dict(name=deploy.LIVE['site'], conclusion='success')]}]
        with patch.object(deploy, 'api', side_effect=lambda path: dict(workflow_runs=[run], jobs=jobs)):
            self.assertFalse(deploy.deployed('site', 'other'))
            self.assertTrue(deploy.deployed('site', self.sha))
            jobs[0]['steps'][0]['conclusion'] = 'skipped'
            with self.assertRaisesRegex(ValueError, 'skipped'):
                deploy.deployed('site', self.sha)
            run['conclusion'] = 'failure'
            with self.assertRaisesRegex(ValueError, 'failure'):
                deploy.deployed('site', self.sha)

    def test_deadline(self):
        elapsed = []
        def check(services, threshold):
            deploy.wait(services, self.sha, lambda service, head: sum(elapsed) >= threshold,
                        lambda: sum(elapsed), elapsed.append)
        check([], 999)
        self.assertEqual(sum(elapsed), 0)
        check(['site'], 10)
        self.assertEqual(sum(elapsed), 10)
        with self.assertRaisesRegex(ValueError, 'deadline'):
            check(['connect'], 999)
        self.assertEqual(sum(elapsed), 610)

    def test_status(self):
        def answer(request, timeout):
            key = request.full_url.split('?')[0].split('/')[-1]
            if key == 'health':
                return BytesIO(b'{"ok":true}')
            if not key:
                page = BytesIO()
                page.headers = {'X-Zerohead-Build': 'test-site'}
                return page
            if key.endswith('.json'):
                return BytesIO(b'{"zerohead":"1.2.3","version":"1.2.3","platforms":{"darwin-aarch64":{"signature":"test","url":"/releases/1.2.3/app"}}}')
            return BytesIO(b'version=1.2.3\n')
        with patch.object(status, 'urlopen', answer):
            self.assertEqual(status.public('Connect'), 'ok')
            self.assertEqual(status.public('Website'), 'build test-site')
            self.assertEqual(status.public('android'), '1.2.3')
            self.assertEqual(status.public('desktop-macos-aarch64.json'), '1.2.3 (app 1.2.3)')
            self.assertIn('unknown', status.public('desktop-windows-x86_64.json'))


if __name__ == '__main__':
    os.environ['GITHUB_REPOSITORY'] = 'example/repo'
    unittest.main(verbosity=2)
