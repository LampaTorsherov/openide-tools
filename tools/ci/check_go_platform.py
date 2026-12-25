"""Offline pre-release check of one Go Tools ZIP on OpenIDE and IntelliJ IDEA OSS."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

from check_build import PLUGIN_IDS, check_archive


TARGETS = {
    'openide': ('IC', 'OpenIDE', '263.7307.200.5'),
    'idea': ('IC', 'IntelliJ IDEA', None),
}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def number(build):
    # This release lane targets numbered builds, not EAP/SNAPSHOT placeholders.
    if not re.fullmatch(r'[0-9]+(?:\.[0-9]+)+', build):
        raise ValueError(f'Expected a numbered build, got {build!r}')
    return tuple(map(int, build.split('.')))


def inspect(role, info, plugin):
    code, name, pin = TARGETS[role]
    build = info['buildNumber']
    target = f"{info['productCode']}-{build}"
    if (info['productCode'], info['name']) != (code, name) or (pin and build != pin):
        raise ValueError(f"Wrong product for {role}: {info['name']} {target}")
    bounds = plugin.find('idea-version')
    if bounds is None or bounds.get('until-build') != '263.*':
        raise ValueError('Review the platform matrix before changing the 263.* ceiling')
    since = bounds.get('since-build', '')
    errors = []
    if number(build)[0] != 263 or number(build) < number(since):
        errors.append(f'Outside {since} through 263.*')
    provided = set(info['modules']) | set(info['bundledPlugins'])
    required = {dep.text.strip() for dep in plugin.findall('depends') if dep.get('optional') != 'true'}
    # isGoTextMateSource checks the actual file type even though XML loading is optional.
    required.add('org.jetbrains.plugins.textmate')
    for missing in sorted(required - provided):
        errors.append('Missing ' + missing)
    optional = {dep.text.strip() for dep in plugin.findall('depends') if dep.get('optional') == 'true'}
    return dict(target=target, errors=errors, optionalAbsent=sorted(optional - provided))


def verdict(directory, target, version):
    report = directory / target / 'plugins' / PLUGIN_IDS['go'] / version / 'verification-verdict.txt'
    result = report.read_text(encoding='utf-8').strip()
    if not re.fullmatch(r'Compatible(?:\. [^\n]+|\.?)', result):
        raise ValueError(f'Verifier did not confirm compatibility: {result}')
    return result


def run(args):
    plugin = check_archive(args.plugin, PLUGIN_IDS['go'])
    version = plugin.findtext('version', '')
    if not re.fullmatch(r'[0-9][A-Za-z0-9.+_-]*', version):
        raise ValueError('Invalid packaged plugin version')
    # Verifier clears its reports directory. Only give it a new child of a fresh run.
    output = args.reports.resolve()
    output.mkdir(parents=True, exist_ok=False)
    sha = digest(args.plugin)
    summary = dict(version=version, sha256=sha, verifierSha256=digest(args.verifier), targets={})
    print(f'Go Tools {version} SHA-256 {sha}')
    for role in TARGETS:
        home = getattr(args, role).resolve()
        row = dict(errors=[])
        try:
            info = json.loads((home / 'product-info.json').read_text(encoding='utf-8'))
            row = inspect(role, info, plugin)
            for path in ('build.txt', 'modules/module-descriptors.jar'):
                if not (home / path).is_file():
                    row['errors'].append(f'Incomplete Verifier input: {path}')
            if (home / 'build.txt').is_file() and (home / 'build.txt').read_text().strip() != row['target']:
                row['errors'].append('build.txt differs from product-info.json')
            if not row['errors']:
                if digest(args.plugin) != sha:
                    raise ValueError('Plugin changed during verification')
                with (output / (role + '.log')).open('wb') as log:
                    subprocess.run(['java', '-jar', str(args.verifier.resolve()), 'check-plugin',
                                    str(args.plugin.resolve()), str(home), '-offline',
                                    '-verification-reports-dir', str(output / role)],
                                   stdout=log, stderr=subprocess.STDOUT, check=True, timeout=600)
                row['verdict'] = verdict(output / role, row['target'], version)
        except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
            row['errors'].append(str(error))
        summary['targets'][role] = row
        print(role, row.get('target', ''), row.get('verdict') or ' | '.join(row['errors']))
    summary['staticPassed'] = digest(args.plugin) == sha and all(
        'verdict' in row and not row['errors'] for row in summary['targets'].values())
    (output / 'summary.json').write_text(json.dumps(summary, indent=2) + '\n', encoding='utf-8')
    return summary['staticPassed']


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('plugin', 'verifier', 'reports', *TARGETS):
        parser.add_argument('--' + key, type=Path, required=True)
    sys.exit(0 if run(parser.parse_args()) else 1)
