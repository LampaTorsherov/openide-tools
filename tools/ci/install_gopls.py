"""Install or reuse the pinned CI-only gopls executable; never used by the plugin."""
import argparse
import os
from pathlib import Path
import subprocess

GO_VERSION = 'go1.27.5'
MODULE = 'golang.org/x/tools/gopls'
VERSION = 'v0.25.0'


def install(report):
    env = {**os.environ, 'GOTOOLCHAIN': 'local'}
    bin_dir = Path(env['RUNNER_TEMP']) / 'go-acceptance-bin'
    bin_dir.mkdir(parents=True, exist_ok=True)
    exe = bin_dir / ('gopls.exe' if os.name == 'nt' else 'gopls')
    env['GOBIN'] = str(bin_dir)
    def go(*args):
        return subprocess.check_output(['go', *map(str, args)], text=True, env=env, timeout=30).strip()
    if go('env', 'GOVERSION') != GO_VERSION:
        raise ValueError('Wrong Go SDK for gopls fixture')

    def matches():
        if not exe.is_file():
            return False
        try:
            lines = go('version', '-m', exe).splitlines()
        except (OSError, subprocess.SubprocessError):
            return False
        return bool(lines and lines[0].endswith(': ' + GO_VERSION)
                    and any(line.split() == ['path', MODULE] for line in lines[1:])
                    and any(line.split()[:3] == ['mod', MODULE, VERSION] for line in lines[1:]))

    report.mkdir(parents=True, exist_ok=True)
    with (report / 'gopls-install.log').open('w', encoding='utf-8') as log:
        if matches():
            print('gopls fixture cache hit', file=log, flush=True)
        else:
            exe.unlink(missing_ok=True)
            print('gopls fixture cache miss or invalid; installing', file=log, flush=True)
            subprocess.run(['go', 'install', MODULE + '@' + VERSION], env=env,
                           timeout=420, check=True, stdout=log, stderr=subprocess.STDOUT)
        if not matches():
            raise ValueError('Incorrect gopls executable build metadata')
    (report / 'go-version.txt').write_text(go('version') + '\n', encoding='utf-8')
    (report / 'gopls-version.txt').write_text(subprocess.check_output([str(exe), 'version'], text=True, timeout=30), encoding='utf-8')
    with Path(env['GITHUB_PATH']).open('a', encoding='utf-8', newline='\n') as stream:
        stream.write(str(bin_dir) + '\n')
    print((report / 'gopls-install.log').read_text(encoding='utf-8'), end='')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--report', type=Path, default=Path('build/acceptance-report'))
    install(parser.parse_args().report)
