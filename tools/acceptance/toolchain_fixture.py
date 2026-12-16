#!/usr/bin/env python3
"""Provision the actual Go-managed, checksum-verified toolchain cache in CI.

This is fixture acquisition, not a product feature. The second verification
uses GOPROXY=off and the same checksum verifier with a loopback-only fallback.
An absent/offline-invalid fixture is a setup failure, not a simulated cache hit.
"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

VERSION = 'go1.27.5'
OFFLINE_SUMDB = 'sum.golang.org http://127.0.0.1:1'


def environment(root, online):
    # Only the Go fixture's path and OS runtime environment, no CI credentials.
    env = {k: os.environ[k] for k in ('PATH', 'SystemRoot', 'WINDIR', 'ComSpec', 'PATHEXT', 'SystemDrive') if k in os.environ}
    env.update(GOENV='off', GOWORK='off', GOTOOLCHAIN=VERSION, GOFLAGS='', GOPATH=str(root / 'gopath'),
               GOMODCACHE=str(root / 'gopath/pkg/mod'), GOCACHE=str(root / 'build-cache'),
               GOPROXY='https://proxy.golang.org' if online else 'off',
               GOSUMDB='sum.golang.org' if online else OFFLINE_SUMDB,
               GOPRIVATE='', GONOPROXY='none', GONOSUMDB='', GOINSECURE='')
    return env


def verify(root, launcher, online=False):
    # No project go.mod/go.sum or PATH-based versioned wrapper is involved.
    with tempfile.TemporaryDirectory(prefix='go-toolchain-preflight-') as cwd:
        command = [str(launcher), 'env', '-json', 'GOROOT', 'GOVERSION']
        import json
        result = subprocess.run(command, cwd=cwd, env=environment(root, online), check=True,
                                capture_output=True, text=True, timeout=360 if online else 30)
        observed = json.loads(result.stdout)
    home = Path(observed['GOROOT']).resolve(strict=True)
    cache = (root / 'gopath/pkg/mod').resolve(strict=True)
    if (observed['GOVERSION'] != VERSION or not home.is_relative_to(cache / 'golang.org')
            or not home.name.startswith('toolchain@v0.0.1-' + VERSION + '.')
            or (home / 'VERSION').read_text(encoding='utf-8').splitlines()[0] != VERSION):
        raise ValueError('Go did not select the actual downloaded module-cache toolchain')
    return home


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', required=True, type=Path)
    parser.add_argument('--secondary-home', required=True, type=Path)
    parser.add_argument('--offline-only', action='store_true')
    args = parser.parse_args()
    root = args.root.resolve()
    root.mkdir(parents=True, exist_ok=True)
    launcher = (args.secondary_home / 'bin' / ('go.exe' if os.name == 'nt' else 'go')).resolve(strict=True)
    if shutil.which(VERSION, path=os.environ.get('PATH', '')) is not None:
        raise ValueError('Versioned Go alias shadows the module-cache fixture')
    try:
        home = verify(root, launcher)
    except (OSError, ValueError, subprocess.SubprocessError):
        if args.offline_only:
            raise
        verify(root, launcher, online=True)
        home = verify(root, launcher)
    print(f'Actual cached {VERSION}: {home}; checksum verification succeeded with offline proxy and loopback-only checksum endpoint')


if __name__ == '__main__':
    main()
