"""Offline cache contract for the pinned gopls fixture."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from install_gopls import GO_VERSION, MODULE, VERSION, install


class GoplsCacheTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.report = self.root / 'report'
        self.path_file = self.root / 'path'
        self.exe = self.root / 'go-acceptance-bin' / ('gopls.exe' if os.name == 'nt' else 'gopls')
        self.env = patch.dict(os.environ, {'RUNNER_TEMP': str(self.root), 'GITHUB_PATH': str(self.path_file)})
        self.env.start(); self.addCleanup(self.env.stop)
        self.go_version = GO_VERSION
        self.install_bytes = b'valid'
        self.installs = 0
        self.output = patch('install_gopls.subprocess.check_output', side_effect=self.check_output)
        self.output.start(); self.addCleanup(self.output.stop)
        self.run = patch('install_gopls.subprocess.run', side_effect=self.run_install)
        self.run.start(); self.addCleanup(self.run.stop)

    def check_output(self, args, **kwargs):
        if args == ['go', 'env', 'GOVERSION']:
            return self.go_version
        if args == ['go', 'version']:
            return 'go version ' + self.go_version
        if args[:3] == ['go', 'version', '-m']:
            if self.exe.read_bytes() != b'valid':
                raise subprocess.CalledProcessError(1, args)
            return f'{self.exe}: {GO_VERSION}\n\tpath\t{MODULE}\n\tmod\t{MODULE}\t{VERSION}\th1:example\n'
        self.assertEqual(args, [str(self.exe), 'version'])
        return MODULE + ' ' + VERSION

    def run_install(self, args, **kwargs):
        self.assertEqual(args, ['go', 'install', MODULE + '@' + VERSION])
        self.assertEqual(kwargs['env']['GOTOOLCHAIN'], 'local')
        self.assertEqual(kwargs['env']['GOBIN'], str(self.exe.parent))
        self.installs += 1
        self.exe.write_bytes(self.install_bytes)

    def test_cold_then_warm(self):
        install(self.report)
        install(self.report)
        self.assertEqual(self.installs, 1)
        self.assertIn('cache hit', (self.report / 'gopls-install.log').read_text())
        self.assertIn(VERSION, (self.report / 'gopls-version.txt').read_text())
        self.assertIn(str(self.exe.parent), self.path_file.read_text())

    def test_invalid_cached_binary_is_rebuilt(self):
        self.exe.parent.mkdir()
        self.exe.write_bytes(b'corrupt')
        install(self.report)
        self.assertEqual(self.installs, 1)
        self.assertEqual(self.exe.read_bytes(), b'valid')

    def test_wrong_go_version_is_rejected(self):
        self.go_version = 'go1.26.0'
        with self.assertRaises(ValueError):
            install(self.report)
        self.assertEqual(self.installs, 0)
        self.assertFalse(self.path_file.exists())

    def test_unverified_install_is_never_exported(self):
        self.install_bytes = b'wrong'
        with self.assertRaises(ValueError):
            install(self.report)
        self.assertFalse(self.path_file.exists())
