"""Acquire the current upstream release for disposable GitHub runners only."""
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import tarfile
import tempfile
import urllib.request
import zipfile

REPO = 'golangci/golangci-lint'
LIMIT = 256 * 1024 * 1024


def select(release, system, arch):
    tag = release['tag_name']
    if (not re.fullmatch(r'v\d+\.\d+\.\d+', tag) or release['draft'] or release['prerelease']
            or system not in ('Linux', 'Windows') or arch != 'X64'):
        raise ValueError('Expected a stable release for a supported runner')
    stem = f'golangci-lint-{tag[1:]}-{system.lower()}-amd64'
    archive = stem + ('.zip' if system == 'Windows' else '.tar.gz')
    binary = 'golangci-lint' + ('.exe' if system == 'Windows' else '')
    asset, = [x for x in release['assets'] if x['name'] == archive]
    if (asset['state'] != 'uploaded' or not 0 < asset['size'] <= LIMIT
            or not re.fullmatch(r'sha256:[0-9a-f]{64}', asset.get('digest') or '')):
        raise ValueError('Missing or invalid release asset metadata')
    return tag[1:], f'https://github.com/{REPO}/releases/download/{tag}/{archive}', asset, f'{stem}/{binary}'


def executable(data, asset, member):
    if len(data) != asset['size'] or 'sha256:' + hashlib.sha256(data).hexdigest() != asset['digest']:
        raise ValueError('golangci-lint archive digest or size mismatch')
    if member.endswith('.exe'):
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            info, = [i for i in archive.infolist() if i.filename == member]
            if not 0 < info.file_size <= LIMIT:
                raise ValueError('Unexpected executable size')
            return archive.read(info)
    with tarfile.open(fileobj=io.BytesIO(data), mode='r:gz') as archive:
        info, = [i for i in archive if i.name == member]
        if not info.isfile() or not 0 < info.size <= LIMIT:
            raise ValueError('Expected one regular executable')
        return archive.extractfile(info).read()


def main():
    release = json.loads(subprocess.check_output(
        ['gh', 'api', f'repos/{REPO}/releases/latest'], timeout=45))
    version, url, asset, member = select(release, os.environ['RUNNER_OS'], os.environ['RUNNER_ARCH'])
    with urllib.request.urlopen(url, timeout=90) as response:
        data = response.read(asset['size'] + 1)
    binary = executable(data, asset, member)
    directory = Path(tempfile.mkdtemp(dir=os.environ['RUNNER_TEMP'], prefix='lint-cli-'))
    path = directory / Path(member).name
    path.write_bytes(binary)
    path.chmod(0o755)
    with open(os.environ['GITHUB_PATH'], 'a', encoding='utf-8') as stream:
        print(directory, file=stream)
    with open(os.environ['GITHUB_ENV'], 'a', encoding='utf-8') as stream:
        print(f'GO_CHECK_GOLANGCI_LINT={path}', file=stream)
        print(f'GO_LINT_RELEASE={version}', file=stream)
    print(f"golangci-lint {version} {asset['name']} {asset['digest']}")


if __name__ == '__main__':
    main()
