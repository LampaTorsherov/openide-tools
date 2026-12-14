import json
from pathlib import Path
import platform
import os
import stat
from argparse import Namespace
from unittest.mock import patch, Mock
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
        self.write('runner.json', {'runId': 'fixture-run', 'suite': suite, 'startupSeen': True, 'error': None, 'theme': 'dark', 'scale': '1.0'})
        self.write('started.json', {'runId': 'fixture-run', 'suite': suite, 'phase': 'project-activity'})
        self.write('finished.json', {'runId': 'fixture-run', 'suite': suite, 'failed': []})
        self.write('ide-environment.json', {'runId': 'fixture-run', 'build': run_ide.BUILD, 'themeId': 'fixture-dark',
            'themeRequested': 'dark', 'themeDark': True, 'uiScaleRequested': '1.0', 'actualUiScale': 1.0, 'fixture': 'single-module-then-populated-v1'})
        if suite in ('ui', 'all'):
            (self.root / 'geometry').mkdir(exist_ok=True)
            (self.root / 'screenshots').mkdir(exist_ok=True)
            for id, count in report.MINIMUM_GEOMETRY.items():
                for i in range(count):
                    self.write(f'geometry/{id}-{i}.json', {'fixture': True})
                    (self.root / f'screenshots/{id}-{i}.png').write_bytes(b'test-only')
        (self.root / 'execution-traces').mkdir(exist_ok=True)
        (self.root / 'screenshots').mkdir(exist_ok=True)
        for id, paths in report.REQUIRED_EVIDENCE.items():
            if id in report.expected_cases(suite):
                for path in paths:
                    if path.endswith('navigation.json'):
                        self.write(path, {'runId': 'fixture-run', 'declarationOffset': 10, 'actualOffset': 12})
                    elif path.endswith('fixture.json'):
                        self.write(path, {'runId': 'fixture-run', 'modules': ['example.invalid/acceptance', 'example.invalid/member'], 'registeredSdk': 'fixture', 'vendorTransition': True, 'cancel': True, 'conflict': True, 'addAndRemoveUse': True})
                    else:
                        (self.root / path).write_bytes(b'test-only')
        for id in report.MINIMUM_GEOMETRY:
            if id in report.expected_cases(suite):
                self.write(f'execution-traces/{id}-fixture-reachability.json', {'runId': 'fixture-run', 'targets': 1, 'reached': 1})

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

    def test_complete_records_without_startup_marker_do_not_pass(self):
        self.fill_ide()
        (self.root / 'started.json').unlink()
        self.assertFalse(self.evaluate('integration')['success'])
        self.write('started.json', {'runId': 'stale', 'suite': 'integration', 'phase': 'project-activity'})
        self.assertFalse(self.evaluate('integration')['success'])
        self.write('started.json', {'runId': 'fixture-run', 'suite': 'integration', 'phase': 'project-activity'})
        self.write('runner.json', {'runId': 'fixture-run', 'suite': 'integration', 'startupSeen': False, 'error': None})
        self.assertFalse(self.evaluate('integration')['success'])

    def test_failed_case_and_inconsistent_completion(self):
        self.fill_ide()
        self.write('cases/I05-build.json', {'runId': 'fixture-run', 'id': 'I05-build', 'status': 'FAIL', 'seconds': 1, 'error': '<unsafe>'})
        result = self.evaluate('integration')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['fail'])
        self.assertTrue(result['infrastructureErrors'])
        self.assertIn('&lt;unsafe&gt;', (self.root / 'report.html').read_text())

    def test_completed_failed_case_is_not_an_infrastructure_error(self):
        self.fill_ide()
        failed = 'I09-before-launch'
        self.write(f'cases/{failed}.json', {'runId': 'fixture-run', 'id': failed, 'status': 'FAIL', 'seconds': 1, 'error': 'assertion'})
        self.write('finished.json', {'runId': 'fixture-run', 'suite': 'integration', 'failed': [failed]})
        runner = {'runId': 'fixture-run', 'suite': 'integration', 'startupSeen': True,
                  'error': None, 'scenarioFailures': [failed], 'theme': 'dark', 'scale': '1.0'}
        self.write('runner.json', runner)
        result = self.evaluate('integration')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['fail'])
        self.assertEqual([], result['infrastructureErrors'])
        self.write('runner.json', dict(runner, scenarioFailures=[]))
        self.assertTrue(self.evaluate('integration')['infrastructureErrors'])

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

    def test_new_feature_and_theme_gates(self):
        self.fill_ide('all')
        result = self.evaluate('all')
        self.assertTrue(result['success'])
        self.assertEqual('PASS', result['coverage']['editor-definition-navigation']['status'])
        self.assertEqual('NOT_COVERED', result['coverage']['editor-completion']['status'])
        data = json.loads((self.root / 'ide-environment.json').read_text())
        self.write('ide-environment.json', dict(data, themeDark=False))
        result = self.evaluate('all')
        self.assertFalse(result['success'])
        self.assertEqual('NOT_RUN', result['coverage']['editor-definition-navigation']['status'])
        self.write('ide-environment.json', data)
        (self.root / 'screenshots/U09-new-project-wizard-workspace.png').unlink()
        self.assertFalse(self.evaluate('all')['success'])

    def test_unreachable_control_fails_report(self):
        self.fill_ide('all')
        self.write('execution-traces/U02-project-structure-fixture-reachability.json', {'runId': 'fixture-run', 'targets': 3, 'reached': 2})
        outcome = self.evaluate('all')
        self.assertFalse(outcome['success'])
        self.assertTrue(any('incomplete reachability evidence' in error for error in outcome['infrastructureErrors']))

    def test_wrong_scenario_proof_and_actual_scale_fail(self):
        self.fill_ide('all')
        self.write('execution-traces/I10-editor-navigation-navigation.json', {'runId': 'fixture-run', 'declarationOffset': 10, 'actualOffset': 20})
        data = json.loads((self.root / 'ide-environment.json').read_text())
        self.write('ide-environment.json', dict(data, actualUiScale=1.5))
        outcome = self.evaluate('all')
        self.assertFalse(outcome['success'])
        self.assertTrue(any('invalid scenario evidence' in error for error in outcome['infrastructureErrors']))
        self.assertTrue(any('scale metadata' in error for error in outcome['infrastructureErrors']))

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

    def test_noninteractive_properties_are_isolated(self):
        sdk = self.root / 'sdk'
        sdk.mkdir()
        vendor_vm = sdk / 'vendor.vmoptions'
        vendor_vm.write_text('-Xmx2048m\n-Djb.consents.confirmation.enabled=true\n')
        profile = self.root / 'profile'
        profile.mkdir()
        product = self.root / 'product.zip'
        companion = self.root / 'companion.zip'
        self.fake_plugin(run_ide.PLUGIN, product, folder='product')
        self.fake_plugin(run_ide.COMPANION, companion, folder='companion')
        with patch.object(run_ide, 'select_launcher', return_value=(sdk / 'launcher', vendor_vm, sdk / 'jbr/bin/java')), \
                patch.dict(os.environ, {'DISPLAY': ':99', 'GITHUB_TOKEN': 'not-for-IDE'}):
            _, env, project = run_ide.prepare(profile, sdk, product, companion, 'all', '1.0')
        policy = 'jb.consents.confirmation.enabled=false'
        self.assertIn(policy, (profile / 'idea.properties').read_text())
        self.assertIn('-D' + policy, (profile / 'acceptance.vmoptions').read_text().splitlines())
        self.assertIn('"-D' + policy + '"', env['JAVA_TOOL_OPTIONS'])
        self.assertNotIn('-Djb.consents.confirmation.enabled=true', (profile / 'acceptance.vmoptions').read_text())
        self.assertNotIn('jb.privacy.policy.text=', env['JAVA_TOOL_OPTIONS'])
        self.assertNotIn('jb.privacy.policy.text=', (profile / 'idea.properties').read_text())
        self.assertEqual('-Xmx2048m\n-Djb.consents.confirmation.enabled=true\n', vendor_vm.read_text())
        self.assertEqual(str(profile / 'xdg-runtime'), env['XDG_RUNTIME_DIR'])
        self.assertEqual(str(profile / 'go-env'), env['GOENV'])
        self.assertEqual(0o700, stat.S_IMODE((profile / 'xdg-runtime').stat().st_mode))
        self.assertNotIn('GITHUB_TOKEN', env)
        self.assertNotIn('idea.trust.all.projects', env['JAVA_TOOL_OPTIONS'])
        self.assertEqual(profile / 'project', project)

    def test_agreement_agent_is_explicit_and_build_pinned(self):
        agent = self.root / 'agent with spaces.jar'
        with zipfile.ZipFile(agent, 'w') as stream:
            stream.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\nPremain-Class: GoAcceptanceAgreement\r\n\r\n')
        for approval in ('', run_ide.BUILD):
            env = {'JAVA_TOOL_OPTIONS': '"-Dexisting=1"'}
            run_ide.configure_agreement_agent(env, agent, approval)
            self.assertIn(f'"-javaagent:{agent}"', env['JAVA_TOOL_OPTIONS'])
            self.assertIn(f'"-Dgo.acceptance.agreement.build={approval}"', env['JAVA_TOOL_OPTIONS'])
        with self.assertRaises(ValueError):
            run_ide.configure_agreement_agent({'JAVA_TOOL_OPTIONS': ''}, agent, 'true')
        with zipfile.ZipFile(agent, 'w') as stream:
            stream.writestr('META-INF/MANIFEST.MF', 'Premain-Class: Other\n')
        with self.assertRaises(ValueError):
            run_ide.configure_agreement_agent({'JAVA_TOOL_OPTIONS': ''}, agent, run_ide.BUILD)

    def test_agreement_blocker_is_not_startup_success(self):
        destination = self.root / 'results'
        args = Namespace(report=destination, sdk=self.root, plugin=self.root, companion=self.root,
                         suite='all', scale='1.0', timeout=1500)
        def prepare(root, *unused):
            (root / 'report').mkdir()
            (root / 'report/agreement-blocked.txt').write_text('Explicit authorization required')
            return root / 'launcher', {}, root / 'project'
        process = Mock(pid=1234)
        with patch.dict(os.environ, {'RUNNER_TEMP': str(self.root)}), \
                patch.object(run_ide, 'prepare', side_effect=prepare), \
                patch.object(run_ide.subprocess, 'Popen', return_value=process), \
                patch.object(run_ide, 'failure_evidence') as evidence, \
                patch.object(run_ide, 'terminate_group') as terminate:
            self.assertEqual(1, run_ide.run(args))
        data = json.loads((destination / 'runner.json').read_text())
        self.assertFalse(data['startupSeen'])
        self.assertEqual('Explicit authorization required', data['error'])
        evidence.assert_called_once()
        terminate.assert_called_once_with(process)

    def test_startup_marker_validates_run_and_phase(self):
        (self.root / 'report').mkdir()
        self.assertFalse(run_ide.startup_received(self.root, 'all'))
        marker = self.root / 'report/started.json'
        for data in ({'runId': 'stale', 'suite': 'all', 'phase': 'project-activity'},
                     {'runId': self.root.name, 'suite': 'ui', 'phase': 'project-activity'},
                     {'runId': self.root.name, 'suite': 'all', 'phase': 'wrong'}):
            marker.write_text(json.dumps(data))
            with self.assertRaises(ValueError):
                run_ide.startup_received(self.root, 'all')
        marker.write_text(json.dumps({'runId': self.root.name, 'suite': 'all', 'phase': 'project-activity'}))
        self.assertTrue(run_ide.startup_received(self.root, 'all'))

    def test_startup_timeout_is_distinct_from_suite_timeout(self):
        destination = self.root / 'results'
        args = Namespace(report=destination, sdk=self.root, plugin=self.root, companion=self.root,
                         suite='all', scale='1.0', timeout=1500)
        def prepare(root, *unused):
            (root / 'report').mkdir()
            return root / 'launcher', {}, root / 'project'
        process = Mock(pid=1234)
        with patch.dict(os.environ, {'RUNNER_TEMP': str(self.root)}), \
                patch.object(run_ide, 'prepare', side_effect=prepare), \
                patch.object(run_ide.subprocess, 'Popen', return_value=process), \
                patch.object(run_ide, 'failure_evidence') as evidence, \
                patch.object(run_ide, 'terminate_group') as terminate, \
                patch.object(run_ide.time, 'monotonic', side_effect=[0, 1, 182, 182, 183]):
            self.assertEqual(1, run_ide.run(args))
        data = json.loads((destination / 'runner.json').read_text())
        self.assertFalse(data['startupSeen'])
        self.assertIn('IDE startup timeout', data['error'])
        self.assertLess(data['seconds'], args.timeout)
        evidence.assert_called_once()
        terminate.assert_called_once_with(process)

    def test_runner_reports_completed_scenario_failure_separately(self):
        destination = self.root / 'results'
        args = Namespace(report=destination, sdk=self.root, plugin=self.root, companion=self.root,
                         suite='integration', scale='1.0', timeout=1500)
        def prepare(root, *unused):
            (root / 'report').mkdir()
            (root / 'report/started.json').write_text(json.dumps({'runId': root.name, 'suite': args.suite, 'phase': 'project-activity'}))
            (root / 'report/finished.json').write_text(json.dumps({'runId': root.name, 'suite': args.suite, 'failed': ['I09-before-launch']}))
            return root / 'launcher', {}, root / 'project'
        process = Mock(pid=1234)
        with patch.dict(os.environ, {'RUNNER_TEMP': str(self.root)}), \
                patch.object(run_ide, 'prepare', side_effect=prepare), \
                patch.object(run_ide.subprocess, 'Popen', return_value=process), \
                patch.object(run_ide, 'failure_evidence') as evidence, \
                patch.object(run_ide, 'terminate_group') as terminate:
            self.assertEqual(1, run_ide.run(args))
        data = json.loads((destination / 'runner.json').read_text())
        self.assertTrue(data['startupSeen'])
        self.assertIsNone(data['error'])
        self.assertEqual(['I09-before-launch'], data['scenarioFailures'])
        evidence.assert_called_once()
        terminate.assert_called_once_with(process)

    def test_fixture_is_fresh_and_has_no_go_dependencies(self):
        project = run_ide.make_fixture(self.root)
        self.assertFalse((project / '.idea').exists())
        self.assertIn('module example.invalid/acceptance', (project / 'go.mod').read_text())
        self.assertNotIn('require', (project / 'go.mod').read_text())
        self.assertTrue((self.root / 'fixture.marker').exists())


if __name__ == '__main__':
    unittest.main()
