"""Go Tools release checks with local fixtures and no IDE or Java process."""
import argparse
import contextlib
import io
import json
from pathlib import Path
import tempfile
import unittest
import zipfile
from unittest.mock import patch
from go_contract import REQUIRED, candidate_version
from test_build import plugin

from check_go_platform import PLUGIN_IDS, inspect, run


def info(code='IC', name='IntelliJ IDEA', build='263.8311.190'):
    return dict(productCode=code, name=name, buildNumber=build,
                modules=['com.intellij.modules.coverage', 'com.intellij.modules.xdebugger',
                         'com.intellij.modules.platform', 'com.intellij.modules.lsp'],
                bundledPlugins=['com.intellij.platform.testRunner', 'org.jetbrains.plugins.textmate',
                                'com.intellij.java', 'com.intellij.problemsView'])


class GoPlatformTest(unittest.TestCase):
    def test_missing_mandatory_dependency_blocks_loading(self):
        for key in ('modules', 'bundledPlugins'):
            for name in info()[key]:
                if name not in REQUIRED:
                    continue
                idea = info()
                idea[key].remove(name)
                result = inspect('idea', idea)
                self.assertEqual(result['loadPrerequisites'], 'FAIL')
                self.assertEqual(result['errors'], ['Missing ' + name])

    def test_conditional_features_and_disabled_problems_view(self):
        for plugin_id, feature in [('org.jetbrains.plugins.textmate', 'textMate'), ('com.intellij.java', 'wizardJava'),
                                   ('com.intellij.problemsView', None)]:
            idea = info()
            idea['bundledPlugins'].remove(plugin_id)
            result = inspect('idea', idea)
            self.assertEqual(result['loadPrerequisites'], 'PASS')
            self.assertEqual(result['optionalAbsent'], [plugin_id])
            self.assertEqual(result['runtime'], 'NOT_RUN')
            if feature:
                self.assertFalse(result['featurePrerequisites'][feature])
                self.assertIn(plugin_id, result['errors'][0])
            else:
                self.assertEqual(result['errors'], [])


    def test_build_boundaries(self):
        for build in ['252.9000', '263.7307.200', '263.7307.200.4', '264.1']:
            self.assertTrue(inspect('idea', info(build=build))['errors'])
        self.assertFalse(inspect('idea', info(build='263.7307.200.5'))['errors'])
        with self.assertRaises(ValueError):
            inspect('idea', info(build='263.7307.SNAPSHOT'))

    def test_product_code_alone_is_insufficient(self):
        for role, product in [('idea', info('IC', 'OpenIDE', '263.7307.200.5')),
                              ('openide', info('IC', 'OpenIDE', '263.8311.190')),
                              ('idea', info('IU', 'IntelliJ IDEA')), ('openide', info(build='263.7307.200.5'))]:
            with self.assertRaises(ValueError):
                inspect(role, product)

    @patch('check_go_platform.subprocess.run')
    def test_matrix_requires_fresh_positive_verdict_for_every_target(self, execute):
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            root = Path(folder)
            args = argparse.Namespace(plugin=root / 'go.zip', verifier=root / 'pv.jar')
            args.plugin.write_bytes(plugin())
            args.verifier.write_bytes(b'verifier')
            products = dict(openide=info('IC', 'OpenIDE', '263.7307.200.5'),
                            idea=info())
            for role, product in products.items():
                home = root / role
                setattr(args, role, home)
                (home / 'modules').mkdir(parents=True)
                with zipfile.ZipFile(home / 'modules/module-descriptors.jar', 'w') as jar:
                    jar.writestr('module.xml', '<module/>')
                (home / 'product-info.json').write_text(json.dumps(product))
                (home / 'build.txt').write_text(product['productCode'] + '-' + product['buildNumber'])

            def simulate(command, **_kwargs):
                self.assertIn('-offline', command)
                self.assertIn(str(args.plugin.resolve()), command)
                reports = Path(command[-1])
                target = (root / reports.name / 'build.txt').read_text()
                path = reports / target / 'plugins' / PLUGIN_IDS['go'] / candidate_version()
                path.mkdir(parents=True)
                if reports.name != 'idea' or result:
                    (path / 'verification-verdict.txt').write_text(
                        result if reports.name == 'idea' else 'Compatible. 1 usage of internal API')

            execute.side_effect = simulate
            for index, result in enumerate(['Compatible', 'Incompatible', 'Compatible with problems', '']):
                args.reports = root / str(index)
                self.assertEqual(run(args), index == 0)
                summary = json.loads((args.reports / 'summary.json').read_text())
                self.assertEqual(set(summary['targets']), {'openide', 'idea'})
                self.assertEqual(summary['staticPassed'], index == 0)
                with self.assertRaises(FileExistsError):
                    run(args)
            (args.idea / 'modules/module-descriptors.jar').unlink()
            args.reports = root / 'stripped'
            result = 'Compatible'
            self.assertFalse(run(args))
            self.assertIn('Incomplete Verifier input', (args.reports / 'summary.json').read_text())
