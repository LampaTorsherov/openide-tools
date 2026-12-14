"""Offline contract for the Linux CI desktop package bootstrap."""
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tempfile
import unittest


@unittest.skipUnless(platform.system() == 'Linux' and shutil.which('bash'), 'Linux APT fixture only')
class DesktopPackageTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.sources = self.root / 'ubuntu.sources'
        self.sources.write_text('Types: deb\nURIs: https://archive.ubuntu.com/ubuntu\nSuites: resolute\nComponents: main universe\nSigned-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg\n')
        self.log = self.root / 'calls.jsonl'
        sudo = self.root / 'sudo'
        sudo.write_text('''#!/usr/bin/env python3
import json, os, sys
with open(os.environ['APT_CALL_LOG'], 'a') as log:
    log.write(json.dumps(sys.argv[1:]) + '\\n')
if os.environ.get('APT_FAIL_UPDATE') == '1' and 'update' in sys.argv:
    sys.exit(100)
''')
        sudo.chmod(0o755)
        self.env = dict(os.environ, PATH=f'{self.root}{os.pathsep}{os.environ["PATH"]}', APT_CALL_LOG=str(self.log), APT_FAIL_UPDATE='0')
        self.script = Path(__file__).with_name('install_linux_desktop.sh')

    def run_bootstrap(self, *args):
        return subprocess.run(['bash', str(self.script), *args, str(self.sources)], env=self.env,
                              capture_output=True, text=True, timeout=10)

    def calls(self):
        return [json.loads(line) for line in self.log.read_text().splitlines()] if self.log.exists() else []

    def test_only_ubuntu_sources_for_both_operations(self):
        result = self.run_bootstrap()
        self.assertEqual(result.returncode, 0, result.stderr)
        prefix = ['apt-get', '-o', 'Acquire::Retries=3', '-o', f'Dir::Etc::sourcelist={self.sources}', '-o', 'Dir::Etc::sourceparts=-']
        self.assertEqual(self.calls(), [prefix + ['-o', 'APT::Update::Error-Mode=any', 'update', '-qq'],
                                        prefix + ['install', '-y', '--no-install-recommends', 'xvfb', 'xauth', 'openbox', 'imagemagick', 'fonts-dejavu-core']])

    def test_failed_index_update_stops_before_install(self):
        self.env['APT_FAIL_UPDATE'] = '1'
        self.assertEqual(self.run_bootstrap().returncode, 100)
        self.assertEqual(len(self.calls()), 1)
        self.assertIn('update', self.calls()[0])

    def test_missing_or_empty_source_fails_closed(self):
        for missing in (False, True):
            with self.subTest(missing=missing):
                if missing:
                    self.sources.unlink()
                else:
                    self.sources.write_text('')
                result = self.run_bootstrap()
                self.assertNotEqual(result.returncode, 0)
                self.assertIn('missing or empty', result.stderr)
                self.assertEqual(self.calls(), [])

    def test_cache_only_changes_archive_directory_not_source_validation(self):
        cache = self.root / 'cached debs'
        self.env['APT_ARCHIVE_CACHE'] = str(cache)
        result = self.run_bootstrap()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(cache.is_dir())
        for call in self.calls():
            self.assertIn(f'Dir::Cache::archives={cache}', call)
            self.assertIn('APT::Keep-Downloaded-Packages=true', call)
            self.assertIn(f'Dir::Etc::sourcelist={self.sources}', call)
        self.assertIn('update', self.calls()[0])
        self.assertIn('install', self.calls()[1])

    def test_download_phase_refreshes_metadata_and_does_not_install(self):
        result = self.run_bootstrap('--download-only')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(len(self.calls()), 2)
        self.assertIn('update', self.calls()[0])
        self.assertIn('--download-only', self.calls()[1])
        self.assertNotIn('--no-download', self.calls()[1])

    def test_install_phase_uses_prepared_archives_without_network(self):
        result = self.run_bootstrap('--install-only')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(len(self.calls()), 1)
        self.assertIn('install', self.calls()[0])
        self.assertIn('--no-download', self.calls()[0])
