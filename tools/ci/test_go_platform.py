"""Go Tools release checks with local fixtures and no IDE or Java process."""
import argparse
import contextlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

from check_go_platform import PLUGIN_IDS, inspect, run


PLUGIN = ET.fromstring("""
<idea-plugin>
  <version>0.2.0-dev.63</version>
  <idea-version since-build="263.7307.200.5" until-build="263.*"/>
  <depends>com.intellij.modules.coverage</depends>
  <depends>com.intellij.platform.testRunner</depends>
  <depends optional="true">org.jetbrains.plugins.textmate</depends>
  <depends optional="true">com.intellij.java</depends>
</idea-plugin>
""")


def info(code='IC', name='IntelliJ IDEA', build='263.8311.190'):
    return dict(productCode=code, name=name, buildNumber=build, modules=['com.intellij.modules.coverage'],
                bundledPlugins=['com.intellij.platform.testRunner', 'org.jetbrains.plugins.textmate'])


class GoPlatformTest(unittest.TestCase):
    def test_idea_requires_coverage_even_when_java_is_optional(self):
        idea = info()
        self.assertEqual(inspect('idea', idea, PLUGIN)['errors'], [])
        idea['modules'].clear()
        result = inspect('idea', idea, PLUGIN)
        self.assertEqual(result['errors'], ['Missing com.intellij.modules.coverage'])
        self.assertEqual(result['optionalAbsent'], ['com.intellij.java'])

    def test_textmate_is_needed_for_go_sources(self):
        idea = info()
        idea['bundledPlugins'].remove('org.jetbrains.plugins.textmate')
        self.assertIn('Missing org.jetbrains.plugins.textmate', inspect('idea', idea, PLUGIN)['errors'])

    def test_build_boundaries(self):
        for build in ['252.9000', '263.7307.200', '263.7307.200.4', '264.1']:
            self.assertTrue(inspect('idea', info(build=build), PLUGIN)['errors'])
        self.assertFalse(inspect('idea', info(build='263.7307.200.5'), PLUGIN)['errors'])
        with self.assertRaises(ValueError):
            inspect('idea', info(build='263.7307.SNAPSHOT'), PLUGIN)

    def test_product_code_alone_is_insufficient(self):
        for role, product in [('idea', info('IC', 'OpenIDE', '263.7307.200.5')),
                              ('openide', info('IC', 'OpenIDE', '263.8311.190')),
                              ('idea', info('IU', 'IntelliJ IDEA')), ('openide', info(build='263.7307.200.5'))]:
            with self.assertRaises(ValueError):
                inspect(role, product, PLUGIN)

    @patch('check_go_platform.check_archive', return_value=PLUGIN)
    @patch('check_go_platform.subprocess.run')
    def test_matrix_requires_fresh_positive_verdict_for_every_target(self, execute, _archive):
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            root = Path(folder)
            args = argparse.Namespace(plugin=root / 'go.zip', verifier=root / 'pv.jar')
            args.plugin.write_bytes(b'candidate')
            args.verifier.write_bytes(b'verifier')
            products = dict(openide=info('IC', 'OpenIDE', '263.7307.200.5'),
                            idea=info())
            for role, product in products.items():
                home = root / role
                setattr(args, role, home)
                (home / 'modules').mkdir(parents=True)
                (home / 'modules/module-descriptors.jar').touch()
                (home / 'product-info.json').write_text(json.dumps(product))
                (home / 'build.txt').write_text(product['productCode'] + '-' + product['buildNumber'])

            def simulate(command, **_kwargs):
                self.assertIn('-offline', command)
                self.assertIn(str(args.plugin.resolve()), command)
                reports = Path(command[-1])
                target = (root / reports.name / 'build.txt').read_text()
                path = reports / target / 'plugins' / PLUGIN_IDS['go'] / PLUGIN.findtext('version')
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
