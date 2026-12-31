"""Exercise the manual lane with real nested archives and simulated external commands."""
import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import patch

import probe_go_platform as probe
import go_candidate
from go_contract import candidate_version
from check_go_platform import PLUGIN_IDS, digest
from test_build import archive, plugin
from test_go_platform import info


def product(home, role):
    meta = info() if role == 'idea' else info('IC', 'OpenIDE', probe.OPENIDE_BUILD)
    (home / 'modules').mkdir(parents=True)
    (home / 'product-info.json').write_text(json.dumps(meta))
    (home / 'build.txt').write_text('IC-' + meta['buildNumber'])
    (home / 'modules/module-descriptors.jar').write_bytes(archive({'module.xml': role}))


def asset(name, data):
    return dict(id=42, name=name, expired=False, digest='sha256:' + hashlib.sha256(data).hexdigest())


class ProbeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.work, self.output = self.root / 'work', self.root / 'report'
        self.work.mkdir()
        self.openide, self.idea = self.root / 'pinned', self.root / 'idea'
        product(self.openide, 'openide')
        product(self.idea, 'idea')
        cache = self.root / 'openide-downloads'
        cache.mkdir()
        (cache / probe.OPENIDE_ARCHIVE).write_bytes(b'pinned')
        self.sha = '1' * 40
        self.enterContext(patch.dict(os.environ, GITHUB_REPOSITORY='owner/tools', GITHUB_SHA=self.sha,
            BUILD_RUN_ID='123', IDEA_VERSION='2026.3.2', OPENIDE_HOME=str(self.openide),
            RUNNER_TEMP=str(self.root), OPENIDE_ACQUIRED='success', GH_TOKEN='mock'))
        self.build = dict(id=123, path='.github/workflows/build.yml', head_sha=self.sha, event='push',
                          head_repository=dict(full_name='owner/tools'), status='completed', conclusion='success')
        self.inner = plugin()
        os.environ.update(BUILD_ARTIFACT_ID='42', PLUGIN_SHA256=hashlib.sha256(self.inner).hexdigest())
        self.outer = archive({f'go-tools-{candidate_version()}.zip': self.inner})
        self.artifact = asset('go-tools', self.outer)
        self.release = dict(tag_name='idea/2026.3.2', draft=False, prerelease=False)
        self.jar = archive({'META-INF/MANIFEST.MF': 'Main-Class: fixture\n'})
        self.java = 'openjdk version "25.0.1"'
        self.calls = []
        self.enterContext(patch('subprocess.check_output', side_effect=self.metadata))
        self.enterContext(patch('subprocess.run', side_effect=self.execute))
        self.enterContext(contextlib.redirect_stdout(io.StringIO()))

    def metadata(self, command, **kwargs):
        if command == ['java', '-version']:
            return self.java
        self.assertEqual(command[:2], ['gh', 'api'])
        path = command[2]
        if path == 'repos/owner/tools/actions/runs/123':
            return json.dumps(self.build)
        if path.endswith('/123/artifacts?name=go-tools'):
            return json.dumps(dict(total_count=1, artifacts=[self.artifact]))
        self.assertEqual(path, 'repos/JetBrains/intellij-community/releases/tags/idea%2F2026.3.2')
        stream = io.BytesIO()
        with tarfile.open(fileobj=stream, mode='w:gz') as tar:
            tar.add(self.idea, arcname='idea-IC')
        self.tar = stream.getvalue()
        self.release.setdefault('assets', [asset('idea-aarch64.tar.gz', b'arm'), asset('idea.tar.gz', self.tar)])
        return json.dumps(self.release)

    def execute(self, command, **kwargs):
        self.assertTrue(kwargs['check'])
        if command[0] == 'gh':
            if command[2] == 'repos/owner/tools/actions/artifacts/42/zip':
                kwargs['stdout'].write(self.outer)
            else:
                self.assertEqual(command[2:], ['repos/JetBrains/intellij-community/releases/assets/42',
                                               '-H', 'Accept: application/octet-stream'])
                kwargs['stdout'].write(self.tar)
        elif command[0] == 'curl':
            self.assertEqual(command[-1], probe.VERIFIER_URL)
            Path(command[-2]).write_bytes(self.jar)
        else:
            self.assertNotIn('GH_TOKEN', os.environ)
            self.assertEqual(command[:2], ['java', '-jar'])
            self.assertEqual(command[3], 'check-plugin')
            self.assertIn('-offline', command)
            self.assertEqual(Path(command[4]).read_bytes(), self.inner)
            reports = Path(command[-1])
            self.calls.append(reports.name)
            build = (Path(command[5]) / 'build.txt').read_text()
            path = reports / build / 'plugins' / PLUGIN_IDS['go'] / candidate_version()
            path.mkdir(parents=True)
            (path / 'verification-verdict.txt').write_text('Compatible')

    def check(self, expected=False):
        self.assertEqual(probe.probe(self.work, self.output), expected)
        result = json.loads((self.output / 'probe.json').read_text())
        self.assertEqual(result['staticPassed'], expected)
        return result['inputs']

    def test_one_zip_provenance_and_raw_metadata(self):
        inputs = self.check(True)
        self.assertEqual(self.calls, ['openide', 'idea'])
        self.assertEqual(inputs['build']['artifactId'], 42)
        self.assertEqual(inputs['build']['pluginSha256'], hashlib.sha256(self.inner).hexdigest())
        self.assertEqual(inputs['idea']['sha256'], hashlib.sha256(self.tar).hexdigest())
        self.assertEqual(inputs['verifier']['sha256'], hashlib.sha256(self.jar).hexdigest())
        self.assertEqual(inputs['verifier']['version'], probe.VERIFIER)
        for role, home in [('openide', self.openide), ('idea', self.idea)]:
            for name in ('product-info.json', 'build.txt'):
                self.assertEqual((self.output / role / name).read_bytes(), (home / name).read_bytes())
            self.assertEqual(inputs[role]['descriptorsSha256'], digest(home / 'modules/module-descriptors.jar'))
        with self.assertRaises(FileExistsError):
            probe.probe(self.work, self.output)

    def test_build_manifest_and_gui_download(self):
        folder = self.root / 'distributions'
        folder.mkdir()
        (folder / f'go-tools-{candidate_version()}.zip').write_bytes(self.inner)
        with contextlib.chdir(self.root), patch.dict(os.environ, GITHUB_RUN_ID='123', GITHUB_STEP_SUMMARY='step.md'):
            go_candidate.publish(folder)
            manifest = json.loads(Path('go-candidate.json').read_text())
            self.assertEqual(manifest, go_candidate.requested())
            self.assertIn(manifest['pluginSha256'], Path('step.md').read_text())
            with patch('sys.argv', ['go_candidate.py', 'fetch', 'gui']):
                go_candidate.main()
            self.assertEqual(Path('gui/go-tools.zip').read_bytes(), self.inner)
            go_candidate.compare(json.loads(Path('gui/go-source.json').read_text()), manifest)

    def test_different_artifact_or_inner_zip(self):
        for change, key in [(dict(BUILD_ARTIFACT_ID='43'), 'artifactId'),
                            (dict(PLUGIN_SHA256='f' * 64), 'pluginSha256')]:
            with patch.dict(os.environ, change), self.assertRaisesRegex(ValueError, key):
                probe.build_zip(self.work, {})

    def remove_from_idea(self, key, value):
        path = self.idea / 'product-info.json'
        data = json.loads(path.read_text())
        data[key].remove(value)
        path.write_text(json.dumps(data))

    def test_missing_java_preserves_positive_verifier_but_blocks_feature_claim(self):
        self.remove_from_idea('bundledPlugins', 'com.intellij.java')
        self.check()
        row = json.loads((self.output / 'verification/summary.json').read_text())['targets']['idea']
        self.assertEqual(row['loadPrerequisites'], 'PASS')
        self.assertEqual(row['verifierStatus'], 'PASS')
        self.assertEqual(row['verdict'], 'Compatible')
        self.assertFalse(row['featurePrerequisites']['wizardJava'])
        self.assertEqual(row['runtime'], 'NOT_RUN')

    def test_problems_view_absent_keeps_both_targets_eligible(self):
        self.remove_from_idea('bundledPlugins', 'com.intellij.problemsView')
        self.check(True)
        self.assertEqual(self.calls, ['openide', 'idea'])

    def test_missing_coverage_skips_only_affected_target(self):
        self.remove_from_idea('modules', 'com.intellij.modules.coverage')
        self.check()
        self.assertEqual(self.calls, ['openide'])
        row = json.loads((self.output / 'verification/summary.json').read_text())['targets']['idea']
        self.assertEqual(row['loadPrerequisites'], 'FAIL')
        self.assertEqual(row['verifierStatus'], 'NOT_RUN')

    def test_invalid_descriptor_has_summary_even_when_github_digests_match(self):
        from test_build import production_entries, distribution
        entries = production_entries('go')
        entries['META-INF/go-textmate.xml'] = b'<broken>'
        self.inner = archive(distribution('go', entries))
        self.outer = archive({'go-tools.zip': self.inner})
        os.environ['PLUGIN_SHA256'] = hashlib.sha256(self.inner).hexdigest()
        self.artifact = asset('go-tools', self.outer)
        self.check()
        self.assertEqual(self.calls, [])
        summary = json.loads((self.output / 'verification/summary.json').read_text())
        self.assertIn('go-textmate.xml', summary['contractError'])
        self.assertFalse(summary['staticPassed'])

    def test_stripped_oss_preserves_other_verdict(self):
        (self.idea / 'modules/module-descriptors.jar').unlink()
        inputs = self.check()
        self.assertIn('Incomplete Verifier input', inputs['idea']['error'])
        self.assertEqual(self.calls, ['openide'])
        results = json.loads((self.output / 'verification/summary.json').read_text())
        self.assertEqual(results['targets']['openide']['stage'], 'compatible')
        self.assertEqual(results['targets']['idea']['stage'], 'input')
        self.assertFalse(results['staticPassed'])

    def test_missing_openide_still_checks_oss(self):
        os.environ['OPENIDE_ACQUIRED'] = 'failure'
        self.assertFalse(self.check()['openide']['available'])
        self.assertEqual(self.calls, ['idea'])

    def test_no_iu_substitution(self):
        (self.idea / 'product-info.json').write_text(json.dumps(info('IU')))
        self.assertIn('Wrong product', self.check()['idea']['error'])
        self.assertEqual(self.calls, ['openide'])

    def test_inconsistent_build_and_bad_descriptors(self):
        (self.openide / 'build.txt').write_text('IC-263.0')
        (self.idea / 'modules/module-descriptors.jar').write_bytes(b'bad')
        inputs = self.check()
        self.assertIn('build.txt differs', inputs['openide']['error'])
        self.assertFalse(inputs['idea']['available'])
        self.assertEqual(self.calls, [])

    def test_cannot_borrow_another_products_metadata(self):
        jar = self.idea / 'modules/module-descriptors.jar'
        jar.unlink()
        jar.symlink_to(self.openide / 'modules/module-descriptors.jar')
        self.assertFalse(self.check()['idea']['available'])
        self.assertEqual(self.calls, ['openide'])

    def test_untrusted_inputs_do_not_select_a_source(self):
        with patch.dict(os.environ, IDEA_VERSION='2026.3.2/other', BUILD_RUN_ID='123?other'):
            inputs = self.check()
        self.assertIn('numbered', inputs['idea']['error'])
        self.assertIn('numeric', inputs['build']['error'])
        self.assertFalse(self.calls)

    def test_changed_inner_zip_stops_verification(self):
        original = probe.verifier

        def swap(work, row):
            (work / 'go-tools.zip').write_bytes(self.inner + b'other bytes')
            return original(work, row)

        with patch.object(probe, 'verifier', side_effect=swap):
            self.check()
        self.assertFalse(self.calls)
        self.assertIn('differ from the acquired files', (self.output / 'probe.json').read_text())

    def test_changed_verifier_between_targets_stops_second_invocation(self):
        original = self.execute

        def mutate(command, **kwargs):
            original(command, **kwargs)
            if command[0] == 'java':
                Path(command[2]).write_bytes(b'changed')

        with patch('subprocess.run', side_effect=mutate):
            self.check()
        self.assertEqual(self.calls, ['openide'])
        self.assertIn('changed during verification', (self.output / 'verification/summary.json').read_text())

    def test_wrong_revision_workflow_or_fork(self):
        for change in (dict(head_sha='2'*40), dict(path='other.yml'), dict(event='pull_request'),
                       dict(head_repository=dict(full_name='fork/tools')), dict(conclusion='failure')):
            with patch.dict(self.build, change), self.assertRaisesRegex(ValueError, 'Build'):
                probe.build_zip(self.work, {})

    def test_failed_host_workflow_blocks_before_fetch(self):
        with patch.dict(self.build, conclusion='failure'), patch.object(go_candidate, 'download_asset') as download:
            with self.assertRaisesRegex(ValueError, 'completed/failure.*both Host jobs'):
                probe.build_zip(self.work, {})
            download.assert_not_called()

    def test_bad_archive_digest_or_expired_artifact(self):
        self.artifact['expired'] = True
        with self.assertRaisesRegex(ValueError, 'Expired'):
            probe.build_zip(self.work, {})
        self.artifact['expired'] = False
        self.outer += b'extra'
        self.release['assets'] = [asset('idea.tar.gz', b'other')]
        inputs = self.check()
        for key in ('idea', 'build'):
            self.assertIn('differs from GitHub', inputs[key]['error'])
        self.assertFalse(self.calls)

    def test_ambiguous_archives(self):
        self.release['assets'] = [asset('one.tar.gz', b'1'), asset('two.tar.gz', b'2')]
        self.outer = archive({'a.zip': self.inner, 'b.zip': self.inner})
        self.artifact = asset('go-tools', self.outer)
        inputs = self.check()
        self.assertIn('unique Linux', inputs['idea']['error'])
        self.assertIn('one inner', inputs['build']['error'])
        self.assertFalse(self.calls)

    def test_bad_java_and_invalid_jar_do_not_run(self):
        self.java = 'openjdk version "21.0.1"'
        self.jar = b'not a jar'
        inputs = self.check()
        self.assertFalse(inputs['java']['available'] or inputs['verifier']['available'])
        self.assertTrue(inputs['idea']['available'] and inputs['openide']['available'])
        self.assertFalse(self.calls)
