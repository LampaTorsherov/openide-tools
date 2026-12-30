import hashlib
import io
import tarfile
import unittest
import zipfile

import install_lint as lint


class LintAcquisition(unittest.TestCase):
    def fixture(self, system):
        stem = 'golangci-lint-12.3.4-' + system.lower() + '-amd64'
        out = io.BytesIO()
        payload = b'fixture only'
        if system == 'Windows':
            name = stem + '.zip'
            with zipfile.ZipFile(out, 'w') as archive:
                archive.writestr(stem + '/golangci-lint.exe', payload)
                archive.writestr('../ignored', b'unused')
        else:
            name = stem + '.tar.gz'
            with tarfile.open(fileobj=out, mode='w:gz') as archive:
                info = tarfile.TarInfo(stem + '/golangci-lint')
                info.size = len(payload)
                archive.addfile(info, io.BytesIO(payload))
        data = out.getvalue()
        asset = dict(name=name, size=len(data), digest='sha256:' + hashlib.sha256(data).hexdigest(), state='uploaded')
        release = dict(tag_name='v12.3.4', draft=False, prerelease=False, assets=[asset])
        return release, data

    def test_exact_member_and_archive_integrity(self):
        for system in ('Linux', 'Windows'):
            release, data = self.fixture(system)
            version, url, asset, member = lint.select(release, system, 'X64')
            self.assertEqual('12.3.4', version)
            self.assertTrue(url.endswith('/v12.3.4/' + asset['name']))
            self.assertEqual(b'fixture only', lint.executable(data, asset, member))
            for modified in (data[:-1], bytes([data[0] ^ 1]) + data[1:]):
                with self.assertRaises(ValueError):
                    lint.executable(modified, asset, member)
            with self.assertRaises(ValueError):
                lint.executable(data, asset, 'other/' + member)

    def test_invalid_or_ambiguous_release(self):
        release, _ = self.fixture('Linux')
        asset, = release['assets']
        for bad in (dict(prerelease=True), dict(draft=True), dict(tag_name='latest'),
                    dict(assets=[asset, asset]), dict(assets=[dict(asset, digest=None)]),
                    dict(assets=[dict(asset, size=lint.LIMIT + 1)])):
            with self.assertRaises(ValueError):
                lint.select({**release, **bad}, 'Linux', 'X64')
        with self.assertRaises(ValueError):
            lint.select(release, 'Linux', 'ARM64')
