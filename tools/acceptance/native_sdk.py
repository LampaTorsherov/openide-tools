"""Acquire an explicitly supplied exact native OpenIDE archive in CI.

No guessed download names and no unverified fallback to a different IDE build.
The URL and SHA-256 are selected at workflow dispatch, not at product runtime.
"""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import platform
import plistlib
import re
import shutil
import stat
import subprocess
import urllib.parse
import urllib.request
import zipfile

from run_ide import select_launcher


class HttpsRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if urllib.parse.urlsplit(newurl).scheme != 'https':
            raise ValueError('Non-HTTPS SDK redirect')
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def validate_source(url, sha256):
    if urllib.parse.urlsplit(url).scheme != 'https' or not re.fullmatch(r'[0-9a-fA-F]{64}', sha256):
        raise ValueError('Require HTTPS and an explicit vendor SHA-256')


def matches_digest(archive, sha256):
    if not archive.is_file():
        return False
    with archive.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest() == sha256.lower()


def download(url, sha256, target):
    validate_source(url, sha256)
    digest = hashlib.sha256()
    with urllib.request.build_opener(HttpsRedirect()).open(url, timeout=60) as response, target.open('xb') as stream:
        if urllib.parse.urlsplit(response.geturl()).scheme != 'https':
            raise ValueError('Non-HTTPS SDK redirect')
        size = 0
        while block := response.read(1024 * 1024):
            size += len(block)
            if size > 4 * 1024**3:
                raise ValueError('SDK download exceeded size budget')
            digest.update(block); stream.write(block)
    if digest.hexdigest() != sha256.lower():
        raise ValueError('Native SDK archive SHA-256 mismatch')


def extract_windows(archive, dest):
    with zipfile.ZipFile(archive) as source:
        entries = source.infolist()
        for entry in entries:
            path = PurePosixPath(entry.filename)
            if (not path.parts or path.is_absolute() or '..' in path.parts or ':' in entry.filename or '\\' in entry.filename
                    or stat.S_ISLNK(entry.external_attr >> 16)):
                raise ValueError(f'Unsafe SDK ZIP entry: {entry.filename}')
        if sum(item.file_size for item in entries) > 10 * 1024**3:
            raise ValueError('SDK extracted size exceeds budget')
        source.extractall(dest)
    candidates = [p.parent for p in (dest / 'product-info.json', *dest.glob('*/product-info.json')) if p.is_file()]
    if len(candidates) != 1:
        raise ValueError('Expected exactly one native Windows SDK root')
    return candidates[0]


def extract_mac(archive, dest):
    mount = dest / 'mount'; mount.mkdir()
    # Mount read-only without executing any contents or installing a system app.
    mounted = subprocess.run(['hdiutil', 'attach', '-readonly', '-nobrowse', '-mountpoint', str(mount), '-plist', str(archive)],
                             check=True, capture_output=True, timeout=120)
    devices = [item['dev-entry'] for item in plistlib.loads(mounted.stdout)['system-entities'] if item.get('mount-point') == str(mount)]
    try:
        apps = [p for p in mount.glob('*.app') if (p / 'Contents/Resources/product-info.json').is_file()]
        if len(apps) != 1:
            raise ValueError('Expected one native macOS OpenIDE application in DMG')
        app = dest / apps[0].name
        subprocess.run(['ditto', str(apps[0]), str(app)], check=True, timeout=180)
        return app
    finally:
        subprocess.run(['hdiutil', 'detach', devices[0] if len(devices) == 1 else str(mount)], check=True, timeout=60)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--url', required=True)
    parser.add_argument('--sha256', required=True)
    parser.add_argument('--work', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--archive-cache', type=Path)
    args = parser.parse_args()
    args.work = args.work.resolve()
    args.work.mkdir(parents=True, exist_ok=False)
    system = platform.system()
    if system not in ('Windows', 'Darwin'):
        parser.error('Native SDK preparation is only for the Windows/macOS lane')
    archive = args.work / ('openide.zip' if system == 'Windows' else 'openide.dmg')
    validate_source(args.url, args.sha256)
    cached = (args.archive_cache / archive.name) if args.archive_cache else None
    if cached is not None and matches_digest(cached, args.sha256):
        print('Native SDK archive cache hit (SHA-256 verified)')
        archive = cached
    else:
        print('Native SDK archive cache miss or invalid; downloading from vendor')
        download(args.url, args.sha256, archive)
    dest = args.work / 'sdk'; dest.mkdir()
    sdk = extract_windows(archive, dest) if system == 'Windows' else extract_mac(archive, dest)
    launcher, vm, java = select_launcher(sdk)
    args.output.write_text(json.dumps({'sdk': str(sdk), 'launcher': str(launcher), 'java': str(java),
                                       'vmOptions': str(vm), 'platform': system, 'arch': platform.machine(),
                                       'archiveSha256': args.sha256.lower()}, indent=2), encoding='utf-8')
    if archive != cached:
        if cached is not None:
            cached.parent.mkdir(parents=True, exist_ok=True)
            shutil.move(str(archive), str(cached))
        else:
            archive.unlink()
    print('Exact native SDK validated:', sdk)


if __name__ == '__main__':
    main()
