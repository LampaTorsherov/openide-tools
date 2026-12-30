"""Offline pre-release check of one Go Tools ZIP on OpenIDE and IntelliJ IDEA OSS."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile

import go_contract as contract
from check_build import PLUGIN_IDS, check_archive


TARGETS = {
    'openide': ('IC', 'OpenIDE', contract.SINCE),
    'idea': ('IC', 'IntelliJ IDEA', None),
}


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def number(build):
    # This release lane targets numbered builds, not EAP/SNAPSHOT placeholders.
    if not re.fullmatch(r'[0-9]+(?:\.[0-9]+)+', build):
        raise ValueError(f'Expected a numbered build, got {build!r}')
    return tuple(map(int, build.split('.')))


def identity(role, info):
    code, name, pin = TARGETS[role]
    build = info['buildNumber']
    target = f"{info['productCode']}-{build}"
    if (info['productCode'], info['name']) != (code, name) or (pin and build != pin):
        raise ValueError(f"Wrong product for {role}: {info['name']} {target}")
    return target


def check_home(role, home, info):
    target = identity(role, info)
    if number(info['buildNumber'])[0] != 263:
        raise ValueError(f'Wrong platform branch for {role}: {target}')
    for name in ('product-info.json', 'build.txt', 'modules/module-descriptors.jar'):
        path = home / name
        if not path.is_file() or path.resolve() != path:
            raise ValueError(f'Incomplete Verifier input: {name}')
    if (home / 'build.txt').read_text(encoding='utf-8').strip() != target:
        raise ValueError('build.txt differs from product-info.json')
    with zipfile.ZipFile(home / 'modules/module-descriptors.jar') as jar:
        if not any(not item.is_dir() and item.file_size for item in jar.infolist()) or jar.testzip():
            raise ValueError('Incomplete Verifier input: invalid modules/module-descriptors.jar')
    return target


def inspect(role, info):
    # Read requirements from the release contract, never from the ZIP under test.
    target = identity(role, info)
    build = number(info['buildNumber'])
    for key in ('modules', 'bundledPlugins'):
        if not isinstance(info[key], list) or not all(isinstance(v, str) and v for v in info[key]):
            raise ValueError('Invalid product inventory: ' + key)
    bundled = set(info['bundledPlugins'])
    provided = set(info['modules']) | bundled
    errors = []
    if build[0] != 263 or build < number(contract.SINCE):
        errors.append(f'Outside {contract.SINCE} through {contract.UNTIL}')
    for missing in sorted(contract.REQUIRED - provided):
        errors.append('Missing ' + missing)
    load = 'FAIL' if errors else 'PASS'
    # These conditional integrations are needed for the supported feature set.
    # An absent Problems View does not prevent loading or the separate lint UI.
    features = dict(textMate=contract.TEXTMATE in bundled, wizardJava=contract.JAVA in bundled)
    if not features['textMate']:
        errors.append('Missing ' + contract.TEXTMATE + ' for Go sources')
    if not features['wizardJava']:
        errors.append('Missing ' + contract.JAVA + ' for the Go project wizard')
    return dict(target=target, errors=errors, loadPrerequisites=load, featurePrerequisites=features,
                optionalAbsent=sorted(contract.OPTIONAL.keys() - bundled), runtime='NOT_RUN')


def verdict(directory, target, version):
    report = directory / target / 'plugins' / PLUGIN_IDS['go'] / version / 'verification-verdict.txt'
    result = report.read_text(encoding='utf-8').strip()
    if not re.fullmatch(r'Compatible(?:\. [^\n]+|\.?)', result):
        raise ValueError(f'Verifier did not confirm compatibility: {result}')
    return result


def run(args):
    # Verifier clears its reports directory. Only give it a new child of a fresh run.
    output = args.reports.resolve()
    output.mkdir(parents=True, exist_ok=False)
    sha = digest(args.plugin)
    summary = dict(sha256=sha, verifierSha256=digest(args.verifier), targets={}, staticPassed=False)

    def save():
        (output / 'summary.json').write_text(json.dumps(summary, indent=2) + '\n', encoding='utf-8')

    try:
        plugin = check_archive(args.plugin, PLUGIN_IDS['go'])
    except (OSError, ValueError) as error:
        summary['contractError'] = str(error)
        save()
        print('Go Tools package rejected:', error)
        return False
    version = summary['version'] = plugin.findtext('version')
    print(f'Go Tools {version} SHA-256 {sha}')
    for role in TARGETS:
        row = dict(errors=[], stage='input', loadPrerequisites='NOT_CHECKED', featurePrerequisites=None,
                   verifierStatus='NOT_RUN', runtime='NOT_RUN')
        try:
            home = getattr(args, role)
            if home is None:
                raise ValueError(f'{role} unavailable, see probe.json')
            home = home.resolve()
            info = json.loads((home / 'product-info.json').read_text(encoding='utf-8'))
            row['target'] = check_home(role, home, info)
            row.update(inspect(role, info), stage='requirements')
            if row['loadPrerequisites'] == 'PASS':
                row['stage'] = 'verifier'
                row['pluginSha256'] = digest(args.plugin)
                if row['pluginSha256'] != sha or digest(args.verifier) != summary['verifierSha256']:
                    raise ValueError('Plugin or Verifier changed during verification')
                row['verifierStatus'] = 'FAIL'
                with (output / (role + '.log')).open('wb') as log:
                    subprocess.run(['java', '-jar', str(args.verifier.resolve()), 'check-plugin',
                                    str(args.plugin.resolve()), str(home), '-offline',
                                    '-verification-reports-dir', str(output / role)],
                                   stdout=log, stderr=subprocess.STDOUT, check=True, timeout=600)
                row['verdict'] = verdict(output / role, row['target'], version)
                row['verifierStatus'] = 'PASS'
                row['stage'] = 'features' if row['errors'] else 'compatible'
        except (OSError, ValueError, KeyError, TypeError, zipfile.BadZipFile, subprocess.SubprocessError) as error:
            row['errors'].append(str(error))
        summary['targets'][role] = row
        save()
        print(role, json.dumps(row), flush=True)
    summary['staticPassed'] = digest(args.plugin) == sha and digest(args.verifier) == summary['verifierSha256'] and all(
        'verdict' in row and not row['errors'] for row in summary['targets'].values())
    save()
    return summary['staticPassed']


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('plugin', 'verifier', 'reports', *TARGETS):
        parser.add_argument('--' + key, type=Path, required=True)
    sys.exit(0 if run(parser.parse_args()) else 1)
