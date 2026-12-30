"""Small cross-platform CI driver; no PowerShell/Bash path conversions in Go fixtures."""
import argparse
import json
import os
from pathlib import Path
import platform
import subprocess
import sys


def go_output(*args, executable='go'):
    return subprocess.check_output([executable, *args], text=True, timeout=30,
                                   env={**os.environ, 'GOTOOLCHAIN': 'local'}).strip()


def append_env(file, text):
    with Path(os.environ[file]).open('a', encoding='utf-8', newline='\n') as stream:
        stream.write(text + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('stage', choices=('exact', 'secondary', 'tools', 'desktop', 'run'))
    parser.add_argument('--report', type=Path, default=Path('build/acceptance-report'))
    parser.add_argument('--bundle', type=Path, default=Path('build/native-bundle'))
    args = parser.parse_args()
    args.report.mkdir(parents=True, exist_ok=True)
    if args.stage == 'exact':
        home = Path(go_output('env', 'GOROOT')).resolve(strict=True)
        executable = home / 'bin' / ('go.exe' if os.name == 'nt' else 'go')
        if go_output('env', 'GOVERSION', executable=str(executable)) != 'go1.26.12':
            raise ValueError('Wrong L19-06 SDK')
        append_env('GITHUB_ENV', 'GO_ACCEPTANCE_EXACT_HOME=' + str(home))
    elif args.stage == 'secondary':
        if go_output('env', 'GOVERSION') != 'go1.26.0':
            raise ValueError('Wrong secondary SDK')
        append_env('GITHUB_ENV', 'GO_ACCEPTANCE_SECONDARY_HOME=' + go_output('env', 'GOROOT'))
    elif args.stage == 'tools':
        secondary = Path(os.environ['GO_ACCEPTANCE_SECONDARY_HOME']).resolve(strict=True)
        primary = Path(go_output('env', 'GOROOT')).resolve(strict=True)
        executable = secondary / 'bin' / ('go.exe' if os.name == 'nt' else 'go')
        if (primary == secondary or go_output('env', 'GOVERSION') != 'go1.27.5'
                or go_output('env', 'GOVERSION', executable=str(executable)) != 'go1.26.0'):
            raise ValueError('Expected two distinct installed fixture SDKs')
    else:
        sdk = json.loads((args.report / 'native-sdk.json').read_text(encoding='utf-8'))
        if sdk.get('platform') != platform.system() or sdk.get('arch') != platform.machine():
            raise ValueError('Native SDK proof belongs to another platform')
        if args.stage == 'desktop':
            classes = Path(os.environ['RUNNER_TEMP']) / 'go-acceptance-desktop-classes'
            classes.mkdir()
            subprocess.run(['javac', '--release', '17', '-d', str(classes),
                            'tools/acceptance/bootstrap/GoAcceptanceDesktopChecks.java'], check=True, timeout=60)
            with (args.report / 'desktop-prerequisite.log').open('w', encoding='utf-8') as log:
                subprocess.run([sdk['java'], '-cp', str(classes), 'GoAcceptanceDesktopChecks',
                                str((args.report / 'desktop-prerequisite.png').resolve())],
                               check=True, timeout=60, stdout=log, stderr=subprocess.STDOUT)
        else:
            if not (args.report / 'desktop-prerequisite.png').is_file():
                raise ValueError('Native desktop prerequisite is absent')
            subprocess.run([sys.executable, 'tools/acceptance/run_ide.py', '--native-desktop',
                            '--sdk', sdk['sdk'], '--plugin', 'build/candidate/go-tools.zip',
                            '--companion', str(args.bundle / 'go-acceptance.zip'),
                            '--suite', os.environ['ACCEPTANCE_SUITE'], '--scale', os.environ['ACCEPTANCE_SCALE'],
                            '--theme', os.environ['ACCEPTANCE_THEME'], '--report', str(args.report), '--timeout', '1500',
                            '--agreement-agent', str(args.bundle / 'go-acceptance-agreement.jar'),
                            '--agreement-build', os.environ.get('ACCEPTANCE_AGREEMENT_BUILD', '')], check=True)


if __name__ == '__main__':
    main()
