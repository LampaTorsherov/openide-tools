import json
from pathlib import Path
import platform
import tempfile
import unittest
import zipfile
from io import BytesIO
import xml.etree.ElementTree as ET

import report
import run_ide


class ReportTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        (self.root / 'cases').mkdir()

    def tearDown(self):
        self.temp.cleanup()

    def write(self, name, obj):
        (self.root / name).write_text(json.dumps(obj))

    def fill_ide(self, suite='integration'):
        for id in report.expected_cases(suite):
            self.write(f'cases/{id}.json', {'runId': 'fixture-run', 'id': id, 'status': 'PASS', 'seconds': 1})
        self.write('runner.json', {'runId': 'fixture-run', 'suite': suite, 'error': None})
        self.write('finished.json', {'runId': 'fixture-run', 'suite': suite, 'failed': []})
        self.write('ide-environment.json', {'runId': 'fixture-run', 'build': run_ide.BUILD})
        if suite in ('ui', 'all'):
            (self.root / 'geometry').mkdir(exist_ok=True)
            (self.root / 'screenshots').mkdir(exist_ok=True)
            for id, count in {'U02-project-structure': 28, 'U03-global-settings': 4,
                              'U04-run-build': 4, 'U05-run-test': 4, 'U06-run-tool': 4,
                              'U07-settings-apply-cancel': 1}.items():
                for i in range(count):
                    self.write(f'geometry/{id}-{i}.json', {'fixture': True})
                    (self.root / f'screenshots/{id}-{i}.png').write_bytes(b'test-only')

    def evaluate(self, suite):
        records, errors = report.read_native(self.root) if suite == 'native' else report.read_ide(self.root, suite)
        summary = report.write_report(self.root, suite, records, errors, 'fixture')
        self.assertTrue((self.root / 'junit.xml').exists())
        self.assertTrue((self.root / 'report.html').exists())
        return summary

    def test_complete_real_record_set_passes(self):
        self.fill_ide('all')
        result = self.evaluate('all')
        self.assertTrue(result['success'])
        self.assertEqual(len(report.expected_cases('all')), result['pass'])

    def test_missing_result_does_not_pass(self):
        self.fill_ide()
        (self.root / 'cases/I04-gopls.json').unlink()
        result = self.evaluate('integration')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['notRun'])
        self.assertIn('I04-gopls', (self.root / 'junit.xml').read_text())

    def test_missing_startup_records_do_not_pass(self):
        result = self.evaluate('ui')
        self.assertFalse(result['success'])
        self.assertEqual(len(report.expected_cases('ui')), result['notRun'])
        self.assertTrue(result['infrastructureErrors'])

    def test_failed_case_and_inconsistent_completion(self):
        self.fill_ide()
        self.write('cases/I05-build.json', {'runId': 'fixture-run', 'id': 'I05-build', 'status': 'FAIL', 'seconds': 1, 'error': '<unsafe>'})
        result = self.evaluate('integration')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['fail'])
        self.assertTrue(result['infrastructureErrors'])
        self.assertIn('&lt;unsafe&gt;', (self.root / 'report.html').read_text())

    def test_unexpected_and_corrupt_cases_do_not_pass(self):
        self.fill_ide()
        self.write('cases/unexpected.json', {'id': 'unexpected', 'status': 'PASS', 'seconds': 0})
        (self.root / 'cases/I05-build.json').write_text('{')
        self.assertFalse(self.evaluate('integration')['success'])

    def test_runner_error_even_if_all_case_records_pass(self):
        self.fill_ide()
        self.write('runner.json', {'runId': 'fixture-run', 'suite': 'integration', 'error': 'launcher failed'})
        self.assertFalse(self.evaluate('integration')['success'])

    def test_stale_case_and_missing_ui_evidence_do_not_pass(self):
        self.fill_ide('all')
        self.write('cases/I05-build.json', {'runId': 'stale', 'id': 'I05-build', 'status': 'PASS', 'seconds': 1})
        (self.root / 'screenshots/U02-project-structure-0.png').unlink()
        outcome = self.evaluate('all')
        self.assertFalse(outcome['success'])
        self.assertEqual(1, outcome['notRun'])
        self.assertTrue(any('incomplete geometry' in error for error in outcome['infrastructureErrors']))

    def test_native_complete_and_skipped(self):
        directory = self.root / 'native-xml'
        directory.mkdir()
        suite = ET.Element('testsuite')
        for id in report.NATIVE_CASES:
            ET.SubElement(suite, 'testcase', name=id, classname='fixture.GoNativeAuditTest', time='0.1')
        ET.ElementTree(suite).write(directory / 'TEST-fixture.xml')
        self.write('native-runner.json', {'exitCode': 0})
        self.assertTrue(self.evaluate('native')['success'])
        ET.SubElement(suite[0], 'skipped')
        ET.ElementTree(suite).write(directory / 'TEST-fixture.xml')
        result = self.evaluate('native')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['notRun'])

    def test_native_no_results_not_pass(self):
        self.write('native-runner.json', {'exitCode': 0})
        self.assertFalse(self.evaluate('native')['success'])


class LauncherTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)

    def tearDown(self):
        self.temp.cleanup()

    def fake_plugin(self, id, archive, folder='test', extra=None):
        jar = BytesIO()
        with zipfile.ZipFile(jar, 'w') as stream:
            stream.writestr('META-INF/plugin.xml', f'<idea-plugin><id>{id}</id></idea-plugin>')
        with zipfile.ZipFile(archive, 'w') as stream:
            stream.writestr(f'{folder}/lib/test.jar', jar.getvalue())
            if extra:
                stream.writestr(extra, 'bad')

    def test_descriptor_and_archive_validation(self):
        archive = self.root / 'plugin.zip'
        self.fake_plugin(run_ide.PLUGIN, archive)
        target = self.root / 'plugins'
        target.mkdir()
        folder = run_ide.install_plugin(archive, target, run_ide.PLUGIN)
        self.assertTrue((folder / 'lib/test.jar').is_file())
        with self.assertRaises(ValueError):
            run_ide.install_plugin(archive, target, run_ide.PLUGIN)

    def test_zip_traversal_and_wrong_id(self):
        archive = self.root / 'plugin.zip'
        self.fake_plugin(run_ide.PLUGIN, archive, extra='../outside')
        with self.assertRaises(ValueError):
            run_ide.install_plugin(archive, self.root / 'plugins', run_ide.PLUGIN)
        self.assertFalse((self.root / 'outside').exists())
        self.fake_plugin(run_ide.COMPANION, archive)
        with self.assertRaises(ValueError):
            run_ide.install_plugin(archive, self.root / 'plugins', run_ide.PLUGIN)

    def test_launcher_exact_build_and_architecture(self):
        sdk = self.root / 'sdk'
        (sdk / 'bin').mkdir(parents=True)
        (sdk / 'jbr/bin').mkdir(parents=True)
        for p in ('bin/idea.sh', 'bin/idea.vmoptions', 'jbr/bin/java'):
            (sdk / p).touch()
        info = {'productCode': 'IC', 'buildNumber': run_ide.BUILD,
                'launch': [{'os': 'Linux', 'arch': platform.machine(), 'launcherPath': 'bin/idea.sh',
                            'vmOptionsFilePath': 'bin/idea.vmoptions', 'javaExecutablePath': 'jbr/bin/java'}]}
        (sdk / 'product-info.json').write_text(json.dumps(info))
        self.assertEqual(sdk / 'bin/idea.sh', run_ide.select_launcher(sdk)[0])
        info['buildNumber'] = 'wrong'
        (sdk / 'product-info.json').write_text(json.dumps(info))
        with self.assertRaises(ValueError):
            run_ide.select_launcher(sdk)

    def test_fixture_is_fresh_and_has_no_go_dependencies(self):
        project = run_ide.make_fixture(self.root)
        self.assertFalse((project / '.idea').exists())
        self.assertIn('module example.invalid/acceptance', (project / 'go.mod').read_text())
        self.assertNotIn('require', (project / 'go.mod').read_text())
        self.assertTrue((self.root / 'fixture.marker').exists())


if __name__ == '__main__':
    unittest.main()
